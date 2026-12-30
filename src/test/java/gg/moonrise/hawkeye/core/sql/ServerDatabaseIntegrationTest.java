package gg.moonrise.hawkeye.core.sql;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.config.file.StorageType;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRange;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepositoryTest;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.event.HotPage;
import gg.moonrise.hawkeye.core.repository.importer.ImportStateRepository;
import gg.moonrise.hawkeye.core.repository.index.PlaceIndexRepository;
import gg.moonrise.hawkeye.core.repository.index.SegmentIndexRepository;
import gg.moonrise.hawkeye.core.repository.migration.DataMigrationRepository;
import gg.moonrise.hawkeye.core.repository.network.JobRepository;
import gg.moonrise.hawkeye.core.repository.network.LeaseRepository;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.repository.settings.SettingRepositoryTest;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.archive.KillVictimMigration;
import gg.moonrise.hawkeye.core.storage.archive.PreparedSegment;
import gg.moonrise.hawkeye.core.storage.disk.DiskProbe;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.importer.ImportStore;
import gg.moonrise.hawkeye.core.storage.index.SegmentIndex;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.core.storage.segment.FormatTwoSegments;
import gg.moonrise.hawkeye.core.storage.segment.PackedSegment;
import gg.moonrise.hawkeye.core.storage.segment.SegmentHeader;
import gg.moonrise.hawkeye.core.storage.segment.Segments;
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
import gg.moonrise.hawkeye.entity.job.JobStatus;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.entity.storage.PurgeBatch;
import gg.moonrise.hawkeye.entity.storage.PurgeCursor;
import gg.moonrise.hawkeye.entity.storage.SegmentTotals;
import gg.moonrise.hawkeye.support.HiddenCredentials;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.redact.Redactor;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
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
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.IntStream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Tag;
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
@Tag("engines")
public class ServerDatabaseIntegrationTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;

    @TempDir
    private Path folder;

    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_MARIADB snapshot isolation", "HAWKEYE_TEST_POSTGRES"})
    public void storageWorksOnServerEngines(@NotNull String engine) throws Exception {
        String prefix = "hk" + Long.toHexString(System.nanoTime()) + "_";
        Database database = new DatabaseFactory(name -> Optional.empty()).open("it",
                ServerDatabases.settings(engine, prefix), folder);
        try {
            run(database);
        } finally {
            ServerDatabases.drop(database);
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
                Database database = new DatabaseFactory(name -> Optional.empty()).open("it",
                        ServerDatabases.settings(new URI(server.getScheme(), server.getUserInfo(), "127.0.0.1",
                                network.port(), server.getPath(), null, null), "lost_"), folder)) {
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
                ServerDatabases.settings(URI.create(url), "lock_"), folder)) {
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
                        int waiting = waiting(database, "INSERT INTO " + table);
                        while (waiting > 0 && System.nanoTime() < deadline) {
                            Thread.sleep(100);
                            waiting = waiting(database, "INSERT INTO " + table);
                        }
                        assertEquals(0, waiting);
                        // Outside a transaction too: the writer adds new names to the dictionaries like this, and the
                        // jobs of the maintenance thread come again every minute. PostgreSQL limits only those.
                        Database outside = postgres ? database.housekeeping(Duration.ofSeconds(1)) : limited;
                        assertThrows(SQLException.class, () -> outside.read(other -> {
                            try (Statement statement = other.createStatement()) {
                                return statement.execute("INSERT INTO " + table + " VALUES (1)");
                            }
                        }));
                        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                        waiting = waiting(database, "INSERT INTO " + table);
                        while (waiting > 0 && System.nanoTime() < deadline) {
                            Thread.sleep(100);
                            waiting = waiting(database, "INSERT INTO " + table);
                        }
                        assertEquals(0, waiting, "in auto-commit mode");
                        if (!postgres) {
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
        StorageSettings settings = ServerDatabases.settings(URI.create(url), "limit_");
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
     * PostgreSQL may use one plan for all values only for a statement the driver has prepared for good. For the count
     * of an area that plan reads the whole table; for a page it is the fast one. The same connection runs both.
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "5"})
    public void onlyTheCountOfAnAreaIsPlannedForItsValuesUnlessTheOperatorSaysOtherwise(@NotNull String threshold)
            throws Exception {
        String url = System.getenv("HAWKEYE_TEST_POSTGRES");
        assumeTrue(url != null && !url.isBlank(), "HAWKEYE_TEST_POSTGRES is not set");
        StorageSettings settings = ServerDatabases.settings(URI.create(url),
                "plan" + Long.toHexString(System.nanoTime()) + "_");
        if (!threshold.isEmpty()) {
            Field parameters = StorageSettings.class.getDeclaredField("parameters");
            parameters.setAccessible(true);
            parameters.set(settings, Map.of("prepareThreshold", threshold));
        }
        Database database = new DatabaseFactory(name -> Optional.empty()).open("it", settings, folder);
        try {
            ServerDatabases.migrate(database);
            EventRepository repository = new EventRepository();
            EventFilter area = area(1_000);
            EventFilter block = area(0);
            List<String> prepared = database.read(connection -> {
                for (int run = 0; run < 12; run++) {
                    assertEquals(0, repository.count(connection, database.sql(), area));
                    assertEquals(0, repository.count(connection, database.sql(), block));
                    assertEquals(List.of(), repository.find(connection, database.sql(), area, 0, 10, true));
                }
                List<String> statements = new ArrayList<>();
                try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(
                        "SELECT statement FROM pg_prepared_statements")) {
                    while (rows.next()) {
                        statements.add(rows.getString(1));
                    }
                }
                return statements;
            });
            assertEquals(threshold.isEmpty() ? 0 : 1, prepared.stream().filter(sql -> sql.contains("COUNT(*)")
                    && sql.contains("pos BETWEEN")).count(), "counts of an area: " + prepared);
            assertEquals(1, prepared.stream().filter(sql -> sql.contains("COUNT(*)") && !sql.contains("pos BETWEEN"))
                    .count(), "counts of a block: " + prepared);
            assertEquals(1, prepared.stream().filter(sql -> sql.contains("ORDER BY id DESC")).count(),
                    "pages: " + prepared);
        } finally {
            ServerDatabases.drop(database);
            database.close();
        }
    }

    /** The events of one world from one position to another one, or at one position. */
    private static @NotNull EventFilter area(long length) {
        return new EventFilter(0, Long.MAX_VALUE, Set.of(), List.of(EventFilter.WorldRange.of(1, 5_000,
                5_000 + length)), EventFilter.Bounds.NONE, Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(),
                RollbackState.ANY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void theDiskIsMeasuredWithTheOperatorsQueryAndOtherwiseOnlyWhenTheServerTellsIt(@NotNull String variable)
            throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        StorageSettings settings = ServerDatabases.settings(URI.create(url), "disk_");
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

    /** How many sessions of the server still run a statement that begins like this. */
    private static int waiting(@NotNull Database database, @NotNull String start) throws SQLException {
        boolean postgres = database.dialect() == Dialect.POSTGRESQL;
        return database.read(connection -> {
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(postgres
                    ? "SELECT COUNT(*) FROM pg_stat_activity WHERE state = 'active' AND query LIKE '" + start + "%'"
                    : "SELECT COUNT(*) FROM information_schema.processlist WHERE info LIKE '" + start + "%'")) {
                rows.next();
                return rows.getInt(1);
            }
        });
    }

    /**
     * Waits until another session is stuck in a statement that begins like this. It has to be there twice in a row:
     * one that does not wait for the caller's locks is over by then, and what follows would test nothing.
     */
    private static void awaitBlocked(@NotNull Database database, @NotNull String start) throws SQLException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        int seen = 0;
        while (seen < 2 && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
            seen = waiting(database, start) > 0 ? seen + 1 : 0;
        }
        assertEquals(2, seen, "the other session waits for the lock");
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
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES", "HAWKEYE_TEST_POSTGRES repeatable read"})
    public void fifteenInstancesStartingTogetherMigrateOnceAndShareOnlyTheirOwnWorlds(@NotNull String engine)
            throws Exception {
        String prefix = "zones" + Long.toHexString(System.nanoTime()) + "_";
        StorageSettings settings = ServerDatabases.settings(engine, prefix);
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
                    MigrationResult result = ServerDatabases.migrate(pool);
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
            ShardScope survival = new ShardScope.Scopes(Set.of("survival"));
            List<StoredEvent> atOnePlace = store.findAll(reader, query, survival, id -> true);
            assertEquals(9, atOnePlace.stream().map(StoredEvent::server).distinct().count());
            assertEquals(ids(atOnePlace), scannedByTwo(reader, query, survival), "pages end inside the position");
        } finally {
            try {
                if (!pools.isEmpty()) {
                    ServerDatabases.drop(pools.getFirst());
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
        StorageSettings base = ServerDatabases.settings(uri, "hk_");
        // MySQL 8 answers a user it does not know as a decoy account whose plugin it picks at random, and one of those
        // ends the login in the driver before the server refuses anybody. So there it is the server's own user, with a
        // wrong password. PostgreSQL always names a user it does not know, and with trust authentication it would let
        // its own user in with any password.
        String unique = Long.toHexString(System.nanoTime());
        boolean postgres = base.type() == StorageType.POSTGRESQL;
        String user = postgres ? "hk_nobody_" + unique : uri.getUserInfo().split(":", 2)[0];
        HiddenCredentials login = new HiddenCredentials(user, "hk-wrong-password-" + unique);
        StorageSettings settings = StorageSettings.server(base.type(), uri.getHost(), uri.getPort(),
                uri.getPath().substring(1), "${HK_TEST_USER}", "${HK_TEST_PASSWORD}", "hk_");
        Map<String, String> environment = Map.of("HK_TEST_USER", user, "HK_TEST_PASSWORD", login.password());
        // A short pool timeout: the login is refused at once, the pool then gives up after a second.
        Field timeout = StorageSettings.class.getDeclaredField("connectionTimeoutMillis");
        timeout.setAccessible(true);
        timeout.setLong(settings, 1_000);
        Database database = new DatabaseFactory(name -> Optional.ofNullable(environment.get(name)))
                .open("it", settings, folder);
        try {
            SQLException failure = assertThrows(SQLException.class,
                    () -> database.read(connection -> connection.isValid(1)));
            List<String> messages = HiddenCredentials.messages(failure);
            messages.forEach(login::assertNotIn);
            StringWriter printed = new StringWriter();
            failure.printStackTrace(new PrintWriter(printed));
            assertFalse(printed.toString().contains(login.password()), "the printed exception shows the password");
            // The server refused the user by name. PostgreSQL: with a password, and with trust authentication.
            List<String> refusals = postgres ? List.of("authentication failed for user \"" + Redactor.MASK + "\"",
                    "role \"" + Redactor.MASK + "\" does not exist")
                    : List.of("Access denied for user '" + Redactor.MASK + "'@");
            assertTrue(messages.stream().anyMatch(message -> refusals.stream().anyMatch(message::contains)),
                    messages.toString());
        } finally {
            database.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_MARIADB snapshot isolation", "HAWKEYE_TEST_POSTGRES",
            "HAWKEYE_TEST_POSTGRES repeatable read"})
    public void workOfAnotherServerMeanwhileNeitherEndsAPurgeNorSplitsTheTotals(@NotNull String engine)
            throws Exception {
        String prefix = "race" + Long.toHexString(System.nanoTime()) + "_";
        Database database = new DatabaseFactory(name -> Optional.empty()).open("it",
                ServerDatabases.settings(engine, prefix), folder);
        try (ExecutorService other = Executors.newSingleThreadExecutor()) {
            ServerDatabases.migrate(database);
            Shard shard = new Shard("it", database, new Dictionaries(new DictionaryRepository(), new ActorRepository(),
                    new ServerRepository()), true);
            ServerNode node = database.read(connection -> new ServerRepository().register(connection, database.sql(),
                    "survival", "survival", T0));
            EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                    new ActorRepository()), Archives.create());
            List<PendingEvent> events = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                events.add(new PendingEvent(EventIds.stamp(T0 + i * 1000L, 0), "world", BlockPositions.pack(i, 64, 0),
                        Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:stone", "minecraft:air", 0, null));
            }
            store.write(shard, node, "survival", events);
            Future<Integer> second = database.transaction(connection -> {
                assertEquals(2, new EventRepository().deleteBatch(connection, database.sql(), 0, Long.MAX_VALUE,
                        List.of(), 2));
                Future<Integer> purge = other.submit(() -> store.purgeBatch(shard, T0 + 3_600_000, List.of(), 2));
                awaitBlocked(database, "DELETE FROM " + database.tables().event());
                return purge;
            });
            assertEquals(2, second.get(10, TimeUnit.SECONDS), "the next events, not none because the first are gone");

            List<PendingEvent> mixed = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                mixed.add(new PendingEvent(EventIds.stamp(T0 + i * 1000L, 0), i % 2 == 0 ? "world" : "nether",
                        BlockPositions.pack(i, 64, 0), Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:stone",
                        "minecraft:air", 0, null));
            }
            store.write(shard, node, "survival", mixed);
            Set<Integer> nether = Set.of(store.worlds(shard, Set.of("survival")).entrySet().stream()
                    .filter(world -> world.getValue().name().equals("nether")).findFirst().orElseThrow().getKey());
            Future<Integer> ofOneWorld = database.transaction(connection -> {
                assertEquals(2, new EventRepository().deleteBatch(connection, database.sql(), 0,
                        EventIds.floor(T0 + 4_000), nether, 2));
                Future<Integer> purge = other.submit(() -> {
                    int deleted = 0;
                    int batches = 0;
                    for (PurgeCursor cursor = PurgeCursor.START; !cursor.done(); batches++) {
                        assertTrue(batches < 20, "the purge comes to an end");
                        PurgeBatch batch = store.purgeBatch(shard, T0 + 3_600_000, nether, 2, cursor);
                        deleted += batch.deleted();
                        cursor = batch.next();
                    }
                    return deleted;
                });
                awaitBlocked(database, "DELETE FROM " + database.tables().event());
                return purge;
            });
            assertEquals(4, ofOneWorld.get(10, TimeUnit.SECONDS), "goes on after a batch another server deleted");
            assertEquals(6, (int) database.read(connection -> new EventRepository().deleteBatch(connection,
                    database.sql(), 0, Long.MAX_VALUE, List.of(), 100)), "the events of the other world are all there");

            store.writeArchived(shard, node, "survival", events, Archive.CALLING_THREAD);
            String segment = database.tables().segment();
            SegmentTotals before = database.read(connection -> new SegmentRepository().totals(connection,
                    database.sql()));
            assertEquals(4, before.events());
            assertEquals(before, database.read(connection -> new SegmentRepository().totals(afterItsFirstQuery(
                    connection, () -> {
                        run(database, "INSERT INTO " + segment + " (first_id, last_id, events, header, body) "
                                + "SELECT first_id, last_id, events, header, body FROM " + segment);
                        run(database, "DELETE FROM " + segment + " WHERE id = " + one(database, segment));
                        return null;
                    }), database.sql())));

            // The other server gives a lease back after this one saw it taken. Told that it did not get it, this one
            // would never give back what it has, and nobody could purge until it expires.
            LeaseRepository leases = new LeaseRepository();
            assertTrue(leases.tryAcquire(database, "purge", "creative", 1_000, 10_000));
            assertTrue((boolean) database.housekeeping().read(connection -> leases.tryAcquire(WatchedJdbc.proxy(
                    Connection.class, connection, (method, arguments, result) -> {
                        if (method.equals("prepareStatement") && ((String) arguments[0]).startsWith("INSERT")) {
                            assertTrue(assertDoesNotThrow(() -> leases.release(database, "purge", "creative", 11_000)));
                        }
                        return result;
                    }), database.sql(), "purge", "survival", 2_000, 10_000)));
            assertEquals(Optional.of("survival"), database.read(connection -> leases.holder(connection,
                    database.sql(), "purge", 2_000)));
        } finally {
            ServerDatabases.drop(database);
            database.close();
        }
    }

    /** The smallest id of a table. */
    private static long one(@NotNull Database database, @NotNull String table) throws SQLException {
        return database.read(connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT MIN(id) FROM " + table)) {
                rows.next();
                return rows.getLong(1);
            }
        });
    }

    /** A connection on which something else happens between its first query and what comes next. */
    private static @NotNull Connection afterItsFirstQuery(@NotNull Connection connection,
            @NotNull Callable<Void> action) {
        AtomicBoolean done = new AtomicBoolean();
        return watched(Connection.class, connection, (method, result) -> !method.equals("prepareStatement") ? result
                : watched(PreparedStatement.class, (PreparedStatement) result, (called, rows) -> {
                    if (called.equals("executeQuery") && done.compareAndSet(false, true)) {
                        action.call();
                    }
                    return rows;
                }));
    }

    private static <T> @NotNull T watched(@NotNull Class<T> type, @NotNull T target, @NotNull Watcher watcher) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method,
                arguments) -> watcher.returned(method.getName(), method.invoke(target, arguments))));
    }

    @FunctionalInterface
    private interface Watcher {

        @Nullable Object returned(@NotNull String method, @Nullable Object result) throws Exception;
    }

    private static void run(Database database) throws SQLException {
        assertInstanceOf(MigrationResult.Migrated.class, ServerDatabases.migrate(database));
        assertInstanceOf(MigrationResult.UpToDate.class, ServerDatabases.migrate(database));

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
        assertPayloadsReplaced(database);
        assertKilledPlayersNamed(database, shard, store, survival, archive);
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
        assertEquals(oldestFirst, scannedByTwo(shard, box, scope), "pages end between positions");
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
        PreparedSegment nameless = archive.prepareCompaction(shard, packing, now).orElseThrow();
        database.transaction(connection -> new EventRepository().setData(connection, database.sql(),
                Map.of(changed.getFirst(), new byte[] {1})));
        assertFalse(archive.commitCompaction(shard, nameless), "a new payload makes the pass stale");
        int packed = 0;
        int pass;
        while ((pass = archive.compact(shard, packing, now)) > 0) {
            packed += pass;
            assertTrue(packed <= 1_600, "packs no event twice");
        }
        assertEquals(1_600, packed, "four segments of 400 settled events");
        SegmentTotals totals = archive.totals(shard);
        assertEquals(new SegmentTotals(1_600, 4, totals.bytes()), totals);
        assertTrue(totals.bytes() > 0 && totals.bytes() < 1_600 * 8, "bytes " + totals.bytes());
        assertTotalsOfOtherHeaders(database);
        assertEquals(before, ids(store.find(shard, box, scope, 0, 10_000, true)));
        assertEquals(oldestFirst, ids(store.find(shard, box, scope, 0, 10_000, false)));
        assertEquals(before, pages(store, shard, box, scope));
        assertEquals(expectedLogs, store.count(shard, logs, scope));
        assertPlaceIndex(database, shard, store, archive, scope, events);
        assertRangeWalk(database);

        // One zone has listed the segments when another commits its flags for the same one, and then again when the
        // archiver replaces it.
        List<Long> pair = ids(store.find(shard, LookupQuery.at(new Area.Everywhere()), scope, 0, 2, false));
        Deque<SqlWork<Integer>> meanwhile = new ArrayDeque<>();
        EventStore overtaken = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create(new SegmentRepository() {
                    @Override
                    public @NotNull Optional<int[]> flagsForUpdate(@NotNull Connection connection, @NotNull Sql sql,
                            long segment) throws SQLException {
                        if (!meanwhile.isEmpty()) {
                            assertEquals(1, database.read(meanwhile.pop()));
                        }
                        return super.flagsForUpdate(connection, sql, segment);
                    }
                }, 2));
        meanwhile.add(connection -> store.setRolledBack(shard, List.of(pair.getFirst()), true));
        assertEquals(1, overtaken.setRolledBack(shard, List.of(pair.getLast()), true));
        assertEquals(2, store.setRolledBack(shard, pair, false), "neither rollback may overwrite the other");
        meanwhile.add(connection -> {
            SegmentRow listed = new SegmentRepository().candidates(connection, database.sql(),
                    EventFilter.everything(0, Long.MAX_VALUE), 0, null, 1, false).getFirst();
            return archive.replace(shard, listed, archive.rows(shard, listed,
                    EventFilter.everything(0, Long.MAX_VALUE)).orElseThrow()) ? 1 : 0;
        });
        assertEquals(1, overtaken.setRolledBack(shard, List.of(pair.getFirst()), true));
        assertTrue(meanwhile.isEmpty());
        assertEquals(1, store.setRolledBack(shard, pair, false), "the flag is in the segment that took over");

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

        // Purge the oldest half: two whole segments, one straddling the bound.
        for (int batches = 0; store.purgeBatch(shard, T0 + 1_000_000, List.of(), 300) > 0; batches++) {
            assertTrue(batches < 20, "the purge comes to an end");
        }
        assertEquals(1_000, store.count(shard, LookupQuery.at(new Area.Everywhere()), scope));
        assertEquals(before.stream().filter(id -> id >= EventIds.floor(T0 + 1_000_000)).count(),
                store.count(shard, box.withRollbackState(RollbackState.ROLLED_BACK), scope),
                "flags survive the rewrite of the straddling segment");

        JobRepository jobs = new JobRepository();
        long job = database.read(connection -> jobs.insert(connection, database.sql(), "creative", JobKind.ROLLBACK,
                "survival", "Alex", "v=1", 1));
        Database brief = database.housekeeping();
        assertTrue((boolean) brief.read(connection -> jobs.claim(connection, database.sql(), job, "mine", 2)));
        assertFalse((boolean) brief.read(connection -> jobs.claim(connection, database.sql(), job, "other", 2)));
        assertTrue((boolean) brief.read(connection -> jobs.claim(connection, database.sql(), job, "mine", 2)),
                "repeated because the answer was lost");
        assertEquals("mine", brief.read(connection -> jobs.open(connection, database.sql(), "creative")).getFirst()
                .result());
        assertEquals(0, (int) brief.read(connection -> jobs.abandon(connection, database.sql(), "creative", "mine",
                "gone", 3)));
        assertFalse((boolean) brief.read(connection -> jobs.finish(connection, database.sql(), job, "other",
                JobStatus.DONE, "ok|1|0|0|5", 3)));
        assertTrue((boolean) brief.read(connection -> jobs.finish(connection, database.sql(), job, "mine",
                JobStatus.DONE, "ok|1|0|0|5", 3)));
        assertFalse((boolean) brief.read(connection -> jobs.finish(connection, database.sql(), job, "mine",
                JobStatus.DONE, "ok|1|0|0|5", 3)));

        LeaseRepository leases = new LeaseRepository();
        assertTrue(leases.tryAcquire(brief, "archive", "survival", 1_000, 10_000));
        assertTrue(leases.tryAcquire(brief, "archive", "survival", 2_000, 10_000), "the holder renews");
        assertFalse(leases.tryAcquire(brief, "archive", "creative", 3_000, 10_000), "another server waits");
        assertTrue(leases.tryAcquire(brief, "archive", "creative", 13_000, 10_000), "an expired lease moves");
        assertTrue(leases.release(brief, "archive", "creative", 23_000));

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
            assertTrue(walked.size() <= 4, "each page goes on after the one before: " + walked);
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

    /** The ids {@link EventRepository#scanArea} finds with two rows a page, sorted: it returns them by position. */
    private static List<Long> scannedByTwo(Shard shard, LookupQuery query, ShardScope scope) throws SQLException {
        Database database = shard.database();
        QueryResolver resolver = new QueryResolver(new DictionaryRepository(), new ActorRepository());
        List<Long> ids = new ArrayList<>();
        database.read(connection -> {
            new EventRepository().scanArea(connection, database.sql(), HotPage.Columns.ALL,
                    resolver.resolve(connection, shard, query, scope).orElseThrow(), Long.MAX_VALUE, 2,
                    row -> ids.add(row.id()));
            return null;
        });
        return ids.stream().sorted().toList();
    }

    /** Newest-first pages of 37 through both tiers. */
    private static List<Long> pages(EventStore store, Shard shard, LookupQuery query, ShardScope scope)
            throws SQLException {
        List<Long> ids = new ArrayList<>();
        long cursor = 0;
        while (true) {
            List<StoredEvent> page = store.find(shard, query, scope, cursor, 37, true);
            assertTrue(ids.isEmpty() || page.isEmpty() || page.getFirst().id() < ids.getLast(),
                    "each page goes on after the one before");
            page.forEach(event -> ids.add(event.id()));
            if (page.size() < 37) {
                return ids;
            }
            cursor = page.getLast().id();
        }
    }

    /** Any byte arrives as given, in the events it was given for and no other; an event that is gone stays gone. */
    private static void assertPayloadsReplaced(@NotNull Database database) throws SQLException {
        EventRepository repository = new EventRepository();
        Sql sql = database.sql();
        List<EventRow> before = database.read(connection -> repository.find(connection, sql,
                EventFilter.everything(0, Long.MAX_VALUE), 0, 2_000, false));
        Map<Long, byte[]> payloads = new HashMap<>(Map.of(1L, new byte[] {1}));
        for (int i = 0; i < 1_100; i++) {
            byte[] payload = new byte[i % 3 * 128];
            for (int at = 0; at < payload.length; at++) {
                payload[at] = (byte) (i + at);
            }
            payloads.put(before.get(i).id(), payload);
        }
        database.read(connection -> {
            connection.setAutoCommit(false);
            try {
                assertEquals(1_100, repository.setData(connection, sql, payloads));
                List<EventRow> after = repository.find(connection, sql, EventFilter.everything(0, Long.MAX_VALUE), 0,
                        2_000, false);
                assertEquals(2_000, after.size());
                for (int i = 0; i < 2_000; i++) {
                    EventRow row = before.get(i);
                    assertArrayEquals(payloads.getOrDefault(row.id(), row.data()), after.get(i).data(), "event " + i);
                    assertEquals(row.withData(null), after.get(i).withData(null));
                }
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
            return null;
        });
    }

    /**
     * A kill logged before kills kept their victim gets the player whose death is next to it, and every other event
     * stays as it is: a kill that has a victim, one without a death, and a death with a large inventory.
     */
    private static void assertKilledPlayersNamed(@NotNull Database database, @NotNull Shard shard,
            @NotNull EventStore store, @NotNull ServerNode node, @NotNull Archive archive) throws SQLException {
        EventRepository repository = new EventRepository();
        Sql sql = database.sql();
        Actor alex = Actor.player(new UUID(0, 1), "Alex");
        Actor steve = Actor.player(new UUID(0, 2), "Steve");
        String player = KillVictimMigration.PLAYER;
        byte[] inventory = new byte[300_000];
        Arrays.fill(inventory, (byte) 7);
        byte[] victim = PayloadCodec.encode(new Payload.EntityInfo(new UUID(0, 3), "Before", 20));
        List<PendingEvent> events = List.of(
                deathEvent(0, 0, alex, Action.SNAPSHOT_DEATH, "", inventory),
                deathEvent(0, 1, Actor.source("lava"), Action.ENTITY_KILL, player, null),
                deathEvent(0, 2, alex, Action.BLOCK_BREAK, "minecraft:stone", null),
                deathEvent(1, 0, alex, Action.SNAPSHOT_DEATH, "", inventory),
                deathEvent(1, 1, steve, Action.ENTITY_KILL, player, victim),
                deathEvent(2, 1, steve, Action.ENTITY_KILL, player, null),
                deathEvent(3, 0, alex, Action.SNAPSHOT_DEATH, "", null),
                deathEvent(3, 1, steve, Action.ENTITY_KILL, "minecraft:zombie", null),
                deathEvent(4, 0, steve, Action.SNAPSHOT_DEATH, "", new byte[] {1}),
                deathEvent(4, 1, alex, Action.ENTITY_KILL, player, null));
        store.write(shard, node, "survival", events);
        EventFilter everything = EventFilter.everything(0, Long.MAX_VALUE);
        List<EventRow> before = database.read(connection -> repository.find(connection, sql, everything, 0, 3_000,
                false));
        assertEquals(2_010, before.size());
        List<Long> ids = before.subList(2_000, 2_010).stream().map(EventRow::id).toList();

        int type = before.get(2_001).subject();
        List<EventRow> found = new ArrayList<>();
        List<EventRow> page;
        do {
            long after = found.isEmpty() ? 0 : found.getLast().id();
            page = database.read(connection -> repository.findPlayerKills(connection, sql, Action.ENTITY_KILL.code(),
                    type, Action.SNAPSHOT_DEATH.code(), after, 3));
            found.addAll(page);
            assertTrue(found.size() <= 8, "each page goes on after the one before: " + found.size());
            assertTrue(page.isEmpty() || page.getFirst().id() > after, "each page goes on after the one before");
        } while (page.size() == 3);
        assertEquals(IntStream.of(0, 1, 3, 4, 5, 6, 8, 9).mapToObj(i -> before.get(2_000 + i).withData(null)).toList(),
                found, "deaths and kills of players only, without what they carry");
        List<Long> asked = List.of(1L, ids.get(1), ids.get(4), ids.get(5), ids.get(3), ids.get(9));
        assertEquals(Set.of(ids.get(1), ids.get(5), ids.get(9)), database.read(connection -> repository.withoutPayload(
                connection, sql, asked)), "neither those with a payload nor the one that does not exist");

        KillVictimMigration migration = new KillVictimMigration(archive, repository, new SegmentRepository(),
                new DataMigrationRepository(), Clock.systemUTC());
        assertEquals(new KillVictimMigration.Step(true, 2), migration.run(shard, Long.MAX_VALUE));

        List<EventRow> after = database.read(connection -> repository.find(connection, sql, everything, 0, 3_000,
                false));
        assertEquals(before.stream().map(row -> row.withData(null)).toList(),
                after.stream().map(row -> row.withData(null)).toList());
        Map<Long, Actor> named = Map.of(ids.get(1), alex, ids.get(9), steve);
        for (int i = 0; i < before.size(); i++) {
            Actor who = named.get(before.get(i).id());
            if (who == null) {
                assertArrayEquals(before.get(i).data(), after.get(i).data(), "event " + i);
            } else {
                assertEquals(new Payload.EntityInfo(who.uuid().orElseThrow(), who.name(), 0),
                        PayloadCodec.decode(after.get(i).data()));
            }
        }
        assertEquals(10, (int) database.read(connection -> repository.deleteIds(connection, sql, ids)));
    }

    /** An event of one of the deaths of {@link #assertKilledPlayersNamed}, each at a time and a block of its own. */
    private static @NotNull PendingEvent deathEvent(int death, int sequence, @NotNull Actor actor,
            @NotNull Action action, @NotNull String subject, byte @Nullable [] data) {
        return new PendingEvent(EventIds.stamp(T0 + 10_000_000 + death * 10_000L, sequence), "world",
                BlockPositions.pack(1_000 + death, 64, 0), actor, action, subject, null, 0, data);
    }

    /** The archive's size is right too when a segment has the format of earlier builds or a header nobody can read. */
    private static void assertTotalsOfOtherHeaders(@NotNull Database database) throws SQLException {
        String segment = database.tables().segment();
        database.transaction(connection -> {
            long id;
            byte[] header;
            byte[] body;
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(
                    "SELECT id, header, body FROM " + segment + " ORDER BY id LIMIT 1")) {
                rows.next();
                id = rows.getLong(1);
                header = rows.getBytes(2);
                body = rows.getBytes(3);
            }
            SegmentHeader parsed = SegmentHeader.parse(header);
            PackedSegment old = FormatTwoSegments.encode(Segments.decode(parsed, body, new int[0]), parsed.worlds());
            for (byte[][] stored : List.of(new byte[][] {old.header(), old.body()}, new byte[][] {{(byte) 0xFF}, body},
                    new byte[][] {header, body})) {
                try (PreparedStatement update = connection.prepareStatement("UPDATE " + segment
                        + " SET header = ?, body = ? WHERE id = ?")) {
                    update.setBytes(1, stored[0]);
                    update.setBytes(2, stored[1]);
                    update.setLong(3, id);
                    assertEquals(1, update.executeUpdate());
                }
                try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(
                        "SELECT SUM(LENGTH(header)) + SUM(LENGTH(body)) FROM " + segment)) {
                    rows.next();
                    assertEquals(new SegmentTotals(1_600, 4, rows.getLong(1)),
                            new SegmentRepository().totals(connection, database.sql()));
                }
            }
            return null;
        });
    }

    private static List<Long> ids(List<StoredEvent> events) {
        return events.stream().map(StoredEvent::id).toList();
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
