package gg.moonrise.hawkeye.core.service.rollback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.DatabaseFactory;
import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.ServerDatabases;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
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
import java.net.URI;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Opt-in, like {@code ServerDatabaseIntegrationTest}: runs when the environment names a server. */
@Tag("engines")
public class RollbackFlagsIntegrationTest {

    @TempDir
    private Path folder;

    /**
     * Flags, and events that may be stored already, are tried again until they are stored: what is given up must not
     * go on waiting on the server.
     */
    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void whatIsGivenUpAtALockedArchiveLeavesNoSessionWaiting(@NotNull String variable) throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        ServerRepository servers = new ServerRepository();
        EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create());
        HawkeyeExecutors stopped = new HawkeyeExecutors();
        stopped.shutdown();
        HawkeyeExecutors running = new HawkeyeExecutors();
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it", ServerDatabases.settings(
                URI.create(url), "f" + Long.toHexString(System.nanoTime()) + "_"), folder)) {
            try {
                ServerDatabases.migrate(database);
                ServerNode node = database.read(connection -> servers.register(connection, database.sql(), "survival",
                        "survival", 1));
                Shard shard = new Shard("it", database, new Dictionaries(new DictionaryRepository(),
                        new ActorRepository(), servers), true);
                List<PendingEvent> batch = List.of(new PendingEvent(EventIds.stamp(1_700_000_000_000L, 0), "world",
                        BlockPositions.pack(1, 64, 1), Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:stone",
                        "minecraft:air", 0, null));
                store.write(shard, node, "survival", batch);
                List<Long> ids = events(store, shard).stream().map(StoredEvent::id).toList();
                String segments = database.tables().segment();
                boolean postgres = database.dialect() == Dialect.POSTGRESQL;

                RollbackFlags stopping = new RollbackFlags(store, stopped);
                RollbackFlags.Operation last = stopping.open(shard, true);
                last.add(ids);
                CompletableFuture<EventIdSet> flagged = last.finish();
                database.transaction(connection -> {
                    try (Statement holder = connection.createStatement()) {
                        holder.execute(postgres ? "LOCK TABLE " + segments : "LOCK TABLES " + segments + " WRITE");
                        try {
                            stopping.close(Duration.ofSeconds(2));
                            assertTrue(flagged.isCompletedExceptionally());
                            assertNoneWaits(database, segments);

                            Shard writers = shard.answeringWithin(Duration.ofSeconds(2));
                            assertThrows(SQLException.class, () -> store.writeAgain(writers, node, "survival", batch));
                            assertNoneWaits(database, segments);
                        } finally {
                            if (!postgres) {
                                holder.execute("UNLOCK TABLES");
                            }
                        }
                    }
                    return null;
                });
                store.writeAgain(shard.answeringWithin(Duration.ofSeconds(20)), node, "survival", batch);

                RollbackFlags.Operation next = new RollbackFlags(store, running).open(shard, true);
                next.add(ids);
                assertEquals(1, next.finish().get(20, TimeUnit.SECONDS).size());
                assertTrue(events(store, shard).getFirst().rolledBack());
                assertEquals(1, events(store, shard).size());
            } finally {
                ServerDatabases.drop(database);
            }
        } finally {
            running.shutdown();
        }
    }

    private static @NotNull List<StoredEvent> events(@NotNull EventStore store, @NotNull Shard shard)
            throws SQLException {
        return store.find(shard, LookupQuery.at(new Area.Everywhere()), new ShardScope.All(), 0, 10, false);
    }

    private static void assertNoneWaits(@NotNull Database database, @NotNull String table) throws SQLException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (waiting(database, table) > 0 && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
        }
        assertEquals(0, waiting(database, table));
    }

    /** Other sessions with a statement that reads a table. */
    private static int waiting(@NotNull Database database, @NotNull String table) throws SQLException {
        return database.read(connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery(database.dialect() == Dialect.POSTGRESQL
                            ? "SELECT COUNT(*) FROM pg_stat_activity WHERE state = 'active' "
                                    + "AND pid <> pg_backend_pid() AND query LIKE 'SELECT%FROM " + table + " %'"
                            : "SELECT COUNT(*) FROM information_schema.processlist WHERE id <> CONNECTION_ID() "
                                    + "AND info LIKE 'SELECT%FROM " + table + " %'")) {
                rows.next();
                return rows.getInt(1);
            }
        });
    }
}
