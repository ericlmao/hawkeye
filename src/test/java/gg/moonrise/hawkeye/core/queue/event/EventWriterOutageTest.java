package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.spool.EventSpool;
import gg.moonrise.hawkeye.core.queue.spool.SpoolReplay;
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
import java.nio.file.attribute.PosixFilePermission;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * The writer while the database cannot take events: it must sleep, not spin on a queue holding a full batch
 * it cannot drain (it did, at one core, and retried a failing batch without any back-off).
 */
public class EventWriterOutageTest {

    private static final String TRIGGER = "writer_outage_fail";

    private TestHawkeyePlugin plugin;

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        plugin = TestPlugins.load();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aWriterWaitingForTheDatabaseSleepsWithAFullBatchQueuedAndStillAnswersFlushes() throws Exception {
        TestPlugins.awaitStorage();
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        // Never enabled, so never ready: a database that is still connecting.
        StorageManager connecting = new StorageManager(plugin, config, TestPlugins.bean(DatabaseFactory.class),
                TestPlugins.bean(DictionaryRepository.class), TestPlugins.bean(ActorRepository.class),
                TestPlugins.bean(ServerRepository.class), TestPlugins.bean(HawkeyeExecutors.class),
                TestPlugins.bean(Clock.class));
        EventQueue queue = new EventQueue(config);
        EventWriter writer = writer(queue, connecting, config);
        Thread thread = started(writer);
        try {
            fillABatch(queue, config);
            long cpu = cpuMillis(thread, 1_000);
            assertTrue(cpu < 200, "the writer used " + cpu + " ms of CPU in 1 s waiting for the database");

            long start = System.nanoTime();
            writer.flush().get(5, TimeUnit.SECONDS);
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue(waited < 2_000, "a flush waited " + waited + " ms for a writer with nothing it can write");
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
        assertTrue(stats.spooled() > 0, stats.toString());
        assertEquals(events, stats.written() + stats.spooled(), "none is lost: " + stats);

        // The next start is stopped as well, while it writes that spool.
        EventWriter next = new EventWriter(new EventQueue(config), TestPlugins.bean(StorageManager.class),
                TestPlugins.bean(EventStore.class), TestPlugins.bean(EventSpool.class), new SpoolReplay(
                TestPlugins.bean(EventSpool.class)), TestPlugins.bean(EventClock.class), config);
        next.onEnable();
        await(() -> next.stats().batches() > 0);
        long start = System.nanoTime();
        next.onDisable();
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertTrue(waited < 5_000 && next.stats().written() < stats.spooled(),
                "it went on for " + waited + " ms after the stop: " + next.stats());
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

        // Nothing to store, so only a write of its own shows it, and it stays shown while nobody asks. Each outage is
        // reported anew, although no event was stored in between.
        for (int outage = 1; outage <= 2; outage++) {
            try (RefusedWrites refused = RefusedWrites.ofHeartbeats(database)) {
                assertUnsaved(0, save(writer));
                long failures = writer.stats().failures();
                await(() -> writer.stats().failures() > failures);
                assertEquals(Optional.of(true), writer.stats().failure().map(failure ->
                        failure.reason().contains(RefusedWrites.REASON)), writer.stats().toString());
            }
            await(() -> writer.stats().failure().isEmpty());
            int reports = outage;
            await(() -> reported("The database takes no writes (attempt 1): ") == reports);
        }
    }

    @Test
    public void aLockedDatabaseShowsInTheStatusLongBeforeItsWriteFails() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        TestPlugins.flush();
        EventWriter writer = TestPlugins.bean(EventWriter.class);
        StatusService status = TestPlugins.bean(StatusService.class);
        CompletableFuture<SaveResult> waiting;
        try (Connection other = DriverManager.getConnection("jdbc:sqlite:" + plugin.getDataPath().resolve(
                "hawkeye.db")); Statement statement = other.createStatement()) {
            statement.execute("BEGIN IMMEDIATE");
            // The database refuses a write only after a busy timeout of 15 seconds.
            StatusService.Status shown = status.full().get(10, TimeUnit.SECONDS).status();
            assertTrue(shown.counters().failure().isPresent(), shown.toString());
            waiting = writer.save();
            // MySQL and MariaDB may give no answer for hours; a rollback is refused before that.
            writer.tune(500, 0);
            SaveResult.Unsaved unanswered = assertInstanceOf(SaveResult.Unsaved.class, save(writer));
            assertEquals("the database does not answer", unanswered.reason());
            statement.execute("ROLLBACK");
        }
        assertInstanceOf(SaveResult.Saved.class, waiting.get(20, TimeUnit.SECONDS));
        assertTrue(status.full().get(10, TimeUnit.SECONDS).status().counters().failure().isEmpty());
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
            Path closed = wholeFolder ? file.getParent() : file;
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(closed);
            EventWriter writer = new EventWriter(queue,
                    TestPlugins.bean(StorageManager.class), TestPlugins.bean(EventStore.class), spool,
                    new SpoolReplay(spool), TestPlugins.bean(EventClock.class),
                    TestPlugins.bean(HawkeyeConfigProvider.class));
            writer.tune(20_000, 0);
            Files.setPosixFilePermissions(closed, Set.of());
            try {
                assumeFalse(Files.isReadable(closed), "root reads everything");
                writer.onEnable();
                SaveResult.Unsaved unsaved = assertInstanceOf(SaveResult.Unsaved.class, save(writer));
                assertTrue(unsaved.reason().startsWith("the spool cannot be read"), unsaved.reason());
                assertEquals(unsaved.reason(), writer.stats().failure().orElseThrow().reason());
                await(() -> writer.stats().written() == 1);

                // Once it can be read, its events are counted and stored without a restart.
                try (RefusedWrites refused = RefusedWrites.ofEvents(database)) {
                    Files.setPosixFilePermissions(closed, permissions);
                    // The pass that is under way may still have met the closed file.
                    await(() -> writer.stats().unsaved() == 2);
                    awaitRefused(writer);
                }
                awaitSaved(writer);
                assertEquals(rows + 3, events(database), "the new event took the id of a spooled one");
            } finally {
                if (Files.exists(closed)) {
                    Files.setPosixFilePermissions(closed, permissions);
                }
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

    /** Asks until the answer is that of {@link RefusedWrites}. */
    private static void awaitRefused(@NotNull EventWriter writer) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        String reason;
        do {
            reason = assertInstanceOf(SaveResult.Unsaved.class, save(writer)).reason();
        } while (!reason.contains(RefusedWrites.REASON) && System.nanoTime() < deadline);
        assertTrue(reason.contains(RefusedWrites.REASON), reason);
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
        JavaPlugin other = MockBukkit.createMockPlugin("Settings");
        Files.createDirectories(other.getDataPath());
        Files.writeString(other.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE),
                "writer:\n  batch-size: 500\n  shutdown-timeout-seconds: 1\n");
        HawkeyeConfigProvider config = new HawkeyeConfigProvider(other, name -> Optional.empty());
        config.load();
        return config;
    }

    /** Adds a computation of so many steps to every stored event. */
    private static void slowInserts(@NotNull StorageState.Ready ready, int steps) throws SQLException {
        Database database = ready.home().database();
        execute(database, "CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON " + database.sql().tables().event()
                + " BEGIN SELECT count(*) FROM (WITH RECURSIVE slow(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM slow"
                + " WHERE x < " + steps + ") SELECT x FROM slow); END");
    }

    private static void await(@NotNull BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertTrue(condition.getAsBoolean());
    }

    private static @NotNull EventWriter writer(@NotNull EventQueue queue, @NotNull StorageManager storage,
            @NotNull HawkeyeConfigProvider config) {
        return new EventWriter(queue, storage, TestPlugins.bean(EventStore.class), TestPlugins.bean(EventSpool.class),
                TestPlugins.bean(SpoolReplay.class), TestPlugins.bean(EventClock.class), config);
    }

    /** Enables a writer and returns its thread. */
    private static @NotNull Thread started(@NotNull EventWriter writer) {
        Set<Thread> before = writerThreads();
        writer.onEnable();
        Set<Thread> after = writerThreads();
        after.removeAll(before);
        assertEquals(1, after.size(), "one new writer thread: " + after);
        return after.iterator().next();
    }

    private static @NotNull Set<Thread> writerThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith("Hawkeye-Writer")).collect(Collectors.toSet());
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
        return new PendingEvent(TestPlugins.bean(EventClock.class).next(), "world", BlockPositions.pack(x, 64, 0),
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
