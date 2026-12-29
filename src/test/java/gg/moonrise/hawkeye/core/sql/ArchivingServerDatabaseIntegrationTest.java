package gg.moonrise.hawkeye.core.sql;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.management.ThreadMXBean;
import gg.moonrise.hawkeye.config.file.ArchiveSettings;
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
import gg.moonrise.hawkeye.core.storage.segment.PackedSegment;
import gg.moonrise.hawkeye.core.storage.shard.Dictionaries;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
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

                // The large rows change before every read: the pass is left to the next one, at once when interrupted.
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
                ServerDatabases.drop(database);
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
                ServerDatabases.settings(URI.create(url), prefix), folder);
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
