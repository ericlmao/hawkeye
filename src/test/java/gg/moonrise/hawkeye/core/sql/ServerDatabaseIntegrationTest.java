package gg.moonrise.hawkeye.core.sql;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.management.ThreadMXBean;
import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.config.file.StorageType;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRange;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepositoryTest;
import gg.moonrise.hawkeye.core.repository.event.ArchiveRows;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.importer.ImportStateRepository;
import gg.moonrise.hawkeye.core.repository.index.PlaceIndexRepository;
import gg.moonrise.hawkeye.core.repository.index.SegmentIndexRepository;
import gg.moonrise.hawkeye.core.repository.network.JobRepository;
import gg.moonrise.hawkeye.core.repository.network.LeaseRepository;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.repository.settings.SettingRepositoryTest;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.archive.PreparedSegment;
import gg.moonrise.hawkeye.core.storage.disk.DiskProbe;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.importer.ImportStore;
import gg.moonrise.hawkeye.core.storage.index.SegmentIndex;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.core.storage.segment.PackedSegment;
import gg.moonrise.hawkeye.core.storage.shard.Dictionaries;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.disk.DiskReading;
import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.importer.CheckpointResult;
import gg.moonrise.hawkeye.entity.importer.ImportState;
import gg.moonrise.hawkeye.entity.importer.SkipReason;
import gg.moonrise.hawkeye.entity.importer.source.SourceCursor;
import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import gg.moonrise.hawkeye.entity.job.JobKind;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.entity.storage.SegmentTotals;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The SQLite storage scenarios against a real MySQL/MariaDB or PostgreSQL server, ending with an import's
 * checkpointed writes ({@code import_state}, {@link ImportStore}). Opt-in: set
 * {@code HAWKEYE_TEST_MYSQL} and/or {@code HAWKEYE_TEST_POSTGRES} to {@code scheme://user:password@host:port/database}
 * (an empty database the user may create tables in). Without them the tests are skipped. Each run uses
 * its own table prefix and drops its tables afterwards.
 */
public class ServerDatabaseIntegrationTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;

    @TempDir
    private Path folder;

    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void storageWorksOnServerEngines(String variable) throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        String prefix = "hk" + Long.toHexString(System.nanoTime()).substring(0, 6) + "_";
        Database database = new DatabaseFactory(name -> Optional.empty()).open("it", settings(URI.create(url), prefix),
                folder);
        try {
            run(database);
        } finally {
            drop(database);
            database.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void aConnectionTheNetworkLostIsGivenUpAndTheNextOneWorks(@NotNull String variable) throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        URI server = URI.create(url);
        try (SilentNetwork network = new SilentNetwork(server);
                Database database = new DatabaseFactory(name -> Optional.empty()).open("it", settings(new URI(
                        server.getScheme(), server.getUserInfo(), "127.0.0.1", network.port(), server.getPath(), null,
                        null), "lost_"), folder)) {
            Database limited = database.answeringWithin(Duration.ofSeconds(1));
            assertEquals(1, one(limited));
            network.silent(true);
            long start = System.nanoTime();
            assertThrows(SQLException.class, () -> limited.transaction(connection -> {
                try (Statement statement = connection.createStatement()) {
                    return statement.execute("SELECT 1");
                }
            }));
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue(waited < 15_000, "gave up after " + waited + " ms");
            network.silent(false);
            assertEquals(1, one(limited));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void aStatementGivenUpInALockDoesNotKeepItsConnectionOnTheServer(@NotNull String variable)
            throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        String table = "locked" + Long.toHexString(System.nanoTime());
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it",
                settings(URI.create(url), "lock_"), folder)) {
            boolean postgres = database.dialect() == Dialect.POSTGRESQL;
            Database limited = database.answeringWithin(Duration.ofSeconds(1));
            run(database, "CREATE TABLE " + table + " (id INT)");
            try {
                database.transaction(connection -> {
                    try (Statement holder = connection.createStatement()) {
                        holder.execute(postgres ? "LOCK TABLE " + table : "LOCK TABLES " + table + " WRITE");
                        assertThrows(SQLException.class,
                                () -> run(limited, "INSERT INTO " + table + " VALUES (1)"));
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                        int waiting = waiting(database, table);
                        while (waiting > 0 && System.nanoTime() < deadline) {
                            Thread.sleep(100);
                            waiting = waiting(database, table);
                        }
                        assertEquals(0, waiting);
                        if (!postgres) {
                            // Outside a transaction too: the writer adds new names to the dictionaries like this.
                            assertThrows(SQLException.class, () -> limited.read(other -> {
                                try (Statement statement = other.createStatement()) {
                                    return statement.execute("INSERT INTO " + table + " VALUES (1)");
                                }
                            }));
                            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                            waiting = waiting(database, table);
                            while (waiting > 0 && System.nanoTime() < deadline) {
                                Thread.sleep(100);
                                waiting = waiting(database, table);
                            }
                            assertEquals(0, waiting, "in auto-commit mode");
                            holder.execute("UNLOCK TABLES");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return null;
                });
            } finally {
                run(database, "DROP TABLE " + table);
            }
        }
    }

    @Test
    public void lockTimeoutsOfALimitedTransactionAreSetBackAndStricterOnesKept() throws Exception {
        String url = System.getenv("HAWKEYE_TEST_MYSQL");
        assumeTrue(url != null && !url.isBlank(), "HAWKEYE_TEST_MYSQL is not set");
        StorageSettings settings = settings(URI.create(url), "limit_");
        // One connection, so each step sees what the one before left in the session.
        Field size = StorageSettings.class.getDeclaredField("poolSize");
        size.setAccessible(true);
        size.setInt(settings, 1);
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it", settings, folder)) {
            Database limited = database.answeringWithin(Duration.ofSeconds(8));
            execute(database, "SET SESSION lock_wait_timeout = 100, SESSION innodb_lock_wait_timeout = 50");
            long connection = database.read(ServerDatabaseIntegrationTest::session).getFirst();
            assertEquals(List.of(connection, 6L, 6L), limited.transaction(ServerDatabaseIntegrationTest::session));
            assertEquals(List.of(connection, 100L, 50L), database.read(ServerDatabaseIntegrationTest::session),
                    "the next user of the connection");
            assertEquals(List.of(connection, 6L, 6L), limited.read(work -> {
                assertTrue(work.getAutoCommit());
                return session(work);
            }));
            assertEquals(List.of(connection, 100L, 50L), database.read(ServerDatabaseIntegrationTest::session),
                    "after work in auto-commit mode");
            assertThrows(SQLException.class, () -> limited.transaction(work -> {
                throw new SQLException("failed work");
            }));
            assertEquals(List.of(connection, 100L, 50L), database.read(ServerDatabaseIntegrationTest::session),
                    "after a failure");

            execute(database, "SET SESSION lock_wait_timeout = 2");
            assertEquals(List.of(connection, 2L, 6L), limited.transaction(ServerDatabaseIntegrationTest::session),
                    "a stricter timeout stays");
            assertEquals(List.of(connection, 2L, 50L), database.read(ServerDatabaseIntegrationTest::session));

            // Setting them back fails: the work stands, and nobody gets the session with the lowered timeouts.
            assertEquals("done", limited.transaction(work -> {
                try (Statement statement = work.createStatement()) {
                    statement.execute("SET @hawkeye_metadata = 'lost'");
                }
                return "done";
            }));
            assertNotEquals(connection, database.read(ServerDatabaseIntegrationTest::session).getFirst());
        }
    }

    private static void execute(@NotNull Database database, @NotNull String statementSql) throws SQLException {
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                return statement.execute(statementSql);
            }
        });
    }

    /** The connection's id on the server and its timeouts for metadata and row locks. */
    private static @NotNull List<Long> session(@NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(
                "SELECT CONNECTION_ID(), @@SESSION.lock_wait_timeout, @@SESSION.innodb_lock_wait_timeout")) {
            rows.next();
            return List.of(rows.getLong(1), rows.getLong(2), rows.getLong(3));
        }
    }

    /**
     * The drivers of server engines hold the whole result of a statement in memory, so an archiving pass must not ask
     * for the payloads it has no room for.
     */
    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void anArchivingPassReceivesNoMoreThanItsBudgetAndReturnsTheOldestRows(@NotNull String variable)
            throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        String prefix = "read" + Long.toHexString(System.nanoTime()) + "_";
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it",
                settings(URI.create(url), prefix), folder)) {
            try {
                migrate(database);
                EventRepository repository = new EventRepository();
                // More small rows than the first page holds, then 16 MiB of payloads.
                int small = 1_500;
                int medium = 1_400;
                int large = 64;
                int payload = 256 * 1024;
                List<EventRow> rows = new ArrayList<>();
                for (int i = 1; i <= small + large; i++) {
                    byte[] data = i <= small ? i % 3 == 0 ? new byte[] {1, 2} : null : new byte[payload];
                    if (i == medium) {
                        data = new byte[2_000];
                        Arrays.fill(data, (byte) 3);
                    }
                    if (i > small) {
                        Arrays.fill(data, (byte) i);
                    }
                    rows.add(new EventRow(i * 10L, 1, i, 1, 1, 1, 0, 0, i % 2, data));
                }
                for (int from = 0; from < rows.size(); from += from < small ? small : 8) {
                    List<EventRow> batch = rows.subList(from, Math.min(rows.size(), from + (from < small ? small : 8)));
                    database.transaction(connection -> repository.insert(connection, database.sql(), batch));
                }
                long smallBytes = small / 3 * 2L + 2_000;

                // Exactly four large payloads fit.
                long before = allocated();
                ArchiveRows four = oldest(database, repository, 0, 10_000, smallBytes + 4L * payload);
                long received = allocated() - before;
                assertRows(rows.subList(0, small + 4), four);
                assertTrue(four.capped());
                assertTrue(received < 8L * 1024 * 1024, "16 MiB wait, 1 MiB fits, allocated " + received);

                ArchiveRows three = oldest(database, repository, 0, 10_000, smallBytes + 4L * payload - 1);
                assertRows(rows.subList(0, small + 3), three);
                assertTrue(three.capped());
                ArchiveRows oversized = oldest(database, repository, small * 10L, 10_000, 10);
                assertRows(rows.subList(small, small + 1), oversized);
                assertTrue(oversized.capped(), "a row above the budget is a pass of its own");
                ArchiveRows limited = oldest(database, repository, 10, 1_200, Long.MAX_VALUE / 2);
                assertRows(rows.subList(1, 1_201), limited);
                assertFalse(limited.capped());

                // Among as many rows as the second page asks for, the one of 2,000 bytes is above its share of 4 MiB.
                ArchiveRows small4 = database.read(connection -> repository.oldestForArchive(connection,
                        database.sql(), 0, small * 10L + 1, 10_000, 4L * 1024 * 1024));
                assertRows(rows.subList(0, small), small4);
                assertFalse(small4.capped());

                // 8 MiB commit among the rows of a page after it was measured, before it is read.
                byte[] late = new byte[8 * 1024 * 1024];
                Arrays.fill(late, (byte) 'a');
                EventRow large8 = new EventRow(small * 10L + 5, 1, 1, 1, 1, 1, 0, 0, 0, late);
                before = allocated();
                ArchiveRows raced = racing(database, repository, (small - 100) * 10L, 5L * payload, attempt -> {
                    if (attempt == 1) {
                        store(database, repository, large8);
                    }
                });
                received = allocated() - before;
                assertTrue(received < 8L * 1024 * 1024, "the late row was received: allocated " + received);
                assertRows(rows.subList(small - 100, small), raced);
                assertTrue(raced.capped());
                database.read(connection -> repository.deleteIds(connection, database.sql(), List.of(large8.id())));

                // A late row without a payload takes a place among the measured ones, not their room.
                EventRow empty = new EventRow(small * 10L + 5, 1, 1, 1, 1, 1, 0, 0, 0, null);
                ArchiveRows full = racing(database, repository, small * 10L, 4L * payload, attempt -> {
                    if (attempt == 1) {
                        store(database, repository, empty);
                    }
                });
                List<EventRow> withEmpty = new ArrayList<>(List.of(empty));
                withEmpty.addAll(rows.subList(small, small + 4));
                assertRows(withEmpty, full);
                assertTrue(full.capped());
                database.read(connection -> repository.deleteIds(connection, database.sql(), List.of(empty.id())));

                // The large rows change before every read: the pass is left to the next one, at once when it is interrupted.
                for (boolean interrupted : new boolean[] {false, true}) {
                    List<Long> added = new ArrayList<>();
                    ArchiveRows changing = racing(database, repository, small * 10L, 5L * payload, attempt -> {
                        if (attempt <= 20) {
                            EventRow next = new EventRow((small + 5 - attempt) * 10L + 5, 1, 1, 1, 1, 1, 0, 0, 0,
                                    new byte[6 * payload]);
                            store(database, repository, next);
                            added.add(next.id());
                        }
                        if (interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    });
                    assertEquals(interrupted, Thread.interrupted());
                    assertRows(List.of(), changing);
                    assertFalse(changing.capped());
                    assertEquals(interrupted ? 1 : 3, added.size(), "reads that were tried");
                    database.read(connection -> repository.deleteIds(connection, database.sql(), added));
                }

                ArchiveRows all = oldest(database, repository, 0, 10_000, Long.MAX_VALUE / 2);
                assertRows(rows, all);
                assertFalse(all.capped());
            } finally {
                drop(database);
            }
        }
    }

    /** What another server does between two statements of an archiving pass. */
    @FunctionalInterface
    private interface Meanwhile {

        void run(int attempt) throws SQLException;
    }

    /** Reads for an archiving pass while something happens each time after rows were measured, before they are read. */
    private static @NotNull ArchiveRows racing(@NotNull Database database, @NotNull EventRepository repository,
            long afterId, long bytes, @NotNull Meanwhile meanwhile) throws SQLException {
        boolean[] measured = new boolean[1];
        int[] attempts = new int[1];
        return database.read(connection -> repository.oldestForArchive((Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("prepareStatement")) {
                        if (measured[0]) {
                            meanwhile.run(++attempts[0]);
                        }
                        measured[0] = arguments[0].toString().startsWith("SELECT LENGTH(data)");
                    }
                    return method.invoke(connection, arguments);
                }), database.sql(), afterId, Long.MAX_VALUE, 10_000, bytes));
    }

    /** Stores a row on a thread of its own, so what that allocates is not counted. */
    private static void store(@NotNull Database database, @NotNull EventRepository repository, @NotNull EventRow row)
            throws SQLException {
        FutureTask<Integer> task = new FutureTask<>(() -> database.transaction(connection -> repository.insert(
                connection, database.sql(), List.of(row))));
        Thread.ofPlatform().start(task);
        finish(task);
    }

    /** The bytes this thread has allocated; fails on a JVM that does not count them. */
    private static long allocated() {
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled());
        return threads.getCurrentThreadAllocatedBytes();
    }

    private static @NotNull ArchiveRows oldest(@NotNull Database database, @NotNull EventRepository repository,
            long afterId, int limit, long bytes) throws SQLException {
        return database.read(connection -> repository.oldestForArchive(connection, database.sql(), afterId,
                Long.MAX_VALUE, limit, bytes));
    }

    private static void assertRows(@NotNull List<EventRow> expected, @NotNull ArchiveRows actual) {
        assertEquals(expected.stream().map(EventRow::id).toList(), actual.rows().stream().map(EventRow::id).toList());
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i).flags(), actual.rows().get(i).flags());
            assertArrayEquals(expected.get(i).data(), actual.rows().get(i).data());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void theDiskIsMeasuredWithTheOperatorsQueryAndOtherwiseOnlyWhenTheServerTellsIt(@NotNull String variable)
            throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        StorageSettings settings = settings(URI.create(url), "disk_");
        Field query = StorageSettings.class.getDeclaredField("diskQuery");
        query.setAccessible(true);
        DiskProbe probe = new DiskProbe(name -> Optional.empty());
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it", settings, folder)) {
            // Which of the two it is depends on the server; an error in the questions asked would be a Failed.
            DiskReading own = probe.read(database, settings, folder);
            assertFalse(own instanceof DiskReading.Failed, own.toString());

            query.set(settings, "SELECT 4000000, 1000000.0");
            assertEquals(new DiskReading.Measured(new DiskSpace("storage.disk-query", 4_000_000, 3_000_000, 1_000_000)),
                    probe.read(database, settings, folder));
            for (String useless : List.of("SELECT 4000000", "SELECT 4000000, NULL", "SELECT 4000000, 5000000",
                    "SELECT 500, 45", "SELECT 1, 0.07", "SELECT 18446744073709551615, 5",
                    "SELECT 4000000, 1000000 WHERE 1 = 0", "SELECT size, free FROM no_such_table")) {
                query.set(settings, useless);
                assertInstanceOf(DiskReading.Unavailable.class, probe.read(database, settings, folder), useless);
            }
        }
    }

    /**
     * An archiving pass deletes the range of the rows it packed. PostgreSQL lets an event into that range after the
     * pass looked, before the rows go and after; MySQL makes it wait. A lock on the last row holds the pass up while it
     * looks, when PostgreSQL has already decided what it sees.
     */
    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void anEventThatArrivesWhileItsRangeIsArchivedIsKept(@NotNull String variable) throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        String prefix = "late" + Long.toHexString(System.nanoTime()) + "_";
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it",
                settings(URI.create(url), prefix), folder);
                ExecutorService writer = Executors.newSingleThreadExecutor();
                ExecutorService archiver = Executors.newSingleThreadExecutor()) {
            try {
                migrate(database);
                ServerRepository servers = new ServerRepository();
                ServerNode node = database.read(connection -> servers.register(connection, database.sql(), "survival",
                        "survival", T0));
                Shard shard = new Shard("it", database, new Dictionaries(new DictionaryRepository(),
                        new ActorRepository(), servers), true);
                List<PendingEvent> events = new ArrayList<>();
                for (int i = 0; i <= 101; i++) {
                    events.add(new PendingEvent(EventIds.stamp(T0 + i * 1000L, 0), "world",
                            BlockPositions.pack(i, 64, 0), Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:stone",
                            "minecraft:air", 0, null));
                }
                PendingEvent later = events.remove(60);
                PendingEvent late = events.remove(50);
                String table = database.sql().tables().event();
                List<Future<?>> arrivals = new ArrayList<>();
                EventStore[] store = new EventStore[1];
                Archive archive = Archives.create(new SegmentRepository() {
                    @Override
                    public long insert(@NotNull Connection connection, @NotNull Sql sql, @NotNull PackedSegment segment)
                            throws SQLException {
                        Future<?> arrival = writer.submit(() -> {
                            store[0].write(shard, node, "survival", List.of(later));
                            return null;
                        });
                        arrivals.add(arrival);
                        if (database.dialect() == Dialect.POSTGRESQL) {
                            finish(arrival);
                        }
                        return super.insert(connection, sql, segment);
                    }
                }, 2);
                store[0] = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                        new ActorRepository()), archive);
                store[0].write(shard, node, "survival", events);

                Future<Integer> pass = database.transaction(connection -> {
                    try (PreparedStatement last = connection.prepareStatement("SELECT id FROM " + table
                            + " WHERE id = ? FOR UPDATE")) {
                        last.setLong(1, EventIds.fromStamp(events.getLast().stamp(), node.node()));
                        assertTrue(last.executeQuery().next());
                    }
                    Future<Integer> started = archiver.submit(() -> archive.compact(shard,
                            new ArchiveSettings().withPacking(100, 60, 1), T0 + 3_600_000));
                    until(() -> blocked(database, "SELECT id, flags FROM " + table) == 1);
                    Future<?> arrival = writer.submit(() -> {
                        store[0].write(shard, node, "survival", List.of(late));
                        return null;
                    });
                    until(() -> arrival.isDone() || blocked(database, "INSERT INTO " + table) == 1);
                    arrivals.add(arrival);
                    return started;
                });
                assertEquals(100, pass.get(30, TimeUnit.SECONDS));
                for (Future<?> arrival : arrivals) {
                    finish(arrival);
                }
                assertEquals(2, arrivals.size(), "the segment is stored once, after the late event was noticed");

                List<Long> stored = ids(store[0].find(shard, LookupQuery.at(new Area.Everywhere()),
                        new ShardScope.All(), 0, 1_000, false));
                assertEquals(102, stored.size(), "every event once");
                assertEquals(EventIds.fromStamp(late.stamp(), node.node()), stored.get(50));
                assertEquals(EventIds.fromStamp(later.stamp(), node.node()), stored.get(60));
                assertEquals(100, archive.totals(shard).events());
            } finally {
                drop(database);
            }
        }
    }

    private static void finish(@NotNull Future<?> task) throws SQLException {
        try {
            task.get(30, TimeUnit.SECONDS);
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            throw new SQLException(e);
        }
    }

    private static void until(@NotNull Callable<Boolean> condition) throws SQLException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        try {
            while (!condition.call()) {
                assertTrue(System.nanoTime() < deadline, "waited too long");
                Thread.sleep(10);
            }
        } catch (SQLException e) {
            throw e;
        } catch (Exception e) {
            throw new SQLException(e);
        }
    }

    /**
     * How many sessions of the server are at a statement that something else holds up. MySQL only tells that they are
     * at it.
     */
    private static int blocked(@NotNull Database database, @NotNull String statement) throws SQLException {
        String sessions = database.dialect() == Dialect.POSTGRESQL
                ? "SELECT COUNT(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?"
                : "SELECT COUNT(*) FROM information_schema.processlist WHERE info LIKE ?";
        return database.read(connection -> {
            try (PreparedStatement asked = connection.prepareStatement(sessions)) {
                asked.setString(1, statement + "%");
                try (ResultSet rows = asked.executeQuery()) {
                    rows.next();
                    return rows.getInt(1);
                }
            }
        });
    }

    /** How many sessions of the server still run the insert into a table. */
    private static int waiting(@NotNull Database database, @NotNull String table) throws SQLException {
        boolean postgres = database.dialect() == Dialect.POSTGRESQL;
        return database.read(connection -> {
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(postgres
                    ? "SELECT COUNT(*) FROM pg_stat_activity WHERE state = 'active' AND query LIKE 'INSERT INTO "
                            + table + "%'"
                    : "SELECT COUNT(*) FROM information_schema.processlist WHERE info LIKE 'INSERT INTO " + table
                            + "%'")) {
                rows.next();
                return rows.getInt(1);
            }
        });
    }

    private static void run(@NotNull Database database, @NotNull String statementSql) throws SQLException {
        database.transaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                return statement.execute(statementSql);
            }
        });
    }

    private static int one(@NotNull Database database) throws SQLException {
        return database.read(connection -> {
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(
                    "SELECT 1")) {
                rows.next();
                return rows.getInt(1);
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void fifteenInstancesStartingTogetherMigrateOnceAndShareOnlyTheirOwnWorlds(@NotNull String variable)
            throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        String prefix = "zones" + Long.toHexString(System.nanoTime()) + "_";
        StorageSettings settings = settings(URI.create(url), prefix);
        DatabaseFactory factory = new DatabaseFactory(name -> Optional.empty());
        ServerRepository servers = new ServerRepository();
        EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create());
        List<Database> pools = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<MigrationResult>> starts = new ArrayList<>();
            for (int i = 1; i <= 15; i++) {
                String server = "zone" + i;
                String scope = i <= 9 ? "survival" : server;
                Database pool = factory.open(server, settings, folder);
                pools.add(pool);
                starts.add(tasks.submit(() -> {
                    start.await(20, TimeUnit.SECONDS);
                    MigrationResult result = migrate(pool);
                    ServerNode node = pool.read(c -> servers.register(c, pool.sql(), server, scope, 1));
                    Shard shard = new Shard(server, pool, new Dictionaries(new DictionaryRepository(),
                            new ActorRepository(), servers), true);
                    store.write(shard, node, scope, List.of(new PendingEvent(EventIds.stamp(T0, 0), "world",
                            BlockPositions.pack(1, 64, 1), Actor.source("tnt"), Action.BLOCK_BREAK,
                            "minecraft:stone", "minecraft:air", 0, null)));
                    return result;
                }));
            }
            start.countDown();
            int migrations = 0;
            for (Future<MigrationResult> task : starts) {
                if (task.get(60, TimeUnit.SECONDS) instanceof MigrationResult.Migrated) {
                    migrations++;
                }
            }
            assertEquals(1, migrations);
            Shard reader = new Shard("home", pools.getFirst(), new Dictionaries(new DictionaryRepository(),
                    new ActorRepository(), servers), true);
            LookupQuery query = LookupQuery.at(new Area.Block("world", 1, 64, 1));
            assertEquals(15, store.count(reader, query, new ShardScope.All()));
            assertEquals(9, store.findAll(reader, query, new ShardScope.Scopes(Set.of("survival")), id -> true).stream()
                    .map(StoredEvent::server).distinct().count());
        } finally {
            try {
                if (!pools.isEmpty()) {
                    drop(pools.getFirst());
                }
            } finally {
                pools.forEach(Database::close);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void aRefusedLoginShowsNoCredential(String variable) throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        URI uri = URI.create(url);
        String user = "hk_nobody_" + Long.toHexString(System.nanoTime());
        String password = "hk-wrong-password-4711";
        StorageSettings base = settings(uri, "hk_");
        StorageSettings settings = StorageSettings.server(base.type(), uri.getHost(), uri.getPort(),
                uri.getPath().substring(1), "${HK_TEST_USER}", "${HK_TEST_PASSWORD}", "hk_");
        Map<String, String> environment = Map.of("HK_TEST_USER", user, "HK_TEST_PASSWORD", password);
        // A short pool timeout: the login is refused at once, the pool then gives up after a second.
        Field timeout = StorageSettings.class.getDeclaredField("connectionTimeoutMillis");
        timeout.setAccessible(true);
        timeout.setLong(settings, 1_000);
        Database database = new DatabaseFactory(name -> Optional.ofNullable(environment.get(name)))
                .open("it", settings, folder);
        try {
            SQLException failure = assertThrows(SQLException.class,
                    () -> database.read(connection -> connection.isValid(1)));
            StringWriter printed = new StringWriter();
            failure.printStackTrace(new PrintWriter(printed));
            StringBuilder text = new StringBuilder(printed.toString());
            for (Throwable next : failure) {
                text.append('\n').append(next);
            }
            String all = text.toString();
            // The server did answer: MariaDB "Access denied for user", PostgreSQL "authentication failed" or
            // "role ... does not exist" (trust authentication refuses an unknown role). MySQL 8 answers an
            // unknown user as a decoy account whose plugin it picks at random; when that is sha256_password,
            // which Connector/J does not implement, the driver stops at "Client does not support
            // authentication protocol requested by server" before any "Access denied".
            assertTrue(all.contains("Access denied") || all.contains("authentication failed")
                    || all.contains("does not exist") || all.contains("does not support authentication protocol"),
                    all);
            assertFalse(all.contains(user), all);
            assertFalse(all.contains(password), all);
        } finally {
            database.close();
        }
    }

    private static void run(Database database) throws SQLException {
        assertInstanceOf(MigrationResult.Migrated.class, migrate(database));
        assertInstanceOf(MigrationResult.UpToDate.class, migrate(database));

        ServerRepository servers = new ServerRepository();
        ServerNode survival = null;
        for (int i = 0; i < 5; i++) {
            survival = database.read(connection -> servers.register(connection, database.sql(), "survival",
                    "survival", System.currentTimeMillis()));
        }
        ServerNode creative = database.read(connection -> servers.register(connection, database.sql(), "creative",
                "creative", System.currentTimeMillis()));
        assertEquals(survival.node() + 1, creative.node(), "re-registering must not consume node ids");

        Shard shard = new Shard("it", database, new Dictionaries(new DictionaryRepository(), new ActorRepository(),
                servers), true);
        // Busy after two segments, so the four segments below give chunks of both kinds.
        Archive archive = Archives.create(new SegmentRepository(), 2);
        EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), archive);
        List<PendingEvent> events = new ArrayList<>();
        Actor alex = Actor.player(new UUID(0, 1), "Alex");
        for (int i = 0; i < 2_000; i++) {
            events.add(new PendingEvent(EventIds.stamp(T0 + i * 1000L, 0), "world",
                    BlockPositions.pack(i % 100 - 50, 64 + i % 7, i / 100 - 10), i % 3 == 0 ? Actor.source("tnt") : alex,
                    i % 2 == 0 ? Action.BLOCK_BREAK : Action.BLOCK_PLACE,
                    i % 5 == 0 ? "minecraft:oak_log[axis=y]" : "minecraft:stone", "minecraft:air", 0,
                    i % 50 == 0 ? new byte[] {1, 'h', 'i'} : null));
        }
        store.write(shard, survival, "survival", events);
        // A retried batch must not duplicate rows. (MySQL drivers report matched rather than inserted rows
        // for ON DUPLICATE KEY UPDATE, so the row count is checked, not the insert's update count.)
        store.write(shard, survival, "survival", events);

        ShardScope scope = new ShardScope.Scopes(Set.of("survival"));
        assertEquals(2_000, store.count(shard, LookupQuery.at(new Area.Everywhere()), scope));
        LookupQuery box = LookupQuery.at(new Area.Box("world", -20, 60, -5, 20, 70, 5));
        long inBox = events.stream().filter(event -> ((Area.Box) box.area()).contains(
                BlockPositions.x(event.position()), BlockPositions.y(event.position()),
                BlockPositions.z(event.position()))).count();
        assertEquals(inBox, store.count(shard, box, scope));
        LookupQuery logs = new LookupQuery(box.servers(), new Area.Everywhere(), box.time(), Set.of("alex"),
                Set.of(), Set.of(), Set.of("minecraft:oak_log"), Set.of(),
                RollbackState.ANY);
        long expectedLogs = events.stream().filter(event -> event.actor().equals(alex)
                && event.subject().startsWith("minecraft:oak_log")).count();
        assertEquals(expectedLogs, store.count(shard, logs, scope));

        List<Long> before = ids(store.find(shard, box, scope, 0, 10_000, true));
        List<Long> oldestFirst = ids(store.find(shard, box, scope, 0, 10_000, false));
        // Segments of 400 events; the newest 400 have not settled yet.
        ArchiveSettings packing = new ArchiveSettings().withPacking(400, 60, 1);
        long now = T0 + 1_600_000 + 60_000;
        // A pass whose rows changed after it read them stores nothing (the locking read of the check).
        PreparedSegment stale = archive.prepareCompaction(shard, packing, now).orElseThrow();
        List<Long> changed = List.of(stale.rows().get(7).id());
        store.setRolledBack(shard, changed, true);
        assertFalse(archive.commitCompaction(shard, stale), "a changed flag makes the pass stale");
        assertEquals(0, archive.totals(shard).segments());
        store.setRolledBack(shard, changed, false);
        int packed = 0;
        int pass;
        while ((pass = archive.compact(shard, packing, now)) > 0) {
            packed += pass;
        }
        assertEquals(1_600, packed, "four segments of 400 settled events");
        SegmentTotals totals = archive.totals(shard);
        assertEquals(new SegmentTotals(1_600, 4, totals.bytes()), totals);
        assertTrue(totals.bytes() > 0 && totals.bytes() < 1_600 * 8, "bytes " + totals.bytes());
        assertEquals(before, ids(store.find(shard, box, scope, 0, 10_000, true)));
        assertEquals(oldestFirst, ids(store.find(shard, box, scope, 0, 10_000, false)));
        assertEquals(before, pages(store, shard, box, scope));
        assertEquals(expectedLogs, store.count(shard, logs, scope));
        assertPlaceIndex(database, shard, store, archive, scope, events);
        assertRangeWalk(database);

        // One zone has already read candidates when another commits its flags for the same segment.
        List<Long> pair = ids(store.find(shard, LookupQuery.at(new Area.Everywhere()), scope, 0, 2, false));
        database.transaction(connection -> {
            new SegmentRepository().candidates(connection, database.sql(), EventFilter.everything(0, Long.MAX_VALUE),
                    0, null, 1, false);
            assertEquals(1, store.setRolledBack(shard, List.of(pair.getFirst()), true));
            assertEquals(1, archive.setRolledBack(connection, shard, List.of(pair.getLast()), true));
            return null;
        });
        assertEquals(2, store.setRolledBack(shard, pair, false), "neither rollback may overwrite the other");

        // The archiver replaces a segment another server has just listed: its flags go to the new one, or the
        // transaction has to run again, but they are never dropped.
        database.transaction(connection -> {
            SegmentRow listed = new SegmentRepository().candidates(connection, database.sql(),
                    EventFilter.everything(0, Long.MAX_VALUE), 0, null, 1, false).getFirst();
            assertTrue(archive.replace(shard, listed, archive.rows(shard, listed,
                    EventFilter.everything(0, Long.MAX_VALUE)).orElseThrow()));
            try {
                assertEquals(1, archive.setRolledBack(connection, shard, List.of(pair.getFirst()), true));
            } catch (SQLException e) {
                assertEquals("40001", e.getSQLState());
            }
            return null;
        });
        store.setRolledBack(shard, List.of(pair.getFirst()), false);

        assertEquals(before.size(), store.setRolledBack(shard, before, true));
        assertEquals(before.size(), store.count(shard, box.withRollbackState(RollbackState.ROLLED_BACK), scope));

        // A byte range of a body, read with substr on the server's blob type.
        long segment = database.read(connection -> new SegmentRepository().candidates(connection,
                database.sql(), EventFilter.everything(0, Long.MAX_VALUE), 0, null, 1, false).getFirst().id());
        byte[] body = database.read(connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT body FROM " + database.tables().segment()
                            + " WHERE id = " + segment)) {
                rows.next();
                return rows.getBytes(1);
            }
        });
        List<byte[]> ranges = database.read(connection -> new SegmentRepository().readRanges(connection,
                database.sql(), segment, List.of(new ByteRange(3, 10), new ByteRange(0, 3), new ByteRange(40, 5))));
        assertArrayEquals(Arrays.copyOfRange(body, 3, 13), ranges.get(0));
        assertArrayEquals(Arrays.copyOfRange(body, 0, 3), ranges.get(1));
        assertArrayEquals(Arrays.copyOfRange(body, 40, 45), ranges.get(2));

        while (store.purgeBatch(shard, T0 + 1_000_000, List.of(), 300) > 0) {
            // Purge the oldest half: two whole segments, one straddling the bound.
        }
        assertEquals(1_000, store.count(shard, LookupQuery.at(new Area.Everywhere()), scope));
        assertEquals(before.stream().filter(id -> id >= EventIds.floor(T0 + 1_000_000)).count(),
                store.count(shard, box.withRollbackState(RollbackState.ROLLED_BACK), scope),
                "flags survive the rewrite of the straddling segment");

        JobRepository jobs = new JobRepository();
        long job = database.read(connection -> jobs.insert(connection, database.sql(), "creative", JobKind.ROLLBACK,
                "survival", "Alex", "v=1", 1));
        boolean claimed = database.read(connection -> jobs.claim(connection, database.sql(), job, 2));
        assertTrue(claimed);

        LeaseRepository leases = new LeaseRepository();
        assertTrue(leases.tryAcquire(database, "archive", "survival", 1_000, 10_000));
        assertTrue(leases.tryAcquire(database, "archive", "survival", 2_000, 10_000), "the holder renews");
        assertFalse(leases.tryAcquire(database, "archive", "creative", 3_000, 10_000), "another server waits");
        assertTrue(leases.tryAcquire(database, "archive", "creative", 13_000, 10_000), "an expired lease moves");
        assertTrue(leases.release(database, "archive", "creative"));

        SettingRepositoryTest.assertFirstWriterKeepsAndSaveReplaces(database);
        DictionaryRepositoryTest.assertTypesMatchTheirStatesOnly(database);

        assertImport(database, shard, store, creative);
    }

    /**
     * An import's checkpoint on a server engine: the import node is a plain insert that a taken name
     * rejects without consuming a node id, a segment and its compare-and-set checkpoint commit together,
     * and a stale revision rolls the segment back.
     */
    private static void assertImport(Database database, Shard shard, EventStore store, ServerNode creative)
            throws SQLException {
        ImportStore imports = new ImportStore(new ImportStateRepository(), new ServerRepository(), store);
        String source = "coreprotect:survival:1735689600:25.0";
        ImportState state = imports.begin(shard, source, "survival", "survival", "rowid", 1_000);
        assertEquals(ImportState.fresh("survival-coreprotect", "rowid", 1_000), state);
        ServerNode node = imports.node(shard, state);
        assertTrue(node.imported());
        assertEquals(creative.node() + 1, node.node());
        assertEquals(state, imports.begin(shard, source, "survival", "survival", "rowid", 2_000));
        assertEquals(Optional.empty(), database.read(connection -> new ServerRepository().registerImport(connection,
                database.sql(), "survival-coreprotect", "survival")), "the name is taken");
        assertEquals("survival-coreprotect-2", imports.begin(shard, source + "b", "survival", "survival", "rowid",
                3_000).node());
        assertEquals(creative.node() + 2, imports.node(shard, imports.load(shard, source + "b").orElseThrow()).node(),
                "a taken name consumed no node id");

        ShardScope scope = new ShardScope.Scopes(Set.of("survival"));
        LookupQuery everything = LookupQuery.at(new Area.Everywhere());
        long before = store.count(shard, everything, scope);
        LookupQuery rolledBack = everything.withRollbackState(RollbackState.ROLLED_BACK);
        long rolledBackBefore = store.count(shard, rolledBack, scope);
        long slot = EventIds.slot(EventIds.floor(T0 + 5_000_000));
        Actor steve = Actor.player(new UUID(0, 2), "Steve");
        List<PendingEvent> batch = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            batch.add(new PendingEvent(EventIds.slotStamp(slot, i), "world", BlockPositions.pack(i, 64, 0), steve,
                    Action.BLOCK_BREAK, "minecraft:stone", "minecraft:air", 0, null, i == 0));
        }
        ImportState next = new ImportState(state.revision(), state.node(), state.order(), Map.of(SourceTable.BLOCK,
                new SourceCursor(1_767_225_600, 3)), slot, 3, 0, Map.of(SkipReason.NO_EQUIVALENT, 1L), false,
                state.startedMillis(), 4_000);
        CheckpointResult saved = imports.write(shard, node, "survival", batch, Runnable::run, source, next);
        assertEquals(new CheckpointResult.Saved(next.withRevision(2, 4_000)), saved);
        assertEquals(next.withRevision(2, 4_000), imports.load(shard, source).orElseThrow());
        assertEquals(before + 3, store.count(shard, everything, scope));
        assertEquals(rolledBackBefore + 1, store.count(shard, rolledBack, scope), "imported as rolled back");
        List<StoredEvent> imported = store.find(shard, new LookupQuery(new ServerScope.Local(), new Area.Everywhere(),
                TimeWindow.ALL, Set.of("steve"), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY), scope, 0,
                10, false);
        assertEquals(List.of("survival-coreprotect", "survival-coreprotect", "survival-coreprotect"),
                imported.stream().map(StoredEvent::server).toList());
        assertEquals(List.of(true, false, false), imported.stream().map(StoredEvent::rolledBack).toList());

        List<PendingEvent> again = batch.stream().map(event -> event.withStamp(EventIds.slotStamp(slot + 1,
                EventIds.rank(EventIds.fromStamp(event.stamp(), 0))))).toList();
        assertEquals(new CheckpointResult.Superseded(), imports.write(shard, node, "survival", again, Runnable::run,
                source, next), "revision 1 is stale");
        assertEquals(before + 3, store.count(shard, everything, scope), "the stale segment rolled back");
        assertEquals(3, assertInstanceOf(CheckpointResult.Saved.class, imports.save(shard, source,
                next.withRevision(2, 5_000))).state().revision());
        assertEquals(new CheckpointResult.Superseded(), imports.save(shard, source, next.withRevision(2, 6_000)));
    }

    /**
     * The segment index on a server engine: rows of all three tables exist, block and player lookups
     * agree with the events, a block never touched finds nothing, and emptying the index and catching up
     * writes the same rows byte for byte.
     */
    private static void assertPlaceIndex(Database database, Shard shard, EventStore store, Archive archive,
            ShardScope scope, List<PendingEvent> events) throws SQLException {
        Map<String, byte[]> packed = placeRows(database);
        assertTrue(packed.keySet().stream().anyMatch(key -> key.startsWith(database.tables().blockSegment())),
                "busy chunks have rows: " + packed.keySet());
        assertTrue(packed.keySet().stream().filter(key -> key.startsWith(database.tables().regionSegment())).count() > 0);
        assertEquals(2, packed.keySet().stream().filter(key -> key.startsWith(database.tables().actorSegment()))
                .count(), "a row for each of the two actors: " + packed.keySet());
        LookupQuery alex = new LookupQuery(new ServerScope.Local(), new Area.Everywhere(), TimeWindow.ALL,
                Set.of("alex"), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY);
        long byAlex = events.stream().filter(event -> event.actor().name().equals("Alex")).count();
        assertEquals(byAlex, store.count(shard, alex, scope), "a player lookup agrees with the events");
        assertEquals(Math.min(10, byAlex), store.find(shard, alex, scope, 0, 10, true).size());
        assertEquals(0, store.count(shard, LookupQuery.at(new Area.Block("world", 0, 0, 0)), scope));
        for (int i : new int[] {3, 517, 1_210, 1_599}) {
            long position = events.get(i).position();
            LookupQuery block = LookupQuery.at(new Area.Block("world", BlockPositions.x(position),
                    BlockPositions.y(position), BlockPositions.z(position)));
            long expected = events.stream().filter(event -> event.position() == position).count();
            assertEquals(expected, store.count(shard, block, scope), "block of event " + i);
        }
        database.transaction(connection -> {
            new SegmentIndexRepository().reset(connection, database.sql());
            return null;
        });
        assertEquals(Map.of(), placeRows(database));
        assertEquals(new SegmentIndex.CatchUp(4 + 4, false), archive.catchUpIndex(shard, 10),
                "four place/actor segments and four item-text segments");
        Map<String, byte[]> caughtUp = placeRows(database);
        assertEquals(packed.keySet(), caughtUp.keySet());
        packed.forEach((key, body) -> assertArrayEquals(body, caughtUp.get(key), key));
    }

    /**
     * The walk of id ranges a read naming many segments uses, on a server engine: page after page it
     * gives the segments in the candidates' newest-first order.
     */
    private static void assertRangeWalk(Database database) throws SQLException {
        SegmentRepository repository = new SegmentRepository();
        EventFilter everything = EventFilter.everything(0, Long.MAX_VALUE);
        List<Long> newestFirst = database.read(connection -> repository.candidates(connection, database.sql(),
                everything, 0, null, 32, true)).stream().map(SegmentRow::id).toList();
        List<Long> walked = new ArrayList<>();
        SegmentRange after = null;
        while (true) {
            SegmentRange from = after;
            List<SegmentRange> page = database.read(connection -> repository.newestRanges(connection, database.sql(),
                    everything, 0, from, 3));
            page.forEach(range -> walked.add(range.id()));
            if (page.size() < 3) {
                break;
            }
            after = page.getLast();
        }
        assertEquals(4, walked.size(), "two pages of three name the four segments");
        assertEquals(newestFirst, walked);
    }

    /** Every segment index row's body, by table, key and newest segment. */
    private static Map<String, byte[]> placeRows(Database database) throws SQLException {
        return database.read(connection -> {
            Map<String, byte[]> out = new TreeMap<>();
            for (PlaceIndexRepository.Kind kind : PlaceIndexRepository.Kind.values()) {
                try (Statement statement = connection.createStatement();
                        ResultSet rows = statement.executeQuery("SELECT world, " + kind.keyColumn() + ", newest, body "
                                + "FROM " + kind.table(database.sql()))) {
                    while (rows.next()) {
                        out.put(kind.table(database.sql()) + " " + rows.getInt(1) + " " + rows.getLong(2) + " "
                                + rows.getLong(3), rows.getBytes(4));
                    }
                }
            }
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT actor, newest, body FROM "
                            + database.tables().actorSegment())) {
                while (rows.next()) {
                    out.put(database.tables().actorSegment() + " " + rows.getInt(1) + " " + rows.getLong(2),
                            rows.getBytes(3));
                }
            }
            return out;
        });
    }

    /** Newest-first pages of 37 through both tiers. */
    private static List<Long> pages(EventStore store, Shard shard, LookupQuery query, ShardScope scope)
            throws SQLException {
        List<Long> ids = new ArrayList<>();
        long cursor = 0;
        while (true) {
            List<StoredEvent> page = store.find(shard, query, scope, cursor, 37, true);
            page.forEach(event -> ids.add(event.id()));
            if (page.size() < 37) {
                return ids;
            }
            cursor = page.getLast().id();
        }
    }

    private static List<Long> ids(List<StoredEvent> events) {
        return events.stream().map(StoredEvent::id).toList();
    }

    private static MigrationResult migrate(Database database) throws SQLException {
        return database.read(connection -> Migrations.apply(connection, database.dialect(), database.tables()));
    }

    private static StorageSettings settings(URI uri, String prefix) {
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        StorageType type = scheme.startsWith("postgres") ? StorageType.POSTGRESQL
                : scheme.equals("mariadb") ? StorageType.MARIADB : StorageType.MYSQL;
        String[] user = uri.getUserInfo() == null ? new String[] {"", ""} : uri.getUserInfo().split(":", 2);
        return StorageSettings.server(type, uri.getHost(), uri.getPort(), uri.getPath().substring(1), user[0],
                user.length > 1 ? user[1] : "", prefix);
    }

    private static void drop(Database database) throws SQLException {
        Tables t = database.tables();
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                for (String table : List.of(t.setting(), t.dataMigration(), t.importState(), t.regionSegment(), t.blockSegment(), t.actorSegment(), t.textSegment(), t.segmentIndex(), t.legacyPlaceRegion(), t.legacyPlaceChunk(), t.legacyPlaceState(), t.segmentFlag(), t.segment(), t.lease(), t.job(), t.event(), t.type(),
                        t.actor(), t.world(), t.server(), t.schemaVersion())) {
                    statement.execute("DROP TABLE IF EXISTS " + table);
                }
            }
            return null;
        });
    }

    /** A way to the server that can lose every packet without closing a connection, as a failed network does. */
    private static final class SilentNetwork implements AutoCloseable {

        private final ServerSocket listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        private volatile boolean silent;

        private SilentNetwork(@NotNull URI server) throws IOException {
            Thread.ofVirtual().start(() -> {
                while (!listener.isClosed()) {
                    try {
                        Socket client = listener.accept();
                        Socket target = new Socket(server.getHost(), server.getPort());
                        sockets.addAll(List.of(client, target));
                        Thread.ofVirtual().start(() -> forward(client, target));
                        Thread.ofVirtual().start(() -> forward(target, client));
                    } catch (IOException e) {
                        // Closed.
                    }
                }
            });
        }

        private int port() {
            return listener.getLocalPort();
        }

        private void silent(boolean lost) {
            silent = lost;
        }

        private void forward(@NotNull Socket from, @NotNull Socket to) {
            byte[] buffer = new byte[8192];
            try {
                for (int read = from.getInputStream().read(buffer); read >= 0; read = from.getInputStream().read(buffer)) {
                    if (!silent) {
                        to.getOutputStream().write(buffer, 0, read);
                    }
                }
            } catch (IOException e) {
                // Closed.
            }
        }

        @Override
        public void close() throws IOException {
            listener.close();
            for (Socket socket : sockets) {
                socket.close();
            }
        }
    }
}
