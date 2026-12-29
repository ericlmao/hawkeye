package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.diagnostic.ConsoleLines;
import gg.moonrise.hawkeye.core.queue.spool.EventSpool;
import gg.moonrise.hawkeye.core.queue.spool.SpoolBacklog;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.storage.SaveResult;
import gg.moonrise.hawkeye.entity.storage.WriterStats;
import gg.moonrise.hawkeye.support.RefusedWrites;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.codec.SpoolCodec;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.event.EventOrder;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** From the recorder through the queue and the writer thread into SQLite, as on a live server. */
public class EventWriterTest {

    private static final String TRIGGER = "writer_test_fail";

    @TempDir
    private Path saved;

    private ServerMock server;
    private TestHawkeyePlugin plugin;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aFlushWritesEverythingRecordedBeforeItRankedOnTheGridInTheFixedOrder() throws Exception {
        TestPlugins.writeConfig(plugin, "logging:\n  disabled-worlds: [lobby]\n");
        TestPlugins.reload();
        StorageState.Ready ready = TestPlugins.bean(StorageManager.class).ready().get(20, TimeUnit.SECONDS);
        long before = slotNow();
        World world = server.addSimpleWorld("world");
        World lobby = server.addSimpleWorld("lobby");
        EventRecorder recorder = TestPlugins.bean(EventRecorder.class);
        recorder.record(Action.BLOCK_PLACE, Actors.NATURE, lobby, 0, 64, 0, "minecraft:stone", "minecraft:air", 0,
                null);
        assertEquals(0, TestPlugins.bean(EventQueue.class).size(), "a disabled world is not recorded");
        PlayerMock player = server.addPlayer("Alex");
        for (int x = 0; x < 50; x++) {
            recorder.record(Action.BLOCK_PLACE, Actors.of(player), world, x, 64, 0, "minecraft:stone",
                    "minecraft:air", 0, null);
        }
        List<Integer> xs = new ArrayList<>();
        for (int x = -20; x <= 20; x++) {
            xs.add(x);
        }
        Collections.shuffle(xs, new Random(7));
        for (int i = 0; i < xs.size(); i++) {
            recorder.record(Action.BLOCK_PLACE, Actors.of(player), world, xs.get(i), 120, -xs.get(i),
                    "minecraft:stone", "minecraft:air", 0, null);
            if (i % 10 == 0) {
                recorder.record(Action.CHAT, Actors.of(player), world, 100 - i, 70, 0, "", null, 0, null);
            }
        }
        TestPlugins.bean(EventWriter.class).flush().get(20, TimeUnit.SECONDS);
        long after = slotNow();

        List<StoredEvent> events = TestPlugins.bean(EventStore.class).find(ready.home(),
                // The player's join is recorded at the spawn, inside this box: count only the placements.
                LookupQuery.at(new Area.Box("world", 0, 0, 0, 9, 100, 0)).withActions(Set.of(Action.BLOCK_PLACE)),
                new ShardScope.Scopes(Set.of("server")), 0, 100, true);
        assertEquals(10, events.size());
        assertTrue(events.stream().allMatch(event -> event.actor().name().equals("Alex")));
        WriterStats stats = TestPlugins.bean(EventWriter.class).stats();
        assertTrue(stats.written() >= 50 + xs.size(), stats.toString());
        assertEquals(0, stats.queued(), stats.toString());

        List<Row> rows = rows(ready);
        assertEquals(50 + xs.size() + 5 + 2, rows.size(), "placements, chat, the join and its inventory snapshot");
        for (Row row : rows) {
            long slot = EventIds.slot(row.id());
            assertTrue(slot >= before && slot <= after, "the current second is written: " + slot + " not in "
                    + before + ".." + after);
        }
        assertOnGrid(rows);
        for (List<Row> slot : bySlot(rows).values()) {
            for (int i = 1; i < slot.size(); i++) {
                Row previous = slot.get(i - 1);
                Row row = slot.get(i);
                boolean previousPlaced = EventOrder.byPlace(previous.action());
                boolean placed = EventOrder.byPlace(row.action());
                assertFalse(previousPlaced && !placed, "an unplaced event after a placed one: " + slot);
                if (previousPlaced) {
                    assertTrue(Long.compare(previous.position(), row.position()) <= 0, "positions out of order: "
                            + slot);
                }
            }
        }
    }

    @Test
    public void aRetriedBatchKeepsItsIds() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        World world = server.addSimpleWorld("world");
        TestPlugins.flush();
        EventRecorder recorder = TestPlugins.bean(EventRecorder.class);
        EventWriter writer = TestPlugins.bean(EventWriter.class);
        execute(ready.home().database(), failInserts(ready));
        for (int x = 0; x < 10; x++) {
            recorder.record(Action.BLOCK_PLACE, Actors.NATURE, world, x, 64, 0, "minecraft:stone", "minecraft:air",
                    0, null);
        }
        writer.flush().get(20, TimeUnit.SECONDS);
        WriterStats failed = writer.stats();
        assertTrue(failed.failures() > 0, failed.toString());
        assertEquals(10, failed.unsaved(), failed.toString());

        execute(ready.home().database(), "DROP TRIGGER " + TRIGGER);
        // Smaller positions: had the failed batch been numbered again with these, they would rank first.
        for (int x = -10; x < 0; x++) {
            recorder.record(Action.BLOCK_PLACE, Actors.NATURE, world, x, 64, 0, "minecraft:stone", "minecraft:air",
                    0, null);
        }
        // The writer may still be ending the failed attempt, which answers that not all is stored.
        awaitSaved(writer);

        List<Row> rows = rows(ready);
        assertEquals(20, rows.size());
        assertOnGrid(rows);
        long firstGroupMax = rows.stream().filter(row -> row.x() >= 0).mapToLong(Row::id).max().orElseThrow();
        long secondGroupMin = rows.stream().filter(row -> row.x() < 0).mapToLong(Row::id).min().orElseThrow();
        assertTrue(firstGroupMax < secondGroupMin, rows.toString());
        assertEquals(0, writer.stats().queued());
    }

    @Test
    public void spooledEventsCarryFinalStampsAndReplayAsTheyAreAndNumberingStartsPastTheNewestStoredSlot()
            throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        World world = server.addSimpleWorld("world");
        TestPlugins.flush();
        long future = slotNow() + 50;
        TestPlugins.bean(EventStore.class).write(ready.home(), ready.node(),
                TestPlugins.bean(StorageManager.class).worldScope(),
                List.of(new PendingEvent(EventIds.slotStamp(future, 0), "world", BlockPositions.pack(999, 64, 0),
                        Actors.NATURE, Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, null)));
        execute(ready.home().database(), failInserts(ready));
        EventRecorder recorder = TestPlugins.bean(EventRecorder.class);
        for (int x = 4; x >= 0; x--) {
            recorder.record(Action.BLOCK_PLACE, Actors.NATURE, world, x, 64, 0, "minecraft:stone", "minecraft:air",
                    0, null);
        }

        stop();
        List<PendingEvent> spooled = spooled();
        assertEquals(5, spooled.size());
        List<Long> expectedIds = spooled.stream()
                .map(event -> EventIds.fromStamp(event.stamp(), ready.node().node())).sorted().toList();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + saved.resolve("hawkeye.db"));
                Statement statement = connection.createStatement()) {
            statement.execute("DROP TRIGGER " + TRIGGER);
        }
        start();

        StorageState.Ready restarted = TestPlugins.awaitStorage();
        assertEquals(ready.node().node(), restarted.node().node());
        TestPlugins.flush();
        List<Row> rows = rows(restarted).stream().filter(row -> row.x() != 999).toList();
        assertEquals(expectedIds, rows.stream().map(Row::id).toList());
        assertOnGrid(rows);
        assertEquals(List.of(0, 1, 2, 3, 4), rows.stream().map(Row::x).toList(), "ranked by position");
        assertTrue(spooledFiles().isEmpty());

        World again = server.addSimpleWorld("world");
        TestPlugins.bean(EventRecorder.class).record(Action.BLOCK_PLACE, Actors.NATURE, again, 777, 64, 0,
                "minecraft:stone", "minecraft:air", 0, null);
        TestPlugins.flush();
        Row fresh = rows(restarted).stream().filter(row -> row.x() == 777).findFirst().orElseThrow();
        assertTrue(EventIds.slot(fresh.id()) > future, "after a restart numbering starts past the newest stored "
                + "slot: " + EventIds.slot(fresh.id()) + " <= " + future);
    }

    @Test
    public void aLongQueueIsEncodedAheadOfTheWriterAndStoredInOrderWithEachEventsOwnPayload() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        EventQueue queue = new EventQueue(config);
        EventWriter writer = new EventWriter(queue, TestPlugins.bean(StorageManager.class),
                TestPlugins.bean(EventStore.class), new SpoolBacklog(TestPlugins.bean(EventSpool.class)), TestPlugins.bean(EventClock.class), config);
        // More than a batch, and more than a whole number of insert statements.
        List<Encoded> events = IntStream.range(0, 2_300).mapToObj(Encoded::new).toList();
        events.forEach(queue::offer);
        CountDownLatch ahead = new CountDownLatch(1);
        // The writer takes nothing until another thread has encoded the last event, one failure on the way.
        events.getFirst().before = ahead;
        events.getLast().after = ahead;
        writer.onEnable();
        try {
            assertInstanceOf(SaveResult.Saved.class, writer.save().get(20, TimeUnit.SECONDS));
        } finally {
            writer.onDisable();
        }
        assertEquals(0, ahead.getCount(), "encoded by another thread than the writer's");

        // The work ahead cannot even begin: the first of these fails when it is asked whether it is encoded.
        EventQueue next = new EventQueue(config);
        EventWriter alone = new EventWriter(next, TestPlugins.bean(StorageManager.class),
                TestPlugins.bean(EventStore.class), new SpoolBacklog(TestPlugins.bean(EventSpool.class)), TestPlugins.bean(EventClock.class), config);
        IntStream.range(2_300, 3_300).mapToObj(Encoded::new).forEach(next::offer);
        alone.onEnable();
        try {
            assertInstanceOf(SaveResult.Saved.class, alone.save().get(20, TimeUnit.SECONDS), "nothing is lost by it");
        } finally {
            alone.onDisable();
        }
        List<Integer> stored = ready.home().database().read(connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT pos, data FROM "
                            + ready.home().database().sql().tables().event() + " ORDER BY id")) {
                List<Integer> found = new ArrayList<>();
                while (rows.next()) {
                    int x = ByteBuffer.wrap(rows.getBytes(2)).getInt();
                    assertEquals(BlockPositions.x(rows.getLong(1)), x, "its own payload");
                    found.add(x);
                }
                return found;
            }
        });
        assertEquals(IntStream.range(0, 3_300).boxed().toList(), stored);
    }

    @Test
    public void noItemIsEncodedAheadAnyMoreOnceThatHasStoppedAlsoOnAnInterruptedThread() {
        EventQueue queue = new EventQueue(TestPlugins.bean(HawkeyeConfigProvider.class));
        AtomicInteger begun = new AtomicInteger();
        AtomicInteger ended = new AtomicInteger();
        AtomicBoolean over = new AtomicBoolean();
        Thread stopping = Thread.currentThread();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        IntStream.range(0, 1_000).forEach(i -> queue.offer(new Encoded(i) {
            @Override
            public int prepare() {
                begun.incrementAndGet();
                // Under way until the thread that stops the work waits for it.
                while (stopping.getState() != Thread.State.TIMED_WAITING && !over.get()
                        && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
                return ended.incrementAndGet();
            }
        }));
        AheadEncoder ahead = new AheadEncoder();
        ahead.start(queue, 1_000);
        while (begun.get() == 0 && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }

        stopping.interrupt();
        ahead.stop();
        int done = ended.get();
        over.set(true);
        assertTrue(Thread.interrupted(), "the interruption is passed on");
        assertTrue(done > 0);
        assertEquals(begun.get(), done, "an item is still being encoded");
        ahead.start(queue, 1_000);
        ahead.stop();
        assertEquals(done, begun.get(), "nothing begins again");
    }

    @Test
    public void whatHoppersMoveWaitsToBeAddedUpUntilItIsOldEnoughOrTheServerStops() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        server.addSimpleWorld("world");
        TestPlugins.flush();
        // A writer of its own, on its own queue and clock: the plugin's writer stays idle.
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        EventQueue queue = new EventQueue(config);
        FailingClock clock = new FailingClock();
        EventClock stamps = new EventClock(clock);
        EventWriter writer = new EventWriter(queue, TestPlugins.bean(StorageManager.class),
                TestPlugins.bean(EventStore.class), new SpoolBacklog(TestPlugins.bean(EventSpool.class)), stamps, config);
        Database database = ready.home().database();
        // A queue longer than the writer has room for is not cut between the two ends of a transfer.
        EventQueue longer = new EventQueue(config);
        longer.offer(placed(1));
        for (int i = 0; i < 2; i++) {
            longer.offer(moved(stamps, Action.CONTAINER_WITHDRAW, 5));
            longer.offer(moved(stamps, Action.CONTAINER_DEPOSIT, 6));
        }
        longer.offer(moved(stamps, Action.CONTAINER_WITHDRAW, 5));
        assertEquals(List.of(Action.BLOCK_PLACE, Action.CONTAINER_WITHDRAW, Action.CONTAINER_DEPOSIT),
                EventIntake.take(longer, 2).stream().map(PendingEvent::action).toList());
        assertEquals(List.of(Action.CONTAINER_WITHDRAW, Action.CONTAINER_DEPOSIT),
                EventIntake.take(longer, 2).stream().map(PendingEvent::action).toList());
        assertEquals(List.of(Action.CONTAINER_WITHDRAW),
                EventIntake.take(longer, 2).stream().map(PendingEvent::action).toList(), "the last one queued");
        // Queued before the writer starts, so that it takes both ends of every transfer in one go.
        for (int i = 0; i < 40; i++) {
            queue.offer(moved(stamps, Action.CONTAINER_WITHDRAW, 5));
            queue.offer(moved(stamps, Action.CONTAINER_DEPOSIT, 6));
        }
        queue.offer(placed(9));
        writer.onEnable();
        try {
            // The two ends wait, added up and counted as queued, while the other event is written.
            await(() -> writer.stats().written() == 1 && writer.stats().queued() == 2);
            assertFalse(writer.storing(), "nothing is on its way into the database, so a status has to try it");

            // A batch that failed is written again when someone asks for everything: the answer waits for what
            // is held, too.
            long failures = writer.stats().failures();
            execute(database, failInserts(ready));
            try {
                queue.offer(placed(10));
                await(() -> writer.stats().failures() > failures);
            } finally {
                execute(database, "DROP TRIGGER " + TRIGGER);
            }
            // Asked while the writer waits after the failure, it answers at once that not all is stored; ask again.
            awaitSaved(writer);
            assertEquals(List.of(5, 6, 9, 10), rows(ready).stream().map(Row::x).sorted().toList());

            // Old enough: written without anyone asking.
            queue.offer(moved(stamps, Action.CONTAINER_WITHDRAW, 5));
            queue.offer(moved(stamps, Action.CONTAINER_DEPOSIT, 6));
            clock.advance(TimeUnit.SECONDS.toMillis(61));
            await(() -> writer.stats().written() == 6 && writer.stats().queued() == 0);
        } finally {
            writer.onDisable();
        }
        assertEquals(List.of(5, 5, 6, 6, 9, 10), rows(ready).stream().map(Row::x).sorted().toList());

        // A stop while the database cannot be read: what the queue still holds is added up on its way to the spool.
        String table = database.sql().tables().event();
        EventQueue late = new EventQueue(config);
        EventWriter stopping = new EventWriter(late, TestPlugins.bean(StorageManager.class),
                TestPlugins.bean(EventStore.class), new SpoolBacklog(TestPlugins.bean(EventSpool.class)), stamps, config);
        execute(database, "ALTER TABLE " + table + " RENAME TO " + table + "_hidden");
        try {
            stopping.onEnable();
            for (int i = 0; i < 3; i++) {
                late.offer(moved(stamps, Action.CONTAINER_WITHDRAW, 5));
                late.offer(moved(stamps, Action.CONTAINER_DEPOSIT, 6));
            }
            stopping.onDisable();
        } finally {
            execute(database, "ALTER TABLE " + table + "_hidden RENAME TO " + table);
        }
        assertEquals(List.of("CONTAINER_WITHDRAW 3", "CONTAINER_DEPOSIT 3"),
                spooled().stream().map(event -> event.action() + " " + event.amount()).toList());
    }

    @Test
    public void aSpoolFileThatCannotBeWrittenDoesNotHoldBackNewEvents() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        World world = server.addSimpleWorld("world");
        TestPlugins.flush();
        execute(ready.home().database(), failInserts(ready));
        EventRecorder recorder = TestPlugins.bean(EventRecorder.class);
        for (int x = 0; x < 3; x++) {
            recorder.record(Action.BLOCK_PLACE, Actors.NATURE, world, x, 64, 0, "minecraft:stone", "minecraft:air",
                    0, null);
        }

        stop();
        long newestSpooled = spooled().stream()
                .mapToLong(event -> EventIds.fromStamp(event.stamp(), ready.node().node())).max().orElseThrow();
        // From now on only the spooled events fail to insert.
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + saved.resolve("hawkeye.db"));
                Statement statement = connection.createStatement()) {
            statement.execute("DROP TRIGGER " + TRIGGER);
            statement.execute("CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON "
                    + ready.home().database().sql().tables().event() + " WHEN NEW.id <= " + newestSpooled
                    + " BEGIN SELECT RAISE(ABORT, 'writer test'); END");
        }
        start();

        StorageState.Ready restarted = TestPlugins.awaitStorage();
        World again = server.addSimpleWorld("world");
        EventRecorder restartedRecorder = TestPlugins.bean(EventRecorder.class);
        restartedRecorder.record(Action.BLOCK_PLACE, Actors.NATURE, again, 50, 64, 0, "minecraft:stone",
                "minecraft:air", 0, null);
        // Alone, the file looks like an outage at first. A flush that meets the end of that attempt gets its answer.
        EventWriter writer = TestPlugins.bean(EventWriter.class);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        do {
            TestPlugins.flush();
        } while (writer.stats().written() == 0 && System.nanoTime() < deadline);
        List<Row> placed = rows(restarted).stream().filter(row -> row.x() == 50).toList();
        assertEquals(1, placed.size(), "the new event is stored although the spool is stuck");
        assertTrue(EventIds.slot(placed.getFirst().id()) > EventIds.slot(newestSpooled),
                "new ids start past every spooled slot");
        // Now the writer knows that it is the file: one flush is enough.
        restartedRecorder.record(Action.BLOCK_PLACE, Actors.NATURE, again, 51, 64, 0, "minecraft:stone",
                "minecraft:air", 0, null);
        TestPlugins.flush();

        assertEquals(1, rows(restarted).stream().filter(row -> row.x() == 51).count(), "and so is the one after it");
        assertEquals(1, spooledFiles().size(), "the spool file waits for its next attempt");
        // The three events in it are missing all the same: a rollback must not run without them.
        SaveResult.Unsaved unsaved = assertInstanceOf(SaveResult.Unsaved.class,
                writer.save().get(20, TimeUnit.SECONDS));
        assertEquals(3, unsaved.waiting());
        assertTrue(unsaved.reason().contains("writer test"), unsaved.reason());
    }

    @Test
    public void anUnexpectedFailureDoesNotStopTheWriter() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        server.addSimpleWorld("world");
        TestPlugins.flush();
        // A writer of its own, on its own queue, whose clock throws once: the plugin's writer stays idle.
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        EventQueue queue = new EventQueue(config);
        FailingClock clock = new FailingClock();
        EventWriter writer = new EventWriter(queue, TestPlugins.bean(StorageManager.class),
                TestPlugins.bean(EventStore.class), new SpoolBacklog(TestPlugins.bean(EventSpool.class)), new EventClock(clock), config);
        writer.onEnable();
        try {
            writer.flush().get(20, TimeUnit.SECONDS);
            clock.failNext(new IllegalStateException("writer test"));
            queue.offer(placed(1));
            writer.flush().get(20, TimeUnit.SECONDS);
            assertTrue(writer.stats().failures() > 0, writer.stats().toString());

            queue.offer(placed(2));
            // A flush that arrives during the back-off is answered at once with what is stored; ask again.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            do {
                writer.flush().get(20, TimeUnit.SECONDS);
            } while (writer.stats().queued() > 0 && System.nanoTime() < deadline);
            assertEquals(0, writer.stats().queued(), writer.stats().toString());
            assertInstanceOf(SaveResult.Saved.class, writer.save().get(20, TimeUnit.SECONDS), "nothing is lost");

            // An event is gone when the server runs out of memory on its way to the database. The writer goes on, but
            // a rollback must not run without that event.
            long written = writer.stats().written();
            queue.offer(() -> {
                throw new OutOfMemoryError("writer test");
            });
            queue.offer(placed(3));
            long storing = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (writer.stats().written() == written && System.nanoTime() < storing) {
                writer.flush().get(20, TimeUnit.SECONDS);
            }
            SaveResult.Unsaved unsaved = assertInstanceOf(SaveResult.Unsaved.class,
                    writer.save().get(20, TimeUnit.SECONDS));
            assertEquals("some events may be lost (writer test), restart the server", unsaved.reason());
            assertEquals(unsaved.reason(), writer.stats().failure().orElseThrow().reason());
        } finally {
            writer.onDisable();
        }
        assertEquals(List.of(1, 2, 3), rows(ready).stream().map(Row::x).sorted().toList());
    }

    @Test
    public void aSecondKindOfFailureIsShownAtOnce() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        server.addSimpleWorld("world");
        TestPlugins.flush();
        Database database = ready.home().database();
        String table = database.sql().tables().event();
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        EventQueue queue = new EventQueue(config);
        EventWriter reader = new EventWriter(queue, TestPlugins.bean(StorageManager.class),
                TestPlugins.bean(EventStore.class), new SpoolBacklog(TestPlugins.bean(EventSpool.class)), TestPlugins.bean(EventClock.class), config);
        try (ConsoleLines console = ConsoleLines.attach()) {
            execute(database, "ALTER TABLE " + table + " RENAME TO " + table + "_hidden");
            boolean hidden = true;
            reader.onEnable();
            try {
                reader.flush().get(20, TimeUnit.SECONDS);
                // No write succeeds before the event's fails: it continues the run of failures the read began.
                try (RefusedWrites heartbeats = RefusedWrites.ofHeartbeats(database)) {
                    execute(database, "ALTER TABLE " + table + "_hidden RENAME TO " + table);
                    hidden = false;
                    execute(database, failInserts(ready));
                    queue.offer(placed(0));

                    String writeFailed = awaitShown(console, reader,
                            "Could not write 1 event(s), keeping them queued (attempt ");
                    assertFalse(writeFailed.contains("(attempt 1)"), writeFailed);
                }
                assertTrue(shown(console).stream().anyMatch(line -> line.startsWith(
                        "Could not read the newest stored id, keeping captured events queued (attempt 1): ")),
                        shown(console).toString());
            } finally {
                if (hidden) {
                    execute(database, "ALTER TABLE " + table + "_hidden RENAME TO " + table);
                }
                execute(database, "DROP TRIGGER IF EXISTS " + TRIGGER);
                reader.onDisable();
            }
        }
    }

    /** What the writers showed on the console. */
    private static @NotNull List<String> shown(@NotNull ConsoleLines console) {
        return console.of(WriterFailures.class.getName()).stream()
                .map(event -> event.getMessage().getFormattedMessage()).toList();
    }

    /** Flushes until the console shows a line starting with {@code start}, and returns that line. */
    private static @NotNull String awaitShown(@NotNull ConsoleLines console, @NotNull EventWriter writer,
                                              @NotNull String start) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Optional<String> line = shown(console).stream().filter(text -> text.startsWith(start)).findFirst();
            if (line.isPresent()) {
                return line.get();
            }
            writer.flush().get(20, TimeUnit.SECONDS);
            Thread.sleep(20);
        }
        throw new AssertionError("not shown: " + start + " in " + shown(console));
    }

    /** Disables the plugin (the writer drains and spools) and saves its data folder. */
    private void stop() throws IOException {
        server.getPluginManager().disablePlugin(plugin);
        copy(plugin.getDataPath(), saved);
    }

    /** Starts a new server whose plugin folder holds what {@link #stop()} saved. */
    private void start() throws IOException {
        String folder = plugin.getDataPath().getFileName().toString();
        MockBukkit.unmock();
        server = MockBukkit.mock();
        // Every mocked server has its own temporary plugins folder: find it through a probe plugin.
        copy(saved, MockBukkit.createMockPlugin("Probe").getDataPath().resolveSibling(folder));
        plugin = TestPlugins.load();
    }

    private @NotNull List<PendingEvent> spooled() throws IOException {
        List<PendingEvent> events = new ArrayList<>();
        for (Path file : spooledFiles()) {
            events.addAll(SpoolCodec.decode(Files.readAllBytes(file)));
        }
        return events;
    }

    private @NotNull List<Path> spooledFiles() throws IOException {
        Path folder = plugin.getDataPath().resolve(EventSpool.FOLDER);
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(file -> file.toString().endsWith(".spool")).toList();
        }
    }

    private static void copy(@NotNull Path from, @NotNull Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path path : paths.toList()) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static @NotNull String failInserts(@NotNull StorageState.Ready ready) {
        return "CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON " + ready.home().database().sql().tables().event()
                + " BEGIN SELECT RAISE(ABORT, 'writer test'); END";
    }

    private static void execute(@NotNull Database database, @NotNull String statementSql) throws SQLException {
        database.transaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(statementSql);
            }
            return null;
        });
    }

    /** Every hot row, in id order. */
    private static @NotNull List<Row> rows(@NotNull StorageState.Ready ready) {
        Database database = ready.home().database();
        try {
            return database.read(connection -> {
                try (PreparedStatement statement = connection.prepareStatement("SELECT id, pos, action FROM "
                        + database.sql().tables().event() + " ORDER BY id");
                        ResultSet result = statement.executeQuery()) {
                    List<Row> rows = new ArrayList<>();
                    while (result.next()) {
                        rows.add(new Row(result.getLong(1), result.getLong(2), result.getInt(3)));
                    }
                    return rows;
                }
            });
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Ranks count 0, 1, 2, ... in every slot. */
    private static void assertOnGrid(@NotNull List<Row> rows) {
        for (Map.Entry<Long, List<Row>> slot : bySlot(rows).entrySet()) {
            List<Integer> ranks = slot.getValue().stream().map(row -> EventIds.rank(row.id())).toList();
            List<Integer> expected = Stream.iterate(0, rank -> rank + 1).limit(ranks.size()).toList();
            assertEquals(expected, ranks, "ranks of slot " + slot.getKey());
        }
    }

    private static @NotNull Map<Long, List<Row>> bySlot(@NotNull List<Row> rows) {
        return rows.stream().collect(Collectors.groupingBy(row -> EventIds.slot(row.id()), TreeMap::new,
                Collectors.toList()));
    }

    private static @NotNull PendingEvent placed(int x) {
        return new PendingEvent(TestPlugins.bean(EventClock.class).next(), "world", BlockPositions.pack(x, 64, 0),
                Actors.NATURE, Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, null);
    }

    /** An event whose payload is its x. Encoding ahead fails once at 500, and asking whether it is encoded at 2,300. */
    private static class Encoded implements QueuedEvent {

        private final int x;
        private final long stamp = TestPlugins.bean(EventClock.class).next();
        private final AtomicBoolean failed = new AtomicBoolean();
        private volatile byte @Nullable [] data;
        private @Nullable CountDownLatch before;
        private @Nullable CountDownLatch after;

        private Encoded(int x) {
            this.x = x;
        }

        @Override
        public @NotNull PendingEvent resolve() {
            if (before != null) {
                try {
                    before.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            encode();
            return new PendingEvent(stamp, "world", BlockPositions.pack(x, 64, 0), Actors.NATURE, Action.BLOCK_PLACE,
                    "minecraft:stone", "minecraft:air", 0, data);
        }

        @Override
        public int prepare() {
            if (x == 500 && failed.compareAndSet(false, true)) {
                throw new IllegalStateException("encoding ahead fails once");
            }
            encode();
            if (after != null) {
                after.countDown();
            }
            return Integer.BYTES;
        }

        @Override
        public boolean encoded() {
            if (x == 2_300 && failed.compareAndSet(false, true)) {
                throw new IllegalStateException("encoding ahead cannot begin once");
            }
            return data != null;
        }

        private void encode() {
            data = ByteBuffer.allocate(Integer.BYTES).putInt(x).array();
        }
    }

    /** One end of a hopper's transfer of an iron ingot. */
    private static @NotNull PendingEvent moved(@NotNull EventClock stamps, @NotNull Action action, int x) {
        return new PendingEvent(stamps.next(), "world", BlockPositions.pack(x, 64, 0), Actors.HOPPER, action,
                "minecraft:iron_ingot", "minecraft:chest", 1, null);
    }

    /** Asks until everything is stored: a request that meets the end of a failed attempt is answered at once. */
    private static void awaitSaved(@NotNull EventWriter writer) throws Exception {
        SaveResult answer = writer.save().get(20, TimeUnit.SECONDS);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!(answer instanceof SaveResult.Saved) && System.nanoTime() < deadline) {
            answer = writer.save().get(20, TimeUnit.SECONDS);
        }
        assertInstanceOf(SaveResult.Saved.class, answer);
    }

    private static void await(@NotNull BooleanSupplier reached) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!reached.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(reached.getAsBoolean(), "not reached within 20 s");
    }

    private static long slotNow() {
        return (System.currentTimeMillis() - EventIds.EPOCH_MILLIS) / EventIds.SLOT_MILLIS;
    }

    /** The system clock, set ahead by {@link #advance}; the first reading after {@link #failNext} throws. */
    private static final class FailingClock extends Clock {

        private final AtomicReference<RuntimeException> next = new AtomicReference<>();
        private final AtomicLong ahead = new AtomicLong();

        private void advance(long millis) {
            ahead.addAndGet(millis);
        }

        private void failNext(@NotNull RuntimeException failure) {
            next.set(failure);
        }

        @Override
        public long millis() {
            RuntimeException failure = next.getAndSet(null);
            if (failure != null) {
                throw failure;
            }
            return System.currentTimeMillis() + ahead.get();
        }

        @Override
        public @NotNull Instant instant() {
            return Instant.ofEpochMilli(millis());
        }

        @Override
        public @NotNull ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public @NotNull Clock withZone(@NotNull ZoneId zone) {
            return this;
        }
    }

    /**
     * A stored row.
     *
     * @param id       the event id
     * @param position the packed position
     * @param action   the action code
     */
    private record Row(long id, long position, int action) {

        private int x() {
            return BlockPositions.x(position);
        }
    }
}
