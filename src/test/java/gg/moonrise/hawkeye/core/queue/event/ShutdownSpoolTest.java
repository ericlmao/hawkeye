package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.spool.EventSpool;
import gg.moonrise.hawkeye.core.queue.spool.SpoolBacklog;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedEdit;
import gg.moonrise.hawkeye.entity.event.QueuedEvent;
import gg.moonrise.hawkeye.entity.event.QueuedPair;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.storage.WriterStats;
import gg.moonrise.hawkeye.core.diagnostic.ConsoleLines;
import gg.moonrise.hawkeye.support.RefusedWrites;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * A server that stops while more waits than the database takes in time. An edit of four million blocks used to become
 * events all at once then, and none of them was on disk when the server had stopped waiting.
 */
public class ShutdownSpoolTest {

    private static final int PART = 4_096;
    private static final Actor EDITOR = Actor.source("worldedit");

    private TestHawkeyePlugin plugin;
    private HawkeyeConfigProvider config;
    private EventQueue queue;

    @BeforeEach
    public void setUp() throws IOException {
        MockBukkit.mock();
        plugin = TestPlugins.load();
        TestPlugins.awaitStorage();
        TestPlugins.flush();
        configure(1);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void anEditGoesToDiskPartByPartAndWhatTheTimeIsTooShortForCostsNothingElse() throws Exception {
        EventWriter writer = writer(TestPlugins.stillConnecting(plugin, config));
        int fast = 70;
        long[] most = new long[1];
        Edit edit = new Edit(1_000, 1_000 * PART, part -> {
            most[0] = Math.max(most[0], (long) part * PART - writer.stats().spooled());
            if (part >= fast) {
                pause(200);
            }
        });
        queue.offer(edit, true);
        int single = 300;
        for (int i = 0; i < single; i++) {
            queue.offer(new Item(stamp(), i));
        }

        try (ConsoleLines console = ConsoleLines.attach()) {
            writer.onEnable();
            writer.onDisable();
            WriterStats stats = writer.stats();
            assertTrue(edit.taken > fast && edit.left() > 0, "parts: " + edit.taken);
            assertEquals(edit.taken * PART + single, stats.spooled());
            assertEquals(edit.left(), stats.dropped());
            assertEquals(0, stats.queued());
            assertEquals(1, said(console, edit.left() + " changed block(s) are not logged"));
            assertEquals(0, said(console, "did not stop in time"));
        }
        assertTrue(most[0] < 55 * PART, "events in memory at once: " + most[0]);

        Set<Long> stamps = new HashSet<>();
        long[] edited = new long[single];
        EventSpool spool = TestPlugins.bean(EventSpool.class);
        for (Path file : spool.files()) {
            for (PendingEvent event : spool.read(file)) {
                assertTrue(stamps.add(event.stamp()), "a stamp twice");
                int x = BlockPositions.x(event.position());
                if (!event.actor().equals(EDITOR)) {
                    assertNotNull(event.data());
                    assertTrue(edited[x] > 0 && event.stamp() > edited[x], "a player's event after the edit's there");
                } else if (x < single && BlockPositions.z(event.position()) == 0) {
                    edited[x] = event.stamp();
                }
            }
        }
        assertEquals(edit.taken * PART + single, stamps.size());
    }

    /** What five seconds cannot spool is begun sooner, instead of being written slowly until too little is left. */
    @Test
    public void theDatabaseGetsNoMoreOnceTheSpoolNeedsTheTimeAndAnEditGoingOnIsStillRecorded() throws Exception {
        configure(5);
        StorageManager storage = TestPlugins.bean(StorageManager.class);
        slowInserts(TestPlugins.awaitStorage());
        EventWriter writer = writer(storage);
        Edit later = new Edit(1, PART, part -> {
        });
        // Few events, but as far as anyone can tell before they are made there are ten million.
        queue.offer(new Edit(20, 10_000_000, part -> {
            if (part == 19) {
                queue.offer(later, true);
            }
        }), true);
        writer.onEnable();
        // The writer takes eight parts at once and stores them in many batches, so for long the queue sees none taken.
        // Who waits for room gives up during one batch, but the next one shows that the database works.
        await(writer::storing);
        queue.awaitRoom(TimeUnit.MILLISECONDS.toNanos(100));
        long stored = writer.stats().batches();
        await(() -> writer.stats().batches() > stored);
        assertTrue(queue.offer(new Edit(1, PART, part -> {
        }), true), "an edit is dropped although the database works");
        long before = writer.stats().batches();
        writer.onDisable();

        WriterStats stats = writer.stats();
        assertTrue(stats.batches() <= before + 1, "only the batch under way: " + before + ", then " + stats);
        assertEquals(22 * PART, stats.written() + stats.spooled(), stats.toString());
        assertEquals(0, stats.dropped());
    }

    /** However well the database works: its answer could take longer than the server waits. */
    @Test
    public void anEventThatIsReadyOnlyWhenTheTimeForTheDatabaseIsOverGoesToDisk() throws Exception {
        EventWriter writer = writer(TestPlugins.bean(StorageManager.class));
        PendingEvent event = placed(stamp(), 1);
        CountDownLatch taken = new CountDownLatch(1);
        CompletableFuture<PendingEvent> encoded = new CompletableFuture<>();
        queue.offer(() -> {
            taken.countDown();
            return encoded.join();
        });
        Thread stop = new Thread(writer::onDisable);
        writer.onEnable();
        try {
            await(taken);
            stop.start();
            // It sets the end before it waits for the writer, so that end has passed after another second.
            await(() -> stop.getState() == Thread.State.TIMED_WAITING);
            assertFalse(stop.join(Duration.ofSeconds(1)), "the stop does not wait for the event");
        } finally {
            encoded.complete(event);
        }
        assertTrue(stop.join(Duration.ofSeconds(20)), "the stop goes on");
        await(() -> writer.stats().written() + writer.stats().spooled() > 0);

        assertEquals(0, writer.stats().written(), "the database is asked after the time for it");
        EventSpool spool = TestPlugins.bean(EventSpool.class);
        assertEquals(1, spool.files().size());
        assertEquals(List.of(event.position()), spool.read(spool.files().getFirst()).stream()
                .map(PendingEvent::position).toList());
    }

    @Test
    public void whatCannotBeSpooledIsCountedToTheLastBlock() throws Exception {
        // A file in the place of the folder.
        Files.writeString(plugin.getDataPath().resolve(EventSpool.FOLDER), "");
        EventWriter writer = writer(TestPlugins.stillConnecting(plugin, config));
        // Held back to be added up when the first file fails.
        queue.offer(new QueuedPair(moved(Action.CONTAINER_WITHDRAW, -9), moved(Action.CONTAINER_DEPOSIT, -8)));
        queue.offer(new Edit(100, 100 * PART, part -> {
        }), true);
        queue.offer(new Item(stamp(), 2));
        queue.offer(new Item(stamp(), 3));
        int all = 100 * PART + 4;

        try (ConsoleLines console = ConsoleLines.attach()) {
            writer.onEnable();
            writer.onDisable();
            assertEquals(1, said(console, "Could not spool " + all + " unwritten event(s)"));
        }
        assertEquals(all, writer.stats().dropped());
        assertEquals(0, writer.stats().spooled());
        assertEquals(0, writer.stats().queued());
    }

    /** The spool is begun early for what seems to be ten million events, but only the database can take them. */
    @Test
    public void theDatabaseGetsTheRestWhenTheSpoolCannotBeWritten() throws Exception {
        configure(10);
        Database database = TestPlugins.awaitStorage().home().database();
        Files.writeString(plugin.getDataPath().resolve(EventSpool.FOLDER), "");
        EventWriter writer = writer(TestPlugins.bean(StorageManager.class));
        queue.offer(new Edit(20, 10_000_000, part -> {
        }), true);
        queue.offer(new Item(stamp(), 1));
        writer.onEnable();
        writer.onDisable();

        int all = 20 * PART + 1;
        assertEquals(all, writer.stats().written(), writer.stats().toString());
        assertEquals(0, writer.stats().dropped());
        assertEquals(all, database.<Integer>read(connection -> {
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(
                    "SELECT count(*) FROM " + database.sql().tables().event())) {
                rows.next();
                return rows.getInt(1);
            }
        }));
    }

    /**
     * The database stored the last events, but its answer was lost, and they were packed and rolled back. When they can
     * be written to no file they go to the database again: as new events, a rollback would apply them once more.
     */
    @Test
    public void whatNoFileTakesIsNotStoredASecondTimeWhenTheDatabaseHadIt() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        Database database = ready.home().database();
        StorageManager storage = TestPlugins.bean(StorageManager.class);
        EventStore store = TestPlugins.bean(EventStore.class);
        Files.writeString(plugin.getDataPath().resolve(EventSpool.FOLDER), "");
        long stamp = stamp();
        // Under the ids they get: the first two of their second.
        List<PendingEvent> stored = IntStream.range(0, 2).mapToObj(i -> placed(EventIds.slotStamp(
                EventIds.stampSlot(stamp), i), i)).toList();
        EventWriter writer = writer(storage);
        AtomicReference<RefusedWrites> refused = new AtomicReference<>(RefusedWrites.ofEvents(database));
        try (ConsoleLines console = ConsoleLines.attach(line -> {
            if (line.startsWith("Could not spool the last events")) {
                end(refused.getAndSet(null));
            }
        })) {
            queue.offer(placed(stamp, 0));
            queue.offer(placed(stamp, 1));
            writer.onEnable();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (writer.stats().failure().filter(failure -> failure.reason().contains(RefusedWrites.REASON))
                    .isEmpty()) {
                assertTrue(System.nanoTime() < deadline, writer.stats().toString());
                pause(5);
            }
            store.writeArchived(ready.home(), ready.node(), storage.worldScope(), stored, Archive.CALLING_THREAD);
            assertEquals(2, store.setRolledBack(ready.home(), stored.stream().map(event -> EventIds.fromStamp(
                    event.stamp(), ready.node().node())).toList(), true));
            writer.onDisable();
            assertEquals(1, said(console, "Could not spool the last events"));
        }

        assertEquals(2, writer.stats().written(), writer.stats().toString());
        LookupQuery everything = LookupQuery.at(new Area.Everywhere());
        assertEquals(2, store.count(ready.home(), everything, new ShardScope.All()));
        assertEquals(2, store.count(ready.home(), everything.withRollbackState(RollbackState.ROLLED_BACK),
                new ShardScope.All()));
    }

    @Test
    public void aFileThatFailsCostsNeitherItsEventsNorTheFilesBesideIt() throws Exception {
        EventIntake intake = new EventIntake();
        int all = 200_000;
        // Numbered already, as after a long outage.
        intake.putBack(IntStream.range(0, all).mapToObj(i -> placed(i, i)).toList());
        AtomicInteger begun = new AtomicInteger();
        CountDownLatch failed = new CountDownLatch(1);
        AtomicLong spooled = new AtomicLong();
        AtomicInteger writing = new AtomicInteger();
        ShutdownSpool rest = spool(intake, spooled, writing, file -> {
            begun.getAndIncrement();
            // The one that is waited for first. Two are written at once, and either may begin before the other.
            if (failed.getCount() > 0 && file.events().getFirst().stamp() == 0) {
                failed.countDown();
                throw new IOException("the first file");
            }
            await(failed);
            return file.write();
        });
        long far = System.nanoTime() + TimeUnit.MINUTES.toNanos(1);

        assertThrows(IOException.class, () -> rest.keep(far, far, 5));
        assertEquals(1, begun.get() - 1, "files beside the one that failed");
        assertEquals(0, writing.get());
        assertEquals(all, spooled.get() + intake.size());
        assertEquals(0, intake.head(1).getFirst().stamp(), "the oldest first again");

        rest.keep(far, far, 5);
        intake.stop(System.nanoTime());
        Set<Long> stamps = new HashSet<>();
        EventSpool files = TestPlugins.bean(EventSpool.class);
        for (Path file : files.files()) {
            List<PendingEvent> events = files.read(file);
            assertTrue(events.size() <= 65_536, "events in one file: " + events.size());
            events.forEach(event -> assertTrue(stamps.add(event.stamp()), "an event twice"));
        }
        assertEquals(all, stamps.size());
        assertEquals(all, spooled.get());
        try (ConsoleLines console = ConsoleLines.attach()) {
            rest.report();
            assertEquals(1, said(console, "Spooled " + all + " unwritten"));
        }
    }

    /** Half a second a file: what lies behind an edit has to wait for the files that are being written. */
    @Test
    public void onASlowDiskTheEditStopsInTimeForWhatLiesBehindIt() throws Exception {
        Edit edit = new Edit(400, 400 * PART, part -> {
        });
        queue.offer(edit, true);
        PendingEvent behind = placed(stamp(), -5);
        queue.offer(behind);
        EventIntake intake = new EventIntake();
        AtomicInteger found = new AtomicInteger();
        ShutdownSpool rest = spool(intake, new AtomicLong(), new AtomicInteger(), file -> {
            pause(500);
            if (file.events().stream().anyMatch(event -> event.position() == behind.position())) {
                found.incrementAndGet();
            }
            return 1;
        });
        long now = System.nanoTime();
        rest.keep(now, now + TimeUnit.MILLISECONDS.toNanos(2_400), 5);
        intake.stop(System.nanoTime());

        assertEquals(1, found.get());
        assertTrue(edit.taken > 13 && edit.left() > 0, "parts: " + edit.taken);

        // Two files begun just now, one more of the edit and the one with the event behind it, two at a time.
        long file = TimeUnit.MILLISECONDS.toNanos(1_350);
        assertTrue(ShutdownSpool.left(1, 1, 2, 0, file) >= 2 * file);
        assertTrue(ShutdownSpool.left(1, 0, 1, 0, file) < 2 * file, "both at once, and no more of the edit");
        assertTrue(ShutdownSpool.left(150_001, 0, 0, 0, file) >= 2 * file, "more than two files behind the edit");
    }

    /** Items can take long to serialize: an edit before them leaves them that time too, not only that of the files. */
    @Test
    public void anEditMakesWayForTheItemsBehindItThatAreNotSerializedYet() throws Exception {
        Edit edit = new Edit(1, PART, part -> {
        });
        queue.offer(edit, true);
        int single = 50;
        for (int i = 0; i < single; i++) {
            queue.offer(new Item(stamp(), i));
        }
        Queue<PendingEvent> kept = new ConcurrentLinkedQueue<>();
        ShutdownSpool rest = spool(new EventIntake(), new AtomicLong(), new AtomicInteger(), file -> {
            kept.addAll(file.events());
            return 1;
        });
        // Enough for the edit and the files, and for the items alone, but not for the edit and then the items.
        long now = System.nanoTime();
        rest.keep(now, now + TimeUnit.MILLISECONDS.toNanos(700), 5);

        assertEquals(0, edit.taken, "parts of the edit");
        assertEquals(PART, queue.dropped());
        assertEquals(single, kept.size());
        assertTrue(kept.stream().allMatch(event -> event.data() != null), "every item is kept");
    }

    @Test
    public void noItemIsEncodedAheadOnceTheyAreLeftOut() {
        AtomicInteger begun = new AtomicInteger();
        long[] until = new long[1];
        Runnable fill = () -> IntStream.range(0, 2_000).forEach(i -> queue.offer(new Item(stamp(), i) {
            @Override
            public int prepare() {
                begun.incrementAndGet();
                while (System.nanoTime() - until[0] < 0) {
                    Thread.onSpinWait();
                }
                return 1;
            }
        }));
        EventIntake intake = new EventIntake();
        until[0] = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200);
        fill.run();
        intake.takeLast(queue, 0, 1_000, 5, until[0], until[0]);
        pause(400);
        int before = begun.get();
        assertTrue(before <= 2, "each thread ends with the item it was at: " + before);

        fill.run();
        assertEquals(1_000, intake.takeLast(queue, 0, 1_000, 5, until[0], until[0]).withoutItems());
        intake.stop(System.nanoTime() + TimeUnit.SECONDS.toNanos(5));
        assertEquals(before, begun.get(), "begun although the items are left out");
    }

    @Test
    public void whatHoppersMoveIsAddedUpAcrossFiles() {
        queue.offer(placed(stamp(), 9));
        for (int i = 0; i < 2; i++) {
            queue.offer(new QueuedPair(moved(Action.CONTAINER_WITHDRAW, 1), moved(Action.CONTAINER_DEPOSIT, 2)));
        }
        EventIntake intake = new EventIntake();
        long far = System.nanoTime() + TimeUnit.MINUTES.toNanos(1);
        while (intake.takeLast(queue, TestPlugins.bean(EventClock.class).millis(), 2, 5, far, far).more()) {
            assertTrue(intake.head(9).size() <= 1, "held back while more may come");
        }
        intake.stop(System.nanoTime());
        assertEquals(List.of("BLOCK_PLACE 0", "CONTAINER_DEPOSIT 2", "CONTAINER_WITHDRAW 2"), intake.head(9).stream()
                .map(event -> event.action() + " " + event.amount()).sorted().toList());
    }

    private void configure(int timeoutSeconds) throws IOException {
        JavaPlugin other = MockBukkit.createMockPlugin("Settings" + timeoutSeconds);
        Files.createDirectories(other.getDataPath());
        Files.writeString(other.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE),
                "writer:\n  batch-size: 500\n  shutdown-timeout-seconds: " + timeoutSeconds + "\n");
        config = new HawkeyeConfigProvider(other, name -> Optional.empty());
        config.load();
        queue = new EventQueue(config);
    }

    private @NotNull EventWriter writer(@NotNull StorageManager storage) {
        return new EventWriter(queue, storage, TestPlugins.bean(EventStore.class),
                new SpoolBacklog(TestPlugins.bean(EventSpool.class)), TestPlugins.bean(EventClock.class), config);
    }

    private @NotNull ShutdownSpool spool(@NotNull EventIntake intake, @NotNull AtomicLong spooled,
            @NotNull AtomicInteger writing, @NotNull ShutdownSpool.FileWriter disk) {
        return new ShutdownSpool(queue, intake, new SpoolBacklog(TestPlugins.bean(EventSpool.class)),
                TestPlugins.bean(EventClock.class), spooled, writing, disk);
    }

    private static void await(@NotNull CountDownLatch latch) {
        try {
            assertTrue(latch.await(20, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private static void await(@NotNull BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline);
            pause(1);
        }
    }

    private static long said(@NotNull ConsoleLines console, @NotNull String text) {
        return console.events().stream()
                .filter(event -> event.getMessage().getFormattedMessage().contains(text)).count();
    }

    private static void slowInserts(@NotNull StorageState.Ready ready) throws SQLException {
        Database database = ready.home().database();
        database.transaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                return statement.execute("CREATE TRIGGER slow_stop BEFORE INSERT ON " + database.sql().tables().event()
                        + " BEGIN SELECT count(*) FROM (WITH RECURSIVE slow(x) AS (SELECT 1 UNION ALL SELECT x + 1"
                        + " FROM slow WHERE x < 3000) SELECT x FROM slow); END");
            }
        });
    }

    private static void end(@NotNull RefusedWrites refused) {
        try {
            refused.close();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static long stamp() {
        return TestPlugins.bean(EventClock.class).next();
    }

    private static @NotNull PendingEvent placed(long stamp, int x) {
        return new PendingEvent(stamp, "world", BlockPositions.pack(x, 0, 0), Actors.NATURE, Action.BLOCK_PLACE,
                "minecraft:stone", "minecraft:air", 0, null);
    }

    private static @NotNull PendingEvent moved(@NotNull Action action, int x) {
        return new PendingEvent(stamp(), "world", BlockPositions.pack(x, 0, 0), Actors.HOPPER, action,
                "minecraft:diamond", "minecraft:chest", 1, null);
    }

    /** An edit with one event for each block, some thousands a part. */
    private static final class Edit implements QueuedEdit {

        private final int parts;
        private final int blocks;
        private final IntConsumer onPart;
        private final long stamp = stamp();
        private int taken;

        private Edit(int parts, int blocks, @NotNull IntConsumer onPart) {
            this.parts = parts;
            this.blocks = blocks;
            this.onPart = onPart;
        }

        @Override
        public int blocks() {
            return blocks;
        }

        @Override
        public int left() {
            return (parts - taken) * PART;
        }

        @Override
        public boolean take(@NotNull List<PendingEvent> events) {
            onPart.accept(taken);
            for (int i = 0; i < PART; i++) {
                events.add(new PendingEvent(stamp, "world", BlockPositions.pack(i, 0, taken), EDITOR,
                        Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, null));
            }
            return ++taken < parts;
        }
    }

    /** An event whose payload is encoded when it is taken. */
    @RequiredArgsConstructor
    private static class Item implements QueuedEvent {

        private final long stamp;
        private final int x;

        @Override
        public @NotNull PendingEvent resolve() {
            return event(new byte[] {1});
        }

        @Override
        public int prepare() {
            return 1;
        }

        @Override
        public boolean encoded() {
            return false;
        }

        @Override
        public @NotNull PendingEvent resolveWithoutItems() {
            return event(null);
        }

        private @NotNull PendingEvent event(byte[] data) {
            return new PendingEvent(stamp, "world", BlockPositions.pack(x, 0, 0), Actors.NATURE,
                    Action.CONTAINER_DEPOSIT, "minecraft:diamond_sword", null, 1, data);
        }
    }
}
