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
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

public class EventQueueTest {

    private HawkeyeConfigProvider config;
    private EventQueue queue;

    @BeforeEach
    public void setUp() throws IOException {
        MockBukkit.mock();
        // The default configuration (writer.batch-size: 2000) with room for one batch, without the whole plugin.
        JavaPlugin plugin = MockBukkit.createMockPlugin("Hawkeye");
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
    public void theEventThatFillsABatchWakesAWaitingWriterAtOnce() throws InterruptedException {
        Thread writer = waiting(this::awaitWork);
        assertTrue(writer.isAlive(), "the writer waits while less than a batch is queued");

        int batch = config.get().writer().batchSize();
        for (int i = 0; i < batch; i++) {
            assertTrue(queue.offer(new PendingEvent(i, "world", BlockPositions.pack(i, 64, 0), Actors.NATURE,
                    Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, null)));
        }

        writer.join(TimeUnit.SECONDS.toMillis(20));
        assertFalse(writer.isAlive(), "woken by the full batch, not after its one-minute wait");

        // Full: capture drops a whole transfer (both ends) instead of offering a smaller event.
        assertTrue(queue.dropWhenFull(2));
        assertEquals(2, queue.dropped());
        queue.drain(1);
        assertFalse(queue.dropWhenFull(2), "one free place is room");
        assertEquals(2, queue.dropped());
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
        EventQueue.Remaining inTime = queue.drainAll(System.nanoTime() + TimeUnit.MINUTES.toNanos(1));
        assertEquals(0, inTime.withoutItems());
        assertNotNull(inTime.events().get(2).data(), "before the deadline, the shutdown still encodes");

        Deferred late = new Deferred(4);
        queue.offer(first);
        queue.offer(late);
        EventQueue.Remaining rest = queue.drainAll(System.nanoTime());
        assertEquals(1, rest.withoutItems());
        List<PendingEvent> events = rest.events();
        assertNotNull(events.get(0).data(), "an encoded payload is kept");
        assertNull(events.get(1).data(), "past the deadline, a payload not encoded yet is left out");
        assertEquals(0, queue.size());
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
        assertEquals(List.of(1), xs(queue.drainAll(System.nanoTime() + TimeUnit.MINUTES.toNanos(1)).events()),
                "the shutdown takes the rest of an edit begun before");
        queue.offer(new Edit(2, 7), true);
        queue.offer(new Deferred(3));
        queue.drain(1);
        EventQueue.Remaining late = queue.drainAll(System.nanoTime());
        assertEquals(6, late.editedLeft(), "one of the seven was written");
        assertEquals(List.of(3), xs(late.events()), "a huge edit does not cost the events after it");

        long before = queue.dropped();
        queue.close();
        assertFalse(queue.offer(new Edit(1, 5), true), "nobody takes it any more");
        assertEquals(before + 5, queue.dropped());
    }

    @Test
    public void anEditThatChangedNothingMakesRoomToo() throws InterruptedException {
        queue.offer(new Edit(0, config.get().writer().queueCapacity()), true);
        Thread source = waiting(queue::awaitRoom);
        assertTrue(source.isAlive());

        assertEquals(List.of(), queue.drain(1));
        source.join(TimeUnit.SECONDS.toMillis(3));
        assertFalse(source.isAlive());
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
            encoded = true;
            return 1;
        }

        @Override
        public boolean encoded() {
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
