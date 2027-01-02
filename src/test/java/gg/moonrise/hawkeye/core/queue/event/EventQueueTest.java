package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedEdit;
import gg.moonrise.hawkeye.entity.event.QueuedEvent;
import gg.moonrise.hawkeye.entity.event.QueuedPair;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

public class EventQueueTest {

    private JavaPlugin plugin;
    private HawkeyeConfigProvider config;
    private EventQueue queue;

    @BeforeEach
    public void setUp() throws IOException {
        MockBukkit.mock();
        // The default configuration (writer.batch-size: 2000) with room for one batch, without the whole plugin.
        plugin = MockBukkit.createMockPlugin("Hawkeye");
        Files.createDirectories(plugin.getDataPath());
        Files.writeString(plugin.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE),
                "writer:\n  queue-capacity: 2000\n");
        config = new HawkeyeConfigProvider(plugin, name -> Optional.empty());
        config.load();
        queue = new EventQueue(config);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void payloadsAreEncodedAheadUntilTheDeadlineOrAWakeAndTheShutdownTakesTheRestWithoutItems()
            throws InterruptedException {
        Deferred first = new Deferred(1);
        Deferred second = new Deferred(2);
        queue.offer(first);
        queue.offer(second);

        queue.prepare(System.nanoTime());
        assertFalse(first.encoded(), "a deadline already passed encodes nothing");
        queue.wake();
        queue.prepare(System.nanoTime() + TimeUnit.MINUTES.toNanos(1));
        assertFalse(first.encoded(), "a wake (events to write, or the shutdown) ends the work at once");

        queue.awaitWork(0);
        queue.prepare(System.nanoTime() + TimeUnit.MINUTES.toNanos(1));
        assertTrue(first.encoded() && second.encoded());

        queue.offer(new Deferred(3));
        EventQueue.Remaining inTime = last(System.nanoTime() + TimeUnit.MINUTES.toNanos(1));
        assertEquals(0, inTime.withoutItems());
        assertNotNull(inTime.events().get(2).data(), "before the deadline, the shutdown still encodes");

        Deferred late = new Deferred(4);
        queue.offer(first);
        queue.offer(late);
        EventQueue.Remaining rest = last(System.nanoTime());
        assertEquals(1, rest.withoutItems());
        List<PendingEvent> events = rest.events();
        assertNotNull(events.get(0).data(), "an encoded payload is kept");
        assertNull(events.get(1).data(), "past the deadline, a payload not encoded yet is left out");
        assertEquals(0, queue.size());

        // The same for the two ends of a transfer.
        List<Deferred> ends = IntStream.range(0, 4).mapToObj(Deferred::new).toList();
        queue.offer(new QueuedPair(ends.get(0), ends.get(1)));
        queue.offer(new QueuedPair(ends.get(2), ends.get(3)));
        assertEquals(ends.subList(0, 2), queue.unencoded(2), "a pair is two of the events looked at");
        queue.prepare(System.nanoTime() + TimeUnit.MINUTES.toNanos(1));
        assertEquals(List.of(), queue.unencoded(4));
        queue.offer(new QueuedPair(new Deferred(4), new Deferred(5)));
        rest = last(System.nanoTime());
        assertEquals(List.of(0, 1, 2, 3, 4, 5), xs(rest.events()));
        assertEquals(2, rest.withoutItems());
        assertNotNull(rest.events().get(3).data());
        assertNull(rest.events().get(5).data());
        assertEquals(0, queue.size());
    }

    @Test
    public void theQueueIsWalkedAgainOnlyWhenMoreCameOrSomethingWasLeftBehind() {
        long inTime = System.nanoTime() + TimeUnit.MINUTES.toNanos(1);
        PendingEvent plain = new Deferred(0).resolve();
        Deferred first = new Deferred(1);
        queue.offer(plain);
        queue.offer(first);
        queue.prepare(System.nanoTime());
        queue.prepare(inTime);
        assertTrue(first.encoded(), "left behind at the deadline");

        int looks = first.looks;
        queue.prepare(inTime);
        assertEquals(looks, first.looks, "about once a second while a million events may wait");

        queue.offer(new Edit(1, 5), true);
        queue.prepare(inTime);
        Deferred end = new Deferred(2);
        queue.offer(new QueuedPair(plain, end));
        queue.prepare(inTime);
        assertTrue(end.encoded(), "only the second end of a transfer has items");

        queue.drain(100);
        Deferred late = new Deferred(3);
        queue.offer(late);
        queue.wake();
        queue.prepare(inTime);
        queue.clearWake();
        queue.prepare(inTime);
        assertTrue(late.encoded(), "left behind at a wake, with everything before it taken");
    }

    @Test
    public void anEventQueuedDuringAWalkIsEncodedByTheNextOne() throws InterruptedException {
        int rounds = 20_000;
        AtomicInteger turn = new AtomicInteger();
        AtomicReference<Deferred> offered = new AtomicReference<>();
        Thread region = Thread.ofPlatform().daemon().start(() -> {
            for (int round = 1; round <= rounds; round++) {
                while (turn.get() < round) {
                    if (Thread.currentThread().isInterrupted()) {
                        return;
                    }
                    Thread.onSpinWait();
                }
                Deferred event = new Deferred(round);
                queue.offer(event);
                offered.set(event);
            }
        });
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            for (int round = 1; round <= rounds; round++) {
                turn.set(round);
                Deferred event;
                do {
                    assertTrue(System.nanoTime() < deadline, "stuck in round " + round);
                    queue.prepare(deadline);
                    event = offered.getAndSet(null);
                } while (event == null);
                queue.prepare(deadline);
                assertTrue(event.encoded(), "round " + round);
                queue.drain(1);
            }
        } finally {
            region.interrupt();
            assertTrue(region.join(Duration.ofSeconds(20)), "the region goes on");
        }
    }

    @Test
    public void aSourceWaitsWhileEditsFillHalfTheirRoomButNotForAWriterThatStopped() throws InterruptedException {
        int half = config.get().writer().queueCapacity() / 2;
        for (int i = 0; i <= half; i++) {
            queue.offer(new Deferred(i));
        }
        assertFalse(queue.crowded(), "what hoppers move holds no edit up, however far behind the writer is");
        queue.drain(half + 1);

        queue.offer(new Edit(1, half + 1), true);
        Thread writer = waiting(this::awaitWork);
        Thread source = waiting(queue::awaitRoom);
        assertTrue(source.isAlive(), "more than half of it taken: the source is held up");
        writer.join(TimeUnit.SECONDS.toMillis(3));
        assertFalse(writer.isAlive(), "the writer does not wait for a full batch the source will not deliver");
        queue.drain(1);
        source.join(TimeUnit.SECONDS.toMillis(3));
        assertFalse(source.isAlive(), "goes on as soon as the writer took events, not when its patience ends");

        // Room is counted before an edit tells what it changed.
        queue.offer(new Edit(0, 2 * half), true);
        source = waiting(queue::awaitRoom);
        assertTrue(source.isAlive());
        assertEquals(List.of(), queue.drain(1));
        source.join(TimeUnit.SECONDS.toMillis(3));
        assertFalse(source.isAlive(), "one that changed nothing makes room too");

        queue.offer(new Edit(1, half + 1), true);
        Thread patient = Thread.ofPlatform().daemon().start(() -> queue.awaitRoom(TimeUnit.MILLISECONDS.toNanos(500)));
        for (long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1200); System.nanoTime() < until;) {
            queue.progressed();
            Thread.onSpinWait();
        }
        assertTrue(patient.isAlive(), "a writer busy storing what it took before is still worth waiting for");
        patient.join(TimeUnit.SECONDS.toMillis(20));
        assertFalse(patient.isAlive(), "one that does nothing is not");
        assertTimeoutPreemptively(Duration.ofSeconds(3), () -> queue.awaitRoom(),
                "a writer that takes nothing is not waited for again");
    }

    @Test
    public void anEditIsTakenPartByPartInItsPlaceAndLeavesTheRoomToSingleEvents() {
        int capacity = config.get().writer().queueCapacity();
        queue.offer(new Deferred(1));
        assertTrue(queue.offer(new Edit(3, capacity), true));
        assertTrue(queue.offer(new Edit(1, 5), true), "a source that waits between its chunks is never refused");
        assertFalse(queue.offer(new Edit(1, 5), false), "one that cannot wait is");
        assertEquals(5, queue.dropped());
        assertTrue(queue.offer(new Deferred(2)), "a full queue of edits drops nothing a player does");
        long all = queue.accepted();

        assertEquals(List.of(1, 0), xs(queue.drain(2)));
        assertEquals(1, queue.taken(), "an edit counts once its last part is out");
        assertEquals(List.of(1, 2, 0, 2), xs(queue.drain(100)));
        assertEquals(all, queue.taken());
        assertEquals(0, queue.size());

        queue.offer(new Edit(2, 7), true);
        queue.drain(1);
        assertEquals(List.of(1), xs(last(System.nanoTime() + TimeUnit.MINUTES.toNanos(1)).events()),
                "the shutdown takes the rest of an edit begun before");
        queue.offer(new Edit(2, 7), true);
        queue.offer(new Deferred(3));
        queue.drain(1);
        EventQueue.Remaining late = last(System.nanoTime());
        assertEquals(6, late.editedLeft(), "one of the seven was written");
        assertEquals(List.of(3), xs(late.events()), "a huge edit does not cost the events after it");

        // A little at a time, so that no more than that is in memory as events; and what is given up is counted.
        queue.offer(new Edit(3, 3), true);
        queue.offer(new Deferred(4));
        queue.offer(new QueuedPair(new Deferred(5), new Deferred(6)));
        EventQueue.Remaining some = queue.drainLast(2, System.nanoTime() + TimeUnit.MINUTES.toNanos(1),
                System.nanoTime() + TimeUnit.MINUTES.toNanos(1));
        assertEquals(List.of(0, 1), xs(some.events()));
        assertTrue(some.more());
        long before = queue.dropped();
        assertEquals(6, queue.abandon(2), "one block, an event, both ends of a transfer and two taken before");
        assertEquals(before + 6, queue.dropped());
        assertEquals(0, queue.size());

        before = queue.dropped();
        queue.close();
        assertFalse(queue.offer(new Edit(1, 5), true), "nobody takes it any more");
        assertEquals(before + 5, queue.dropped());
    }

    @Test
    public void theTwoEndsOfATransferAreQueuedTogetherOrNotAtAllAndCountAsTwo()
            throws InterruptedException, IOException {
        int batch = config.get().writer().batchSize();
        queue.offer(new Deferred(0));
        Thread writer = waiting(this::awaitWork);
        for (int x = 1; x < batch - 1; x += 2) {
            assertTrue(queue.offer(new QueuedPair(new Deferred(x), new Deferred(x + 1))));
        }
        assertEquals(batch - 1, queue.size());
        assertFalse(queue.offer(new QueuedPair(new Deferred(-1), new Deferred(-2))), "one place is not enough");
        assertEquals(2, queue.dropped());
        assertTrue(queue.dropPairWhenFull(), "nor when capture asks first");
        assertEquals(4, queue.dropped());
        assertEquals(batch - 1, queue.accepted());
        assertFalse(queue.dropWhenFull(2), "to capture that asks for single events, one free place is room");
        assertEquals(4, queue.dropped());
        assertTrue(writer.isAlive(), "the writer waits while less than a batch is queued");
        assertTrue(queue.offer(new Deferred(batch - 1)), "it is left to a single event");
        writer.join(TimeUnit.SECONDS.toMillis(20));
        assertFalse(writer.isAlive(), "woken by the full batch, not after its one-minute wait");
        assertFalse(queue.offer(new QueuedPair(new Deferred(-1), new Deferred(-2))), "full");
        assertEquals(6, queue.dropped());
        // Capture drops a whole event instead of offering a smaller one.
        assertTrue(queue.dropWhenFull(2));
        assertEquals(8, queue.dropped());

        assertEquals(List.of(0, 1, 2), xs(queue.drain(2)), "a pair is not taken apart");
        assertEquals(3, queue.taken());
        assertFalse(queue.dropPairWhenFull(), "three places are enough");
        assertEquals(batch - 3, queue.size());
        assertEquals(IntStream.range(3, batch).boxed().toList(), xs(queue.drain(batch)));
        assertEquals(queue.accepted(), queue.taken());
        assertEquals(0, queue.size());

        // An odd number waits, so a pair goes past the full batch without ever being its last event.
        Files.writeString(plugin.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE),
                "writer:\n  batch-size: 101\n  queue-capacity: 2000\n");
        config.load();
        writer = waiting(this::awaitWork);
        for (int i = 0; i < 51; i++) {
            queue.offer(new QueuedPair(new Deferred(1), new Deferred(2)));
        }
        writer.join(TimeUnit.SECONDS.toMillis(20));
        assertFalse(writer.isAlive(), "woken by the pair that fills the batch");
    }

    /** Once a second has its ranks, what comes later can only follow them, whatever the fixed order says. */
    @Test
    public void theIntakeNumbersARunningSecondOnlyWhenAskedAndNothingBelowTheFloor() {
        long slot = 1_000;
        long during = EventIds.EPOCH_MILLIS + slot * EventIds.SLOT_MILLIS + 500;
        PendingEvent event = new PendingEvent(EventIds.stamp(during, 0), "world", 0, Actors.NATURE,
                Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, null);
        EventIntake intake = new EventIntake();
        queue.offer(event);
        intake.take(queue, during, false, 2_000, 5);
        assertEquals(1, intake.size());
        assertTrue(intake.isEmpty(), "its second is not over");
        intake.take(queue, during + 3_000, false, 2_000, 5);
        queue.offer(event);
        intake.take(queue, during, true, 2_000, 5);
        intake.floor(slot + 7);
        queue.offer(event);
        intake.take(queue, during, true, 2_000, 5);
        intake.stop(System.nanoTime());

        assertEquals(List.of(EventIds.slotStamp(slot, 0), EventIds.slotStamp(slot, 1), EventIds.slotStamp(slot + 7, 0)),
                intake.head(5).stream().map(PendingEvent::stamp).toList());
    }

    @Test
    public void threadsThatFillTheQueueNeverSeparateTheEndsOfATransfer() throws InterruptedException {
        int each = config.get().writer().queueCapacity();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> regions = IntStream.range(0, 4).mapToObj(region -> Thread.ofPlatform().daemon().start(() -> {
            try {
                start.await();
            } catch (InterruptedException e) {
                return;
            }
            for (int i = 1; i <= each; i++) {
                if (region == 0) {
                    queue.offer(new Deferred(0));
                } else {
                    queue.offer(new QueuedPair(new Deferred(region * each + i), new Deferred(-region * each - i)));
                }
            }
        })).toList();
        start.countDown();
        List<Integer> taken = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (regions.stream().anyMatch(Thread::isAlive)) {
            assertTrue(System.nanoTime() < deadline, "a full queue never holds a region up");
            taken.addAll(xs(queue.drain(3)));
            assertTrue(queue.size() <= each + 1, "one more while a single event is being refused");
        }
        taken.addAll(xs(queue.drain(each)));

        assertEquals(each * 7L, queue.accepted() + queue.dropped());
        assertEquals(queue.accepted(), taken.size());
        assertEquals(queue.accepted(), queue.taken());
        assertEquals(0, queue.size());
        for (int i = 0; i < taken.size(); i++) {
            if (taken.get(i) > 0) {
                assertEquals(-taken.get(i), taken.get(++i), "what left is followed by its arrival");
            } else {
                assertEquals(0, taken.get(i), "an arrival on its own");
            }
        }
    }

    private void awaitWork() {
        try {
            queue.awaitWork(TimeUnit.MINUTES.toMillis(1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Starts a thread and returns once it waits, or has ended. */
    private static @NotNull Thread waiting(@NotNull Runnable task) {
        Thread thread = Thread.ofPlatform().daemon().start(task);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (thread.isAlive() && thread.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        return thread;
    }

    private static @NotNull List<Integer> xs(@NotNull List<PendingEvent> events) {
        return events.stream().map(event -> BlockPositions.x(event.position())).toList();
    }

    /** Everything that is left, with one deadline for items and edits. */
    private EventQueue.Remaining last(long deadline) {
        EventQueue.Remaining last = queue.drainLast(Integer.MAX_VALUE, deadline, deadline);
        assertFalse(last.more());
        return last;
    }

    /** An edit whose parts are one event each, at x 0, 1, 2, ... */
    private static final class Edit implements QueuedEdit {

        private final int parts;
        private final int blocks;
        private int taken;

        private Edit(int parts, int blocks) {
            this.parts = parts;
            this.blocks = blocks;
        }

        @Override
        public int blocks() {
            return blocks;
        }

        @Override
        public int left() {
            return blocks - taken;
        }

        @Override
        public boolean take(@NotNull List<PendingEvent> events) {
            if (parts > 0) {
                events.add(new Deferred(taken++).resolve());
            }
            return taken < parts;
        }
    }

    /** An event whose payload is encoded by {@link #prepare} or {@link #resolve}. */
    private static final class Deferred implements QueuedEvent {

        private final int x;
        private boolean encoded;
        /** How often it was asked. */
        private int looks;

        private Deferred(int x) {
            this.x = x;
        }

        @Override
        public @NotNull PendingEvent resolve() {
            encoded = true;
            return event(new byte[] {1});
        }

        @Override
        public int prepare() {
            looks++;
            encoded = true;
            return 1;
        }

        @Override
        public boolean encoded() {
            looks++;
            return encoded;
        }

        @Override
        public @NotNull PendingEvent resolveWithoutItems() {
            return event(null);
        }

        private @NotNull PendingEvent event(byte @Nullable [] data) {
            return new PendingEvent(x, "world", BlockPositions.pack(x, 64, 0), Actors.NATURE,
                    Action.CONTAINER_DEPOSIT, "minecraft:diamond_sword", null, 1, data);
        }
    }
}
