package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.diagnostic.ConsoleLines;
import gg.moonrise.hawkeye.core.queue.spool.EventSpool;
import gg.moonrise.hawkeye.core.queue.spool.SpoolBacklog;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.status.StatusService;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.DatabaseFactory;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedPair;
import gg.moonrise.hawkeye.entity.storage.SaveResult;
import gg.moonrise.hawkeye.entity.storage.WriterStats;
import gg.moonrise.hawkeye.support.RefusedWrites;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * The writer while the database cannot take events: it must sleep, not spin on a queue holding a full batch
 * it cannot drain (it did, at one core, and retried a failing batch without any back-off).
 */
public class EventWriterOutageTest {

    private static final String TRIGGER = "writer_outage_fail";

    /** How far ahead of the events a clock is for which their second is over, so that a writer takes them at once. */
    private static final long SECOND_OVER = 3_000;

    private TestHawkeyePlugin plugin;
    /** The clock of the writers the tests make themselves. */
    private FailingClock clock;

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        plugin = TestPlugins.load();
        clock = new FailingClock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aWriterWaitingForTheDatabaseSleepsWithAFullBatchQueuedAndStillAnswersFlushes() throws Exception {
        TestPlugins.awaitStorage();
        HawkeyeConfigProvider config = settings("writer:\n  queue-capacity: 2000\n");
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, TestPlugins.stillConnecting(plugin, config), config);
        Thread thread = started(writer);
        try {
            fillABatch(queue, config);
            long cpu = cpuMillis(thread, 1_000);
            assertTrue(cpu < 200, "the writer used " + cpu + " ms of CPU in 1 s waiting for the database");

            long start = System.nanoTime();
            writer.flush().get(5, TimeUnit.SECONDS);
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue(waited < 2_000, "a flush waited " + waited + " ms for a writer with nothing it can write");

            try (ConsoleLines console = ConsoleLines.attach()) {
                while (queue.offer(placed(0))) {
                    // Until it is full.
                }
                await(() -> !console.of(DropNotice.class.getName()).isEmpty());
            }
        } finally {
            writer.onDisable();
        }
    }

    @Test
    public void aFailingBatchIsRetriedWithBackOffWhileAFullBatchIsQueued() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        TestPlugins.flush();
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        Database database = ready.home().database();
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, TestPlugins.bean(StorageManager.class), config);
        Thread thread = started(writer);
        execute(database, "CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON " + database.sql().tables().event()
                + " BEGIN SELECT RAISE(ABORT, 'writer outage test'); END");
        try {
            queue.offer(placed(0));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (writer.stats().failures() == 0 && System.nanoTime() < deadline) {
                writer.flush().get(20, TimeUnit.SECONDS);
            }
            assertTrue(writer.stats().failures() > 0, writer.stats().toString());
            // The failed batch stays at the head, so the queue is not drained and holds a full batch from now on.
            fillABatch(queue, config);
            long before = writer.stats().failures();
            long cpu = cpuMillis(thread, 1_500);
            long attempts = writer.stats().failures() - before;
            // Back-off after the first failure: 0.5 s, 1 s, 2 s, ...
            assertTrue(attempts <= 3, attempts + " attempts in 1.5 s: " + writer.stats());
            assertTrue(cpu < 300, "the writer used " + cpu + " ms of CPU in 1.5 s of back-off");
        } finally {
            execute(database, "DROP TRIGGER IF EXISTS " + TRIGGER);
            writer.onDisable();
        }
    }

    @Test
    public void aShutdownSpoolsWhatASlowDatabaseDoesNotTakeInTime() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        TestPlugins.flush();
        HawkeyeConfigProvider config = smallBatches();
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, TestPlugins.bean(StorageManager.class), config);
        // Far more than the timeout for what the writer numbers at once.
        slowInserts(ready, 3_000);
        int events = 32_000;
        for (int i = 0; i < events; i++) {
            queue.offer(placed(i));
        }
        writer.onEnable();
        writer.flush();
        await(() -> writer.stats().batches() > 0);
        writer.onDisable();

        WriterStats stats = writer.stats();
        // A batch whose answer came late was spooled and then written, so spooled() may count more than still waits.
        assertTrue(stats.onDisk() > 0 && stats.spooled() >= stats.onDisk(), stats.toString());
        assertEquals(events, stats.written() + stats.unsaved(), "none is lost: " + stats);

        // The next start is stopped as well, while it writes that spool.
        EventWriter next = writer(new EventQueue(config), TestPlugins.bean(StorageManager.class), config);
        next.onEnable();
        await(() -> next.stats().batches() > 0);
        long start = System.nanoTime();
        next.onDisable();
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        WriterStats left = next.stats();
        assertTrue(waited < 5_000 && left.onDisk() > 0, "it went on for " + waited + " ms after the stop: " + left);
        assertEquals(stats.onDisk(), left.written() + left.unsaved(), "none is lost: " + left);

        // This waits for the transaction that may still be under way. The database can have taken that one too.
        execute(ready.home().database(), "DROP TRIGGER " + TRIGGER);
        long stored = events(ready.home().database());
        assertTrue(stored + left.onDisk() >= events, stored + " events are stored: " + left);

        EventWriter last = writer(new EventQueue(config), TestPlugins.bean(StorageManager.class), config);
        last.onEnable();
        try {
            awaitSaved(last);
        } finally {
            last.onDisable();
        }
        assertEquals(List.of(), spoolFiles());
        assertIterableEquals(IntStream.range(0, events).boxed().toList(), places(ready.home().database()),
                "every event is stored once, in order");
    }

    @Test
    public void aStopThatCannotWaitForTheWriterEndsItsDatabaseThreadAndTheEventAtHandIsStillKept() throws Exception {
        TestPlugins.awaitStorage();
        TestPlugins.flush();
        HawkeyeConfigProvider config = smallBatches();
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, TestPlugins.bean(StorageManager.class), config);
        Set<Thread> others = threads("Hawkeye-Database");
        CountDownLatch taken = new CountDownLatch(1);
        CompletableFuture<PendingEvent> encoded = new CompletableFuture<>();
        queue.offer(() -> {
            taken.countDown();
            // The interrupt at the end of the stop does not get the writer out of here.
            return encoded.join();
        });
        writer.onEnable();
        try {
            assertTrue(awaitLatch(taken));
            Set<Thread> own = threads("Hawkeye-Database");
            own.removeAll(others);
            assertEquals(1, own.size(), own.toString());
            // Interrupted, the caller waits no longer, as when the time is up.
            Thread.currentThread().interrupt();
            writer.onDisable();
            Thread database = own.iterator().next();
            database.join(TimeUnit.SECONDS.toMillis(20));
            assertFalse(database.isAlive(), "it does not stay for as long as the writer is held up");
        } finally {
            Thread.interrupted();
            encoded.complete(placed(1));
        }
        await(() -> writer.stats().onDisk() == 1);
        assertEquals(1, spoolFiles().size());
    }

    @Test
    public void aFlushIsAnsweredWhileALargeEditKeepsTheWriterBusy() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        TestPlugins.flush();
        HawkeyeConfigProvider config = smallBatches();
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, TestPlugins.bean(StorageManager.class), config);
        slowInserts(ready, 100);
        AtomicBoolean editing = new AtomicBoolean(true);
        Thread edit = Thread.ofPlatform().daemon().start(() -> {
            int x = 0;
            while (editing.get()) {
                if (queue.size() < 2_000) {
                    queue.offer(placed(x++));
                } else {
                    Thread.onSpinWait();
                }
            }
        });
        writer.onEnable();
        try {
            await(() -> writer.stats().batches() > 0);
            writer.flush().get(20, TimeUnit.SECONDS);
            assertTrue(edit.isAlive(), "answered while the edit goes on");
        } finally {
            editing.set(false);
            writer.onDisable();
        }
    }

    @Test
    public void savingTellsWhatIsNotStoredAndWhyUntilTheDatabaseTakesWritesAgain() throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        EventWriter writer = TestPlugins.bean(EventWriter.class);
        assertInstanceOf(SaveResult.Saved.class, save(writer));

        try (RefusedWrites refused = RefusedWrites.ofEvents(database)) {
            TestPlugins.bean(EventQueue.class).offer(placed(1));
            assertUnsaved(1, save(writer));
            // Asked during the back-off: tried again at once, not answered with the state before.
            assertUnsaved(1, save(writer));
        }
        awaitSaved(writer);

        // Nothing to store, so only a write of its own shows it. It stays shown while nobody asks, and goes by itself.
        try (RefusedWrites refused = RefusedWrites.ofHeartbeats(database)) {
            assertUnsaved(0, save(writer));
            long failures = writer.stats().failures();
            await(() -> writer.stats().failures() > failures);
            assertEquals(Optional.of(true), writer.stats().failure().map(failure ->
                    failure.reason().contains(RefusedWrites.REASON)), writer.stats().toString());
        }
        await(() -> writer.stats().failure().isEmpty());
        await(() -> reported("The database takes no writes (attempt 1): ") == 1);
        // The next outage is reported anew, although no event was stored in between.
        try (RefusedWrites refused = RefusedWrites.ofHeartbeats(database)) {
            assertUnsaved(0, save(writer));
        }
        awaitSaved(writer);
        await(() -> reported("The database takes no writes (attempt 1): ") == 2);
    }

    /** The one who is told that everything is saved asks again at once, on the writer's thread and within its pass. */
    @Test
    public void aSaveAskedAfterTheLastWriteOfAPassTriesTheDatabaseUnlessAnEventOfItsOwnIsStored() throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        TestPlugins.flush();
        EventQueue queue = TestPlugins.bean(EventQueue.class);
        EventWriter writer = TestPlugins.bean(EventWriter.class);
        for (boolean another : new boolean[] {true, false}) {
            AtomicReference<RefusedWrites> refused = new AtomicReference<>();
            try {
                CompletableFuture<SaveResult> second;
                try (Connection other = DriverManager.getConnection("jdbc:sqlite:" + plugin.getDataPath().resolve(
                        "hawkeye.db")); Statement statement = other.createStatement()) {
                    // The write of the event waits for the lock until the next question is in place.
                    statement.execute("BEGIN IMMEDIATE");
                    queue.offer(placed(1));
                    CompletableFuture<SaveResult> first = writer.save();
                    second = first.thenCompose(result -> {
                        assertInstanceOf(SaveResult.Saved.class, result);
                        refused.set(refusedHeartbeats(database));
                        if (another) {
                            queue.offer(placed(2));
                        }
                        return writer.save();
                    });
                    assertFalse(first.isDone(), "the lock holds its event back");
                    statement.execute("ROLLBACK");
                }
                SaveResult result = second.get(20, TimeUnit.SECONDS);
                if (another) {
                    assertInstanceOf(SaveResult.Saved.class, result);
                    writer.flush().get(20, TimeUnit.SECONDS);
                    assertEquals(0, writer.stats().failures(), "its event shows that the database works");
                } else {
                    assertUnsaved(0, result);
                }
            } finally {
                if (refused.get() != null) {
                    refused.get().close();
                }
            }
        }
    }

    @Test
    public void aLockedDatabaseShowsInTheStatusLongBeforeItsWriteFailsAndCostsNoEvent() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        TestPlugins.flush();
        EventWriter writer = TestPlugins.bean(EventWriter.class);
        StatusService status = TestPlugins.bean(StatusService.class);
        EventQueue queue = new EventQueue(TestPlugins.bean(HawkeyeConfigProvider.class));
        EventWriter stopping = writer(queue, TestPlugins.bean(StorageManager.class), smallBatches());
        boolean runs = true;
        Set<Thread> others = threads("Hawkeye-Database");
        stopping.onEnable();
        try (Connection other = DriverManager.getConnection("jdbc:sqlite:" + plugin.getDataPath().resolve(
                "hawkeye.db")); Statement statement = other.createStatement()) {
            awaitSaved(stopping);
            Set<Thread> own = threads("Hawkeye-Database");
            own.removeAll(others);
            assertEquals(1, own.size(), own.toString());
            Thread asking = own.iterator().next();

            statement.execute("BEGIN IMMEDIATE");
            // The database refuses a write only after a busy timeout of 15 seconds.
            StatusService.Status shown = status.full().get(10, TimeUnit.SECONDS).status();
            assertTrue(shown.counters().failure().isPresent(), shown.toString());
            CompletableFuture<SaveResult> waiting = writer.save();
            statement.execute("ROLLBACK");
            assertInstanceOf(SaveResult.Saved.class, waiting.get(20, TimeUnit.SECONDS));
            assertTrue(status.full().get(10, TimeUnit.SECONDS).status().counters().failure().isEmpty());

            // MySQL and MariaDB may give no answer for hours; a rollback is refused before that, and neither the
            // events in that statement nor those that come meanwhile stay in memory.
            writer.tune(500, 0);
            statement.execute("BEGIN IMMEDIATE");
            TestPlugins.bean(EventQueue.class).offer(placed(1));
            SaveResult.Unsaved unanswered = assertInstanceOf(SaveResult.Unsaved.class, save(writer));
            assertEquals("the database does not answer", unanswered.reason());
            TestPlugins.bean(EventQueue.class).offer(placed(2));
            await(() -> writer.stats().onDisk() == 2 && writer.stats().queued() == 0);
            // Events that wait show the outage by themselves, so this status asks for no write of its own.
            StatusService.Status outage = status.full().get(10, TimeUnit.SECONDS).status();
            assertEquals(2, outage.counters().onDisk(), outage.toString());
            assertTrue(outage.counters().failure().isPresent(), outage.toString());

            // A server that stops while it writes does not wait for the answer either, and keeps what came meanwhile
            // too. These are of a later second, as each of the two writers numbers the events of a second by itself.
            clock.advance(SECOND_OVER);
            EventClock later = new EventClock(clock);
            queue.offer(placed(3, later));
            clock.advance(SECOND_OVER);
            stopping.flush();
            await(() -> Arrays.stream(asking.getStackTrace()).anyMatch(frame ->
                    frame.getClassName().equals(EventStore.class.getName()) && frame.getMethodName().equals("write")));
            queue.offer(placed(4, later));
            clock.advance(SECOND_OVER);
            runs = false;
            long start = System.nanoTime();
            stopping.onDisable();
            long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue(took < 10_000, "far from the busy timeout: " + took + " ms");
            assertEquals(2, stopping.stats().spooled(), stopping.stats().toString());
            statement.execute("ROLLBACK");
        } finally {
            if (runs) {
                stopping.onDisable();
            }
        }
        awaitSaved(writer);
        // The database may still have taken the third one after the stop. The next start writes it again either way.
        EventWriter next = writer(new EventQueue(TestPlugins.bean(HawkeyeConfigProvider.class)),
                TestPlugins.bean(StorageManager.class), TestPlugins.bean(HawkeyeConfigProvider.class));
        next.onEnable();
        try {
            awaitSaved(next);
        } finally {
            next.onDisable();
        }
        assertEquals(List.of(1, 2, 3, 4), places(ready.home().database()), "each is stored once");
    }

    /**
     * What the database took too long for was written again, and counted again, while it was in a file larger than one
     * transaction or in no file: the spool is switched off, or its disk refuses.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void anAnswerThatComesLateCountsForTheEventsItWasFor(boolean spoolOff) throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        TestPlugins.flush();
        HawkeyeConfigProvider config = settings("writer:\n  max-spool-megabytes: " + (spoolOff ? 0 : 64) + "\n");
        List<PendingEvent> large = new ArrayList<>();
        for (int x = 0; x <= SpoolBacklog.FILE_EVENTS; x++) {
            large.add(placed(x));
        }
        Path folder = TestPlugins.bean(EventSpool.class).write(large).getParent();
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, TestPlugins.bean(StorageManager.class), config);
        writer.tune(200, 0);
        clock.advance(SECOND_OVER);
        try (Connection other = DriverManager.getConnection("jdbc:sqlite:" + plugin.getDataPath().resolve(
                "hawkeye.db")); Statement statement = other.createStatement()) {
            // The last event of the first of two transactions takes longer than the writer waits.
            slowInserts(TestPlugins.awaitStorage(), 4_000_000, "WHEN NEW.pos = "
                    + BlockPositions.pack(SpoolBacklog.FILE_EVENTS - 1, 64, 0));
            writer.onEnable();
            awaitUnanswered(writer);
            awaitSaved(writer);
            execute(database, "DROP TRIGGER " + TRIGGER);
            assertEquals(large.size(), writer.stats().written(), "the first part of the file is not stored again");
            assertEquals(List.of(), spoolFiles());

            if (!spoolOff) {
                // A file in the place of the folder: nothing can be written there.
                Files.delete(folder);
                Files.createFile(folder);
            }
            for (int x = large.size(); x < large.size() + 2; x++) {
                boolean fails = x > large.size();
                statement.execute("BEGIN IMMEDIATE");
                queue.offer(placed(x));
                awaitUnanswered(writer);
                assertEquals(1, writer.stats().queued(), "it is in no file");
                if (fails) {
                    // The statement that waits meets this trigger once the lock is gone.
                    statement.execute("CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON "
                            + database.sql().tables().event() + " BEGIN SELECT RAISE(ABORT, 'refused'); END");
                    statement.execute("COMMIT");
                    await(() -> writer.stats().failure().filter(failure -> failure.reason().contains("refused"))
                            .isPresent());
                    assertEquals(x, writer.stats().written());
                    execute(database, "DROP TRIGGER " + TRIGGER);
                } else {
                    statement.execute("ROLLBACK");
                }
                awaitSaved(writer);
                assertEquals(x + 1, writer.stats().written(), "each is counted once");
            }
        } finally {
            if (Files.isRegularFile(folder)) {
                Files.delete(folder);
            }
            writer.onDisable();
        }
        assertEquals(IntStream.range(0, large.size() + 2).boxed().toList(), places(database), "each is stored once");
    }

    @Test
    public void anOutageKeepsEventsInAFewFilesThatOutliveACrashAndStoresThemAfterwards() throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        TestPlugins.flush();
        EventQueue queue = TestPlugins.bean(EventQueue.class);
        EventWriter writer = TestPlugins.bean(EventWriter.class);
        int events = SpoolBacklog.FILE_EVENTS + 100;
        try (RefusedWrites refused = RefusedWrites.ofEvents(database)) {
            for (int x = 0; x < events; x++) {
                queue.offer(placed(x));
            }
            await(() -> writer.stats().onDisk() == events && writer.stats().queued() == 0);
            // They come one by one on a quiet server, and must not make a file each.
            queue.offer(placed(events));
            await(() -> writer.stats().onDisk() == events + 1);
            assertEquals(2, spoolFiles().size());

            // What a server that crashes now finds when it starts again.
            SpoolBacklog restarted = new SpoolBacklog(TestPlugins.bean(EventSpool.class));
            restarted.scan(() -> true);
            assertEquals(events + 1, restarted.waiting());
            assertUnsaved(events + 1, save(writer));

            // Each of these fills a file, which is encoded in memory: only the first joins what waits in the open one.
            long stamp = TestPlugins.bean(EventClock.class).next();
            for (int x = 1; x <= 3; x++) {
                queue.offer(new PendingEvent(stamp, "world", BlockPositions.pack(events + x, 64, 0), Actors.NATURE,
                        Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, new byte[1024 * 1024]));
            }
            await(() -> writer.stats().onDisk() == events + 4);
            assertEquals(4, spoolFiles().size());

            // Two of one second are taken together, but the first fills a file. Both are kept before the writer sleeps:
            // at a file a second, what waits would fill the queue. Two more failures put the next attempt far off, as
            // that ends the sleeping too.
            assertUnsaved(events + 4, save(writer));
            assertUnsaved(events + 4, save(writer));
            await(EventWriterOutageTest::sleeps);
            stamp = TestPlugins.bean(EventClock.class).next();
            queue.offer(new QueuedPair(new PendingEvent(stamp, "world", BlockPositions.pack(events + 4, 64, 0),
                    Actors.NATURE, Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0,
                    new byte[1024 * 1024 + 1]), placed(events + 5).withStamp(stamp)));
            await(() -> writer.stats().onDisk() > events + 4);
            await(EventWriterOutageTest::sleeps);
            assertEquals(events + 6, writer.stats().onDisk(), "nothing waits in memory while the writer sleeps");
        }
        awaitSaved(writer);
        assertEquals(IntStream.rangeClosed(0, events + 5).boxed().toList(), places(database), "in order, each once");
        assertEquals(List.of(), spoolFiles());
    }

    @Test
    public void eventsStayInMemoryOnceTheSpoolHasReachedItsLimit() throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        TestPlugins.flush();
        HawkeyeConfigProvider config = settings("writer:\n  max-spool-megabytes: 1\n  batch-size: 10\n"
                + "  queue-capacity: 20\n");
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, TestPlugins.bean(StorageManager.class), config);
        List<Integer> stored = new ArrayList<>(List.of(0, 1));
        clock.advance(SECOND_OVER);
        writer.onEnable();
        try (ConsoleLines console = ConsoleLines.attach()) {
            try (RefusedWrites refused = RefusedWrites.ofEvents(database)) {
                for (int x = 0; x < 2; x++) {
                    queue.offer(new PendingEvent(TestPlugins.bean(EventClock.class).next(), "world",
                            BlockPositions.pack(x, 64, 0), Actors.NATURE, Action.BLOCK_PLACE, "minecraft:stone",
                            "minecraft:air", 0, new byte[1024 * 1024]));
                    int kept = x + 1;
                    await(() -> writer.stats().unsaved() == kept && writer.stats().onDisk() == 1);
                }
                long failures = writer.stats().failures();
                await(() -> writer.stats().failures() > failures);
                assertEquals(1, writer.stats().onDisk(), writer.stats().toString());

                for (int x = 2; x < 60; x++) {
                    if (queue.offer(placed(x))) {
                        stored.add(x);
                    }
                }
                await(() -> !console.of(DropNotice.class.getName()).isEmpty());
            }
            awaitSaved(writer);
            writer.onDisable();
            assertEquals(List.of("The write queue is full (writer.queue-capacity). New events are not logged until the"
                    + " database catches up", (60 - stored.size())
                    + " event(s) were not logged because the write queue was full"),
                    console.of(DropNotice.class.getName()).stream()
                            .map(event -> event.getMessage().getFormattedMessage())
                            .map(line -> line.replaceFirst(" \\(details in .*", ""))
                            .toList());
        } finally {
            writer.onDisable();
        }
        assertEquals(stored, places(database));
    }

    @Test
    public void aFileTheDatabaseRefusesDoesNotKeepTheOthersFromBeingStored() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        TestPlugins.flush();
        Database database = ready.home().database();
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        // An earlier run left it. The database takes everything but this event.
        TestPlugins.bean(EventSpool.class).write(List.of(placed(7)));
        execute(database, "CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON " + database.sql().tables().event()
                + " WHEN NEW.pos = " + BlockPositions.pack(7, 64, 0) + " BEGIN SELECT RAISE(ABORT, 'refused'); END");
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, TestPlugins.bean(StorageManager.class), config);
        writer.onEnable();
        try {
            // With nothing else to store this looks like an outage, so the next event goes to the disk as well.
            await(() -> writer.stats().failures() > 0);
            queue.offer(placed(8));
            clock.advance(SECOND_OVER);
            await(() -> writer.stats().written() == 1 && writer.stats().unsaved() == 1);
            assertEquals(List.of(8), places(database));
        } finally {
            writer.onDisable();
        }
    }

    @Test
    public void theFailureIsOverOnceTheFirstFileOfTheOutageIsStored() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        TestPlugins.flush();
        Database database = ready.home().database();
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        for (int x = 0; x < 3; x++) {
            TestPlugins.bean(EventSpool.class).write(List.of(placed(x)));
        }
        EventWriter writer = writer(new EventQueue(config), TestPlugins.bean(StorageManager.class), config);
        String onInsert = "CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON " + database.sql().tables().event();
        execute(database, onInsert + " BEGIN SELECT RAISE(ABORT, 'refused'); END");
        writer.onEnable();
        try {
            // Each file was tried once.
            await(() -> writer.stats().failures() >= 3);
            long outageSince = writer.stats().failure().orElseThrow().sinceMillis();
            // The database works again, but never takes the last file.
            database.transaction(connection -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("DROP TRIGGER " + TRIGGER);
                    return statement.execute(onInsert + " WHEN NEW.pos = " + BlockPositions.pack(2, 64, 0)
                            + " BEGIN SELECT RAISE(ABORT, 'this one'); END");
                }
            });
            await(() -> writer.stats().written() == 2);
            // So the status tells of this file, not of an outage that goes on.
            await(() -> writer.stats().failure().filter(failure -> failure.reason().contains("this one")
                    && failure.sinceMillis() > outageSince).isPresent());
        } finally {
            writer.onDisable();
        }
    }

    /** As a shutdown leaves it: larger than one transaction. The database takes all its events but the last. */
    @Test
    public void aLargeFileRefusedAtItsEndIsOneFailureLeftAloneForAWhileAndNeverStoredAgainFromItsStart()
            throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        TestPlugins.flush();
        List<PendingEvent> events = new ArrayList<>();
        for (int x = 0; x <= SpoolBacklog.FILE_EVENTS; x++) {
            events.add(placed(x));
        }
        TestPlugins.bean(EventSpool.class).write(events);
        execute(database, "CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON " + database.sql().tables().event()
                + " WHEN NEW.pos = " + BlockPositions.pack(SpoolBacklog.FILE_EVENTS, 64, 0)
                + " BEGIN SELECT RAISE(ABORT, 'refused'); END");
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, TestPlugins.bean(StorageManager.class), config);
        writer.onEnable();
        try {
            await(() -> writer.stats().failure().isPresent());
            long since = writer.stats().failure().orElseThrow().sinceMillis();
            queue.offer(placed(-1));
            clock.advance(SECOND_OVER);
            int stored = SpoolBacklog.FILE_EVENTS + 1;
            // Before anybody asks, which would wake the writer: the event does not wait for the rest of the file.
            await(() -> writer.stats().written() == stored && writer.stats().unsaved() == 1);
            awaitRefused(writer, "refused");
            awaitRefused(writer, "refused");
            assertEquals(1, writer.stats().failures(), "the file is left alone, whoever asks");
            assertEquals(since, writer.stats().failure().orElseThrow().sinceMillis());

            clock.advance(TimeUnit.SECONDS.toMillis(15));
            awaitRefused(writer, "refused");
            awaitRefused(writer, "refused");
            assertEquals(1, writer.stats().failures(), "not yet");

            // Nobody asks from here on.
            for (int attempt = 2; attempt <= 3; attempt++) {
                clock.advance(TimeUnit.SECONDS.toMillis(31));
                int failures = attempt;
                await(() -> writer.stats().failures() == failures);
                assertEquals(stored, writer.stats().written(), "the part that is stored is not stored again");
                assertEquals(since, writer.stats().failure().orElseThrow().sinceMillis());
            }
        } finally {
            writer.onDisable();
        }
    }

    @Test
    public void aSpoolFileThatIsGoneDoesNotPassForAWrite() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        TestPlugins.flush();
        Database database = ready.home().database();
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, TestPlugins.bean(StorageManager.class), config);
        execute(database, "CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON " + database.sql().tables().event()
                + " BEGIN SELECT RAISE(ABORT, 'refused'); END");
        TestPlugins.bean(EventSpool.class).write(List.of());
        try (RefusedWrites refused = RefusedWrites.ofHeartbeats(database)) {
            writer.onEnable();
            // Nor does one without an event, which was read over and over while everything else waited.
            assertUnsaved(0, save(writer));
            assertEquals(List.of(), spoolFiles());
            queue.offer(placed(1));
            await(() -> writer.stats().onDisk() == 1);
            for (Path file : spoolFiles()) {
                Files.delete(file);
            }
            // The first attempt finds the file missing; a rollback must not take that for a database that works.
            assertUnsaved(0, save(writer));
            assertTrue(writer.stats().failure().isPresent());
        } finally {
            writer.onDisable();
        }
    }

    @Test
    public void eventsAreKeptOnDiskWhileTheDatabaseHasNeverBeenReached() throws Exception {
        TestPlugins.awaitStorage();
        JavaPlugin other = MockBukkit.createMockPlugin("Unreachable");
        HawkeyeConfigProvider config = settings(other,
                "storage:\n  sqlite-file: down.db\n  connection-timeout-millis: 250\n");
        // A folder in the place of the database file.
        Path down = Files.createDirectory(other.getDataPath().resolve("down.db"));
        StorageManager storage = new StorageManager(other, config, TestPlugins.bean(DatabaseFactory.class),
                TestPlugins.bean(DictionaryRepository.class), TestPlugins.bean(ActorRepository.class),
                TestPlugins.bean(ServerRepository.class), TestPlugins.bean(HawkeyeExecutors.class),
                TestPlugins.bean(Clock.class));
        EventQueue queue = new EventQueue(config);
        EventWriter writer = new EventWriter(queue, storage, TestPlugins.bean(EventStore.class),
                new SpoolBacklog(new EventSpool(other, TestPlugins.bean(Clock.class))), new EventClock(clock), config);
        storage.onEnable();
        try {
            await(() -> storage.state() instanceof StorageState.Failed);
            // Its second does not end before the clock goes on.
            clock.stop();
            queue.offer(placed(1));
            writer.onEnable();
            try {
                await(() -> writer.stats().queued() == 1 && queue.size() == 0);
                clock.advance(SECOND_OVER);
                await(() -> writer.stats().onDisk() == 1);
                Files.delete(down);
                await(() -> writer.stats().written() == 1 && writer.stats().unsaved() == 0);
                queue.offer(placed(2));
                awaitSaved(writer);
                assertEquals(List.of(1, 2), places(storage.home().database()));
            } finally {
                writer.onDisable();
            }
        } finally {
            storage.close();
        }
    }

    @Test
    public void theStatusShowsADatabaseThatAnswersNoReadEither() throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        TestPlugins.flush();
        StatusService status = TestPlugins.bean(StatusService.class);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // As a table locked on MySQL or MariaDB does to everyone else.
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> {
            try {
                database.exclusive(Duration.ofSeconds(10), connection -> {
                    held.countDown();
                    return awaitLatch(release);
                });
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            assertTrue(awaitLatch(held));
            StatusService.Full shown = status.full().get(10, TimeUnit.SECONDS);
            assertEquals("the database does not answer",
                    shown.status().counters().failure().orElseThrow().reason());
            assertEquals(StatusService.ArchiveTotals.UNKNOWN, shown.archive());
        } finally {
            release.countDown();
        }
        holder.get(10, TimeUnit.SECONDS);
        await(() -> status.status().counters().failure().isEmpty());
        assertEquals(0, status.full().get(10, TimeUnit.SECONDS).archive().segments());
    }

    @Test
    public void nothingCountsAsSavedWhileTheSpoolCannotBeRead() throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        TestPlugins.flush();
        EventSpool spool = TestPlugins.bean(EventSpool.class);
        for (boolean wholeFolder : new boolean[] {true, false}) {
            // Numbered in the second that is running, as a server restarted at once leaves them.
            long slot = EventIds.stampSlot(TestPlugins.bean(EventClock.class).next());
            int rank = wholeFolder ? 0 : 2;
            Path file = spool.write(List.of(placed(1).withStamp(EventIds.slotStamp(slot, rank)),
                    placed(2).withStamp(EventIds.slotStamp(slot, rank + 1))));
            long rows = events(database);
            EventQueue queue = new EventQueue(TestPlugins.bean(HawkeyeConfigProvider.class));
            queue.offer(placed(3));
            EventWriter writer = new EventWriter(queue,
                    TestPlugins.bean(StorageManager.class), TestPlugins.bean(EventStore.class),
                    new SpoolBacklog(spool), TestPlugins.bean(EventClock.class),
                    TestPlugins.bean(HawkeyeConfigProvider.class));
            writer.tune(20_000, 0);
            Path aside = plugin.getDataPath().resolve("aside");
            Path obstacle = wholeFolder ? file.resolveSibling("unfinished.spool.tmp") : file;
            if (!wholeFolder) {
                Files.move(file, aside);
            }
            // Neither can a folder be read as a file, nor one that is not empty be deleted as an unfinished file is
            // before anything in the spool is looked at.
            Files.createDirectories(obstacle.resolve("content"));
            try {
                writer.onEnable();
                SaveResult.Unsaved unsaved = assertInstanceOf(SaveResult.Unsaved.class, save(writer));
                assertTrue(unsaved.reason().startsWith("the spool cannot be read"), unsaved.reason());
                assertEquals(unsaved.reason(), writer.stats().failure().orElseThrow().reason());
                await(() -> writer.stats().written() == 1);

                // Once it can be read, its events are counted and stored without a restart.
                try (RefusedWrites refused = RefusedWrites.ofEvents(database)) {
                    if (!wholeFolder) {
                        // Before the obstacle goes: a look in between would find nothing left to wait for.
                        Files.move(aside, spool.next());
                    }
                    Files.delete(obstacle.resolve("content"));
                    Files.delete(obstacle);
                    // The pass that is under way may still have met the obstacle.
                    await(() -> writer.stats().unsaved() == 2);
                    awaitRefused(writer, RefusedWrites.REASON);
                }
                awaitSaved(writer);
                assertEquals(rows + 3, events(database), "the new event took the id of a spooled one");
            } finally {
                writer.onDisable();
            }
        }
    }

    private static boolean awaitLatch(@NotNull CountDownLatch latch) {
        try {
            return latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** The x of every stored event of this test, in the order of their ids. */
    private static @NotNull List<Integer> places(@NotNull Database database) throws SQLException {
        return database.read(connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT pos FROM " + database.sql().tables().event()
                            + " ORDER BY id")) {
                List<Integer> found = new ArrayList<>();
                while (rows.next()) {
                    found.add(BlockPositions.x(rows.getLong(1)));
                }
                return found;
            }
        });
    }

    private static @NotNull List<Path> spoolFiles() throws IOException {
        return TestPlugins.bean(EventSpool.class).files();
    }

    private static long events(@NotNull Database database) throws SQLException {
        return database.transaction(connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet count = statement.executeQuery("SELECT count(*) FROM "
                            + database.sql().tables().event())) {
                count.next();
                return count.getLong(1);
            }
        });
    }

    /** How often the error files name a problem. */
    private long reported(@NotNull String problem) {
        try (Stream<Path> files = Files.walk(plugin.getDataPath().resolve("errors"))) {
            long found = 0;
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                found += Files.readString(file).lines().filter(line -> line.contains(problem)).count();
            }
            return found;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Asks until everything is stored: a request that meets the end of a failed attempt gets that one's answer. */
    private static void awaitSaved(@NotNull EventWriter writer) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        SaveResult result = save(writer);
        while (!(result instanceof SaveResult.Saved) && System.nanoTime() < deadline) {
            result = save(writer);
        }
        assertInstanceOf(SaveResult.Saved.class, result);
        assertTrue(writer.stats().failure().isEmpty(), writer.stats().toString());
    }

    /** Waits until the writer goes on without the answer to a statement. */
    private static void awaitUnanswered(@NotNull EventWriter writer) {
        await(() -> writer.stats().failure().filter(failure -> failure.reason().equals("the database does not answer"))
                .isPresent());
    }

    /** Asks until the answer is that the database refuses what is written. */
    private static void awaitRefused(@NotNull EventWriter writer, @NotNull String why) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        String reason;
        do {
            reason = assertInstanceOf(SaveResult.Unsaved.class, save(writer)).reason();
        } while (!reason.contains(why) && System.nanoTime() < deadline);
        assertTrue(reason.contains(why), reason);
    }

    private static @NotNull RefusedWrites refusedHeartbeats(@NotNull Database database) {
        try {
            return RefusedWrites.ofHeartbeats(database);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static @NotNull SaveResult save(@NotNull EventWriter writer) throws Exception {
        return writer.save().get(20, TimeUnit.SECONDS);
    }

    private static void assertUnsaved(int waiting, @NotNull SaveResult result) {
        SaveResult.Unsaved unsaved = assertInstanceOf(SaveResult.Unsaved.class, result);
        assertEquals(waiting, unsaved.waiting());
        assertTrue(unsaved.reason().contains(RefusedWrites.REASON), unsaved.reason());
    }

    /** Settings of their own: small batches and a second to shut down in. */
    private static @NotNull HawkeyeConfigProvider smallBatches() throws IOException {
        return settings("writer:\n  batch-size: 500\n  shutdown-timeout-seconds: 1\n");
    }

    private static @NotNull HawkeyeConfigProvider settings(@NotNull String yaml) throws IOException {
        return settings(MockBukkit.createMockPlugin("Settings"), yaml);
    }

    private static @NotNull HawkeyeConfigProvider settings(@NotNull JavaPlugin other, @NotNull String yaml)
            throws IOException {
        Files.createDirectories(other.getDataPath());
        Files.writeString(other.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE), yaml);
        HawkeyeConfigProvider config = new HawkeyeConfigProvider(other, name -> Optional.empty());
        config.load();
        return config;
    }

    /** Adds a computation of so many steps to every stored event. */
    private static void slowInserts(@NotNull StorageState.Ready ready, int steps) throws SQLException {
        slowInserts(ready, steps, "");
    }

    /** Adds it to those a {@code WHEN} clause names. */
    private static void slowInserts(@NotNull StorageState.Ready ready, int steps, @NotNull String when)
            throws SQLException {
        Database database = ready.home().database();
        execute(database, "CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON " + database.sql().tables().event()
                + " " + when + " BEGIN SELECT count(*) FROM (WITH RECURSIVE slow(x) AS (SELECT 1 UNION ALL"
                + " SELECT x + 1 FROM slow"
                + " WHERE x < " + steps + ") SELECT x FROM slow); END");
    }

    private static void await(@NotNull BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        // Asked once a round: the writer's counters change while an event moves on, so a second look may differ.
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline);
            Thread.onSpinWait();
        }
    }

    private @NotNull EventWriter writer(@NotNull EventQueue queue, @NotNull StorageManager storage,
            @NotNull HawkeyeConfigProvider config) {
        return new EventWriter(queue, storage, TestPlugins.bean(EventStore.class),
                new SpoolBacklog(TestPlugins.bean(EventSpool.class)), new EventClock(clock), config);
    }

    /** Enables a writer and returns its thread. */
    private static @NotNull Thread started(@NotNull EventWriter writer) {
        Set<Thread> before = threads("Hawkeye-Writer");
        writer.onEnable();
        Set<Thread> after = threads("Hawkeye-Writer");
        after.removeAll(before);
        assertEquals(1, after.size(), "one new writer thread: " + after);
        return after.iterator().next();
    }

    /** Whether the plugin's writer waits for its next round or attempt. */
    private static boolean sleeps() {
        return threads("Hawkeye-Writer").stream().flatMap(thread -> Arrays.stream(thread.getStackTrace()))
                .anyMatch(frame -> frame.getClassName().equals(EventQueue.class.getName())
                        && frame.getMethodName().equals("pause"));
    }

    private static @NotNull Set<Thread> threads(@NotNull String name) {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith(name)).collect(Collectors.toSet());
    }

    /** The CPU time a thread uses while the caller sleeps. */
    private static long cpuMillis(@NotNull Thread thread, long sleepMillis) throws InterruptedException {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long start = threads.getThreadCpuTime(thread.threadId());
        Thread.sleep(sleepMillis);
        return TimeUnit.NANOSECONDS.toMillis(threads.getThreadCpuTime(thread.threadId()) - start);
    }

    private static void fillABatch(@NotNull EventQueue queue, @NotNull HawkeyeConfigProvider config) {
        int batch = config.get().writer().batchSize();
        for (int i = 0; i < batch; i++) {
            queue.offer(placed(i));
        }
    }

    private static @NotNull PendingEvent placed(int x) {
        return placed(x, TestPlugins.bean(EventClock.class));
    }

    private static @NotNull PendingEvent placed(int x, @NotNull EventClock clock) {
        return new PendingEvent(clock.next(), "world", BlockPositions.pack(x, 64, 0),
                Actors.NATURE, Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, null);
    }

    private static void execute(@NotNull Database database, @NotNull String statementSql) throws SQLException {
        database.transaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(statementSql);
            }
            return null;
        });
    }
}
