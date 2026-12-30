package gg.moonrise.hawkeye.core.sql;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.management.ThreadMXBean;
import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.ArchiveRows;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.index.PlaceIndex;
import gg.moonrise.hawkeye.core.storage.segment.PackedSegment;
import gg.moonrise.hawkeye.core.storage.shard.Dictionaries;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What an archiving pass reads and deletes on MySQL, MariaDB and PostgreSQL while other servers write. */
public class ArchivingServerDatabaseIntegrationTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;

    @TempDir
    private Path folder;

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
                ServerDatabases.settings(URI.create(url), prefix), folder)) {
            try {
                ServerDatabases.migrate(database);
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

                // 8 MiB commit among the rows of a page after it was measured, before its large rows are read. A server
                // that takes less than that in a statement gets three quarters of what it takes, which is still more
                // than the pass may read.
                long statement = database.read(connection -> new SegmentRepository().maxStatementBytes(connection,
                        database.sql()));
                byte[] late = new byte[(int) Math.min(8 * 1024 * 1024, statement / 4 * 3)];
                assertTrue(late.length > 5L * payload, "a server that takes only " + statement);
                Arrays.fill(late, (byte) 'a');
                EventRow lateRow = new EventRow(small * 10L + 5, 1, 1, 1, 1, 1, 0, 0, 0, late);
                before = allocated();
                racing(database, repository, (small - 100) * 10L, 5L * payload, attempt -> {
                });
                long undisturbed = allocated() - before;
                before = allocated();
                ArchiveRows raced = racing(database, repository, (small - 100) * 10L, 5L * payload, attempt -> {
                    if (attempt == 1) {
                        store(database, repository, lateRow);
                    }
                });
                received = allocated() - before;
                assertTrue(received < 8L * 1024 * 1024 && received < undisturbed + late.length / 2,
                        "the late row was received: allocated " + received + " instead of " + undisturbed);
                assertRows(rows.subList(small - 100, small + 4), raced);
                assertTrue(raced.capped());
                database.read(connection -> repository.deleteIds(connection, database.sql(), List.of(lateRow.id())));

                // A late row without a payload waits for the next pass too, and takes no measured row's place.
                EventRow empty = new EventRow(small * 10L + 5, 1, 1, 1, 1, 1, 0, 0, 0, null);
                ArchiveRows full = racing(database, repository, small * 10L, 4L * payload, attempt -> {
                    if (attempt == 1) {
                        store(database, repository, empty);
                    }
                });
                assertRows(rows.subList(small, small + 4), full);
                assertTrue(full.capped());
                database.read(connection -> repository.deleteIds(connection, database.sql(), List.of(empty.id())));

                // A purge takes the third large row before the large rows are read: those around it are read anyway.
                EventRow third = rows.get(small + 2);
                ArchiveRows purged = racing(database, repository, small * 10L, 4L * payload, attempt -> {
                    if (attempt == 1) {
                        remove(database, repository, List.of(third.id()));
                    }
                });
                List<EventRow> withoutThird = new ArrayList<>(rows.subList(small, small + 5));
                withoutThird.remove(third);
                assertRows(withoutThird, purged);
                assertTrue(purged.capped());
                store(database, repository, third);

                // The next row goes before every read: the pass is left to the next one, at once when interrupted.
                for (boolean interrupted : new boolean[] {false, true}) {
                    List<EventRow> gone = new ArrayList<>();
                    ArchiveRows changing = racing(database, repository, small * 10L, 5L * payload, attempt -> {
                        if (attempt <= 20) {
                            EventRow next = rows.get(small + attempt - 1);
                            remove(database, repository, List.of(next.id()));
                            gone.add(next);
                        }
                        if (interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    });
                    assertEquals(interrupted, Thread.interrupted());
                    assertRows(List.of(), changing);
                    assertFalse(changing.capped());
                    assertEquals(interrupted ? 1 : 3, gone.size(), "reads that were tried");
                    for (EventRow row : gone) {
                        store(database, repository, row);
                    }
                }

                ArchiveRows all = oldest(database, repository, 0, 10_000, Long.MAX_VALUE / 2);
                assertRows(rows, all);
                assertFalse(all.capped());

                // Ten payloads above their share are read together, and none of the 3 MB comes twice. MariaDB's
                // driver also keeps the whole result in a buffer.
                List<EventRow> mixed = new ArrayList<>();
                for (int i = 1; i <= 1_000; i++) {
                    byte[] data = new byte[i % 100 == 0 ? 8_000 : 3_000];
                    Arrays.fill(data, (byte) i);
                    mixed.add(new EventRow(100_000 + i, 1, i, 1, 1, 1, 0, 0, i % 2, data));
                }
                database.transaction(connection -> repository.insert(connection, database.sql(), mixed));
                List<String> statements = new ArrayList<>();
                before = allocated();
                ArchiveRows together = watched(database, repository, 100_000, 4L * 1024 * 1024, statements::add);
                received = allocated() - before;
                assertRows(mixed, together);
                long most = database.dialect() == Dialect.POSTGRESQL ? 5_000_000 : 7_800_000;
                assertTrue(received < most, "3 MB wait, allocated " + received);
                assertFalse(together.capped());
                assertEquals(2, statements.size(), () -> String.join("\n", statements));
            } finally {
                ServerDatabases.drop(database);
            }
        }
    }

    /** What another server does between two statements of an archiving pass. */
    @FunctionalInterface
    private interface Meanwhile {

        void run(int attempt) throws SQLException;
    }

    /** What is told of a statement before the database gets it. */
    @FunctionalInterface
    private interface Watcher {

        void prepared(@NotNull String statement) throws SQLException;
    }

    /** Reads for an archiving pass while something happens each time after rows were measured, before they are read. */
    private static @NotNull ArchiveRows racing(@NotNull Database database, @NotNull EventRepository repository,
            long afterId, long bytes, @NotNull Meanwhile meanwhile) throws SQLException {
        int[] attempts = new int[1];
        ArchiveRows read = watched(database, repository, afterId, bytes, statement -> {
            if (statement.contains(" WHERE id IN (")) {
                meanwhile.run(++attempts[0]);
            }
        });
        assertTrue(attempts[0] > 0, "nothing happened between the statements");
        return read;
    }

    private static @NotNull ArchiveRows watched(@NotNull Database database, @NotNull EventRepository repository,
            long afterId, long bytes, @NotNull Watcher watcher) throws SQLException {
        return database.read(connection -> repository.oldestForArchive((Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("prepareStatement")) {
                        watcher.prepared(arguments[0].toString());
                    }
                    return method.invoke(connection, arguments);
                }), database.sql(), afterId, Long.MAX_VALUE, 10_000, bytes));
    }

    /** Removes rows as a purge on another server would. */
    private static void remove(@NotNull Database database, @NotNull EventRepository repository, @NotNull List<Long> ids)
            throws SQLException {
        FutureTask<Integer> task = new FutureTask<>(() -> database.transaction(connection -> repository.deleteIds(
                connection, database.sql(), ids)));
        Thread.ofPlatform().start(task);
        finish(task);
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

    /**
     * With the limit the server has. By default that is 16 MiB a statement on MariaDB, where neither the events of one
     * insert nor the segment of one pass fit, and 64 MiB on MySQL. PostgreSQL has none. Some servers are set to 4 MiB.
     */
    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void largePayloadsAreStoredAndArchivedWhateverTheServerTakesInAStatement(@NotNull String variable)
            throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        String prefix = "large" + Long.toHexString(System.nanoTime()) + "_";
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it",
                ServerDatabases.settings(URI.create(url), prefix), folder)) {
            try {
                ServerDatabases.migrate(database);
                ServerRepository servers = new ServerRepository();
                ServerNode node = database.read(connection -> servers.register(connection, database.sql(), "survival",
                        "survival", T0));
                Shard shard = new Shard("it", database, new Dictionaries(new DictionaryRepository(),
                        new ActorRepository(), servers), true);
                long limit = database.read(connection -> new SegmentRepository().maxStatementBytes(connection,
                        database.sql()));
                List<Long> sizes = new ArrayList<>();
                Archive archive = Archives.create(new SegmentRepository() {
                    @Override
                    public long insert(@NotNull Connection connection, @NotNull Sql sql,
                            @NotNull PackedSegment segment) throws SQLException {
                        sizes.add(statementBytes(segment));
                        return super.insert(connection, sql, segment);
                    }
                }, PlaceIndex.BUSY_SEGMENTS);
                EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                        new ActorRepository()), archive);
                Random random = new Random(11);
                List<PendingEvent> events = new ArrayList<>();
                for (int i = 0; i < 450; i++) {
                    byte[] data = new byte[50_000];
                    random.nextBytes(data);
                    events.add(new PendingEvent(EventIds.stamp(T0 + i * 1000L, 0), "world",
                            BlockPositions.pack(i, 64, 0), Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:chest",
                            "minecraft:air", 0, data));
                }
                assertEquals(450, store.write(shard, node, "survival", events), "22 MB in one batch");
                List<StoredEvent> hot = store.findAll(shard, LookupQuery.at(new Area.Everywhere()),
                        new ShardScope.All(), id -> true);
                assertEquals(450, hot.size());
                for (int i = 0; i < 450; i++) {
                    assertArrayEquals(events.get(i).data(), hot.get(i).data(), "read by id after its row");
                }

                int packed = 0;
                for (int pass = 1; pass > 0;) {
                    pass = archive.compact(shard, new ArchiveSettings().withPacking(10_000, 60, 1),
                            T0 + 3 * 3_600_000);
                    packed += pass;
                    assertTrue(packed <= 450, "an event was packed twice: " + packed);
                }
                assertEquals(450, packed);
                assertEquals(sizes.size(), archive.totals(shard).segments());
                // An eighth stays free. Halving what is too large gives segments of more than half of the rest.
                long usable = limit - limit / 8;
                assertTrue(sizes.stream().allMatch(size -> size <= usable), limit + ": " + sizes);
                long fewest = Math.ceilDiv(22_500_000, usable);
                assertTrue(sizes.size() >= fewest && sizes.size() <= Math.max(1, fewest * 2), limit + ": " + sizes);
                // Random bytes do not shrink, and escaping adds less than a million to them.
                if (usable >= 23_500_000) {
                    assertEquals(1, sizes.size(), "limit " + limit);
                } else if (usable >= 14_000_000 && usable < 22_500_000) {
                    assertEquals(2, sizes.size(), "limit " + limit);
                }
                List<StoredEvent> stored = store.find(shard, LookupQuery.at(new Area.Everywhere()),
                        new ShardScope.All(), 0, 1_000, false);
                assertEquals(450, stored.size());
                for (int i = 0; i < 450; i++) {
                    assertArrayEquals(events.get(i).data(), stored.get(i).data());
                    assertEquals(withoutData(hot.get(i)), withoutData(stored.get(i)));
                }
                assertEquals(0L, archive.oldestWaitingId(shard), "nothing is left in the hot table");
            } finally {
                ServerDatabases.drop(database);
            }
        }
    }

    /** Everything but the payload, whose array only equals itself. */
    private static @NotNull StoredEvent withoutData(@NotNull StoredEvent event) {
        return new StoredEvent(event.id(), event.server(), event.world(), event.position(), event.actor(),
                event.action(), event.subject(), event.secondary(), event.amount(), event.rolledBack(), null);
    }

    /**
     * An archiving pass deletes the range of the rows it packed. PostgreSQL lets an event into that range after the
     * pass looked, before the rows go and after; MySQL makes it wait. A lock on the last row holds the pass up while it
     * looks, when PostgreSQL has already decided what it sees.
     */
    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES", "HAWKEYE_TEST_POSTGRES repeatable read"})
    public void anEventThatArrivesWhileItsRangeIsArchivedIsKept(@NotNull String engine) throws Exception {
        String prefix = "late" + Long.toHexString(System.nanoTime()) + "_";
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it",
                settings(engine, prefix), folder);
                ExecutorService writer = Executors.newSingleThreadExecutor();
                ExecutorService archiver = Executors.newSingleThreadExecutor()) {
            try {
                ServerDatabases.migrate(database);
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
                    until(() -> blocked(database, "SELECT id, flags, CASE ") == 1);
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

                List<Long> stored = store[0].find(shard, LookupQuery.at(new Area.Everywhere()),
                        new ShardScope.All(), 0, 1_000, false).stream().map(StoredEvent::id).toList();
                assertEquals(102, stored.size(), "every event once");
                assertEquals(EventIds.fromStamp(late.stamp(), node.node()), stored.get(50));
                assertEquals(EventIds.fromStamp(later.stamp(), node.node()), stored.get(60));
                assertEquals(100, archive.totals(shard).events());
            } finally {
                ServerDatabases.drop(database);
            }
        }
    }

    /**
     * A rollback marks events in two segments that the retention purge is deleting. It holds the first segment already
     * when the purge gets there, and wants the marks of both next: only a purge that takes the segments in the same
     * order, and their marks last, lets it have them. Before that, one marks events of a segment for the first time
     * while the purge is about to swap in the part of it that stays.
     */
    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES", "HAWKEYE_TEST_POSTGRES repeatable read"})
    public void aPurgeWaitsForARollbackThatMarksTheSameSegments(@NotNull String engine) throws Exception {
        String prefix = "marks" + Long.toHexString(System.nanoTime()) + "_";
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it",
                settings(engine, prefix), folder);
                ExecutorService purger = Executors.newSingleThreadExecutor()) {
            try {
                ServerDatabases.migrate(database);
                ServerRepository servers = new ServerRepository();
                ServerNode node = database.read(connection -> servers.register(connection, database.sql(), "survival",
                        "survival", T0));
                Shard shard = new Shard("it", database, new Dictionaries(new DictionaryRepository(),
                        new ActorRepository(), servers), true);
                List<PendingEvent> events = new ArrayList<>();
                for (int i = 0; i < 200; i++) {
                    events.add(new PendingEvent(EventIds.stamp(T0 + i * 1000L, 0), "world",
                            BlockPositions.pack(i, 64, 0), Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:stone",
                            "minecraft:air", 0, null));
                }
                SegmentRepository segments = new SegmentRepository();
                Archive archive = Archives.create(segments, 2);
                EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                        new ActorRepository()), archive);
                store.write(shard, node, "survival", events);
                for (int segment = 0; segment < 2; segment++) {
                    assertEquals(100, archive.compact(shard, new ArchiveSettings().withPacking(100, 60, 1),
                            T0 + 3_600_000));
                }
                List<Long> ids = events.stream().map(event -> EventIds.fromStamp(event.stamp(), node.node())).toList();
                String table = database.sql().tables().segment();
                Future<Integer> rewrite = database.transaction(connection -> {
                    assertEquals(1, archive.setRolledBack(connection, shard, List.of(ids.get(80)), true));
                    Future<Integer> started = purger.submit(() -> archive.purge(shard, ids.get(50), List.of(), 8));
                    until(() -> blocked(database, "SELECT id FROM " + table) == 1);
                    return started;
                });
                assertEquals(50, rewrite.get(30, TimeUnit.SECONDS));
                assertEquals(List.of(ids.get(80)), store.find(shard, LookupQuery.at(new Area.Everywhere())
                        .withRollbackState(RollbackState.ROLLED_BACK), new ShardScope.All(), 0, 200, false).stream()
                        .map(StoredEvent::id).toList(), "the mark is in the segment that took over");
                assertEquals(2, store.setRolledBack(shard, List.of(ids.get(53), ids.get(150)), true));

                Future<Integer> purge = database.transaction(connection -> {
                    try (PreparedStatement first = connection.prepareStatement("SELECT id FROM " + table
                            + " WHERE first_id = ? FOR UPDATE")) {
                        first.setLong(1, ids.get(50));
                        assertTrue(first.executeQuery().next());
                    }
                    Future<Integer> started = purger.submit(() -> archive.purge(shard, ids.getLast() + 1, List.of(),
                            8));
                    until(() -> blocked(database, "DELETE FROM " + table) == 1);
                    assertEquals(2, archive.setRolledBack(connection, shard, List.of(ids.get(54), ids.get(151)), true));
                    return started;
                });

                assertEquals(150, purge.get(30, TimeUnit.SECONDS));
                assertEquals(0, archive.totals(shard).segments());
                assertEquals(0, count(database, database.sql().tables().segmentFlag()), "marks go with their segments");
            } finally {
                ServerDatabases.drop(database);
            }
        }
    }

    /**
     * A batch whose first attempt was not answered may be stored and being packed when it is sent again. The insert
     * waits for the packing and then found no row, so the events were in both.
     */
    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_MARIADB", "HAWKEYE_TEST_POSTGRES",
            "HAWKEYE_TEST_POSTGRES repeatable read"})
    public void aBatchSentAgainWhileItIsPackedIsStoredOnce(@NotNull String engine) throws Exception {
        String prefix = "again" + Long.toHexString(System.nanoTime()) + "_";
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it",
                settings(engine, prefix), folder);
                ExecutorService writer = Executors.newSingleThreadExecutor()) {
            try {
                ServerDatabases.migrate(database);
                ServerRepository servers = new ServerRepository();
                ServerNode node = database.read(connection -> servers.register(connection, database.sql(), "survival",
                        "survival", T0));
                Shard shard = new Shard("it", database, new Dictionaries(new DictionaryRepository(),
                        new ActorRepository(), servers), true);
                List<PendingEvent> events = new ArrayList<>();
                for (int i = 0; i < 101; i++) {
                    events.add(new PendingEvent(EventIds.stamp(T0 + i * 1000L, 0), "world",
                            BlockPositions.pack(i, 64, 0), Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:stone",
                            "minecraft:air", 0, null));
                }
                EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                        new ActorRepository()), Archives.create());
                store.write(shard, node, "survival", events.subList(0, 100));
                List<Long> ids = events.stream().map(event -> EventIds.fromStamp(event.stamp(), node.node())).toList();
                assertEquals(1, store.setRolledBack(shard, List.of(ids.get(3)), true));
                String hot = database.sql().tables().event();
                List<Future<?>> again = new ArrayList<>();
                Archive packing = Archives.create(new SegmentRepository() {
                    @Override
                    public long insert(@NotNull Connection connection, @NotNull Sql sql, @NotNull PackedSegment segment)
                            throws SQLException {
                        // The rows are deleted, and nobody else knows yet.
                        again.add(writer.submit(() -> {
                            store.writeAgain(shard, node, "survival", events);
                            return null;
                        }));
                        until(() -> blocked(database, "INSERT INTO " + hot) == 1);
                        return super.insert(connection, sql, segment);
                    }
                }, 2);

                assertEquals(100, packing.compact(shard, new ArchiveSettings().withPacking(100, 60, 1),
                        T0 + 3_600_000));
                finish(again.getFirst());

                assertEquals(1, again.size());
                assertEquals(1, count(database, hot), "only what the first attempt did not have");
                LookupQuery everything = LookupQuery.at(new Area.Everywhere());
                assertEquals(101, store.count(shard, everything, new ShardScope.All()));

                // As older builds left them, one of them rolled back in the hot table only.
                store.write(shard, node, "survival", events);
                int hotOnly = database.transaction(connection -> new EventRepository().setRolledBack(connection,
                        database.sql(), List.of(ids.get(7)), true));
                assertEquals(1, hotOnly);
                assertEquals(1, store.setRolledBack(shard, List.of(ids.get(8)), true));
                // As the writer does, for whom PostgreSQL also has to end a statement in time.
                store.writeAgain(shard.answeringWithin(Duration.ofSeconds(60)), node, "survival", events);
                assertEquals(1, count(database, hot));
                assertEquals(List.of(ids.get(3), ids.get(7), ids.get(8)), store.find(shard,
                        everything.withRollbackState(RollbackState.ROLLED_BACK), new ShardScope.All(), 0, 200, false)
                        .stream().map(StoredEvent::id).toList());
            } finally {
                ServerDatabases.drop(database);
            }
        }
    }

    /** The settings of the engine that a variable names, if it is set, with the isolation that may follow the name. */
    private static @NotNull StorageSettings settings(@NotNull String engine, @NotNull String prefix) throws Exception {
        String variable = engine.split(" ")[0];
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        StorageSettings settings = ServerDatabases.settings(URI.create(url), prefix);
        return variable.equals(engine) ? settings : ServerDatabases.repeatableRead(settings);
    }

    private static int count(@NotNull Database database, @NotNull String table) throws SQLException {
        return database.read(connection -> {
            try (PreparedStatement asked = connection.prepareStatement("SELECT COUNT(*) FROM " + table);
                    ResultSet rows = asked.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        });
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
}
