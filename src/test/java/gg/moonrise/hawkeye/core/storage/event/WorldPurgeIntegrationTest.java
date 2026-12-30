package gg.moonrise.hawkeye.core.storage.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.zaxxer.hikari.HikariDataSource;
import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.DatabaseFactory;
import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.ServerDatabases;
import gg.moonrise.hawkeye.core.sql.Tables;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.shard.Dictionaries;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.entity.storage.PurgeBatch;
import gg.moonrise.hawkeye.entity.storage.PurgeCursor;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A purge of one world finds the end of a batch in one statement and deletes in the next. Here something else always
 * happens in between: a server replays its spool, or another one purges the same events.
 */
public class WorldPurgeIntegrationTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;
    private static final long BEFORE = T0 + 3_600_000;
    private static final int LIMIT = 5;

    @TempDir
    private Path folder;

    private @Nullable Database database;
    private Shard shard;
    private EventStore store;
    private ServerNode node;
    private Set<Integer> nether;
    /** Runs before the second connection from now on is borrowed. */
    private @Nullable Meanwhile meanwhile;
    private int borrowed;
    private int sequence;

    /** SQLite always; a server when a variable names it, or all of them when none may be left out. */
    private static @NotNull Stream<String> engines() {
        boolean all = "1".equals(System.getenv("HAWKEYE_TEST_ALL"));
        return Stream.of("SQLITE", "HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES")
                .filter(engine -> all || engine.equals("SQLITE")
                        || !System.getenv().getOrDefault(engine, "").isBlank());
    }

    @AfterEach
    public void tearDown() throws SQLException {
        if (database != null) {
            if (database.dialect() != Dialect.SQLITE) {
                ServerDatabases.drop(database);
            }
            database.close();
        }
    }

    @ParameterizedTest
    @MethodSource("engines")
    public void eventsThatComeInAfterALastBatchWasFoundDoNotMakeItLargerThanTheLimit(@NotNull String engine)
            throws SQLException {
        open(engine);
        write("nether", 1_000, 1);

        betweenTheStatements(() -> write("nether", 2_000, 12));
        assertEquals(13, purge(PurgeCursor.START));
    }

    @ParameterizedTest
    @MethodSource("engines")
    public void eventsThatComeInBetweenThoseOfAFullBatchDoNotMakeItLargerThanTheLimit(@NotNull String engine)
            throws SQLException {
        open(engine);
        write("nether", 1_000, 7);

        betweenTheStatements(() -> write("nether", 1_001, 12));
        assertEquals(19, purge(PurgeCursor.START));
    }

    @ParameterizedTest
    @MethodSource("engines")
    public void aBatchThatAnotherServerDeletedFirstDoesNotHideWhatCameInBeforeIt(@NotNull String engine)
            throws SQLException {
        open(engine);
        write("nether", 1_000, LIMIT);

        betweenTheStatements(() -> assertEquals(LIMIT, store.purgeBatch(shard, BEFORE, nether, LIMIT)));
        PurgeBatch first = store.purgeBatch(shard, BEFORE, nether, LIMIT, PurgeCursor.START);
        assertEquals(0, first.deleted());
        write("nether", 0, 3);
        assertEquals(3, purge(first.next()));
    }

    /** SQLite looks at only so many events by id before it asks the index by world. */
    @ParameterizedTest
    @MethodSource("engines")
    public void aBatchFindsEventsBehindManyOfAWorldThatStays(@NotNull String engine) throws SQLException {
        open(engine);
        write("nether", 3_000, LIMIT);
        write("world", 10_000, 150);
        write("nether", 30_000, 3);

        PurgeBatch first = store.purgeBatch(shard, BEFORE, nether, LIMIT, PurgeCursor.START);
        PurgeBatch second = store.purgeBatch(shard, BEFORE, nether, LIMIT, first.next());
        assertEquals(LIMIT, first.deleted());
        assertEquals(3, second.deleted());
        assertEquals(170, count(new Area.World("world")), "every event of the other world");
    }

    /** Has something happen between the two statements of the next batch, which borrows a connection for each. */
    private void betweenTheStatements(@NotNull Meanwhile action) {
        borrowed = 0;
        meanwhile = action;
    }

    /**
     * Purges the nether to the end.
     *
     * @return how many events the purge deleted
     */
    private int purge(@NotNull PurgeCursor from) throws SQLException {
        int deleted = 0;
        int batches = 0;
        for (PurgeCursor cursor = from; !cursor.done(); batches++) {
            assertTrue(batches < 20, "the purge comes to an end");
            PurgeBatch batch = store.purgeBatch(shard, BEFORE, nether, LIMIT, cursor);
            assertTrue(batch.deleted() <= LIMIT, "deleted " + batch.deleted() + " in one batch");
            deleted += batch.deleted();
            cursor = batch.next();
        }
        assertEquals(0, count(new Area.World("nether")), "none is left when the purge says it is complete");
        assertEquals(20, count(new Area.World("world")), "every event of the other world");
        return deleted;
    }

    private long count(@NotNull Area area) throws SQLException {
        return store.count(shard, LookupQuery.at(area), new ShardScope.All());
    }

    /** Stores events of one world, one every 100 ms. */
    private void write(@NotNull String world, long offset, int count) throws SQLException {
        store.write(shard, node, "survival", IntStream.range(0, count).mapToObj(i -> new PendingEvent(
                EventIds.stamp(T0 + offset + i * 100L, sequence++), world, BlockPositions.pack(i, 64, 0),
                Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:stone", "minecraft:air", 0, null)).toList());
    }

    /** Opens an engine with 20 events of the world that stays. */
    private void open(@NotNull String engine) throws SQLException {
        String url = System.getenv(engine);
        boolean server = !engine.equals("SQLITE");
        assumeTrue(!server || url != null && !url.isBlank(), engine + " is not set");
        String prefix = "purge" + Long.toHexString(System.nanoTime()) + "_";
        StorageSettings settings = server ? ServerDatabases.settings(URI.create(url), prefix)
                : new StorageSettings().withSqliteFile("hawkeye.db");
        HikariDataSource pool = new HikariDataSource(new DatabaseFactory(name -> Optional.empty()).config("it",
                settings, folder)) {
            @Override
            public @NotNull Connection getConnection() throws SQLException {
                Meanwhile action = meanwhile;
                if (action != null && ++borrowed == 2) {
                    meanwhile = null;
                    action.run();
                }
                return super.getConnection();
            }
        };
        database = new Database("it", Dialect.of(settings.type()), new Tables(settings.tablePrefix()), pool, pool);
        ServerDatabases.migrate(database);
        shard = new Shard("it", database, new Dictionaries(new DictionaryRepository(), new ActorRepository(),
                new ServerRepository()), true);
        node = database.read(connection -> new ServerRepository().register(connection, database.sql(), "survival",
                "survival", T0));
        store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create());
        write("world", 0, 20);
        write("nether", 0, 1);
        nether = store.worlds(shard, Set.of("survival")).entrySet().stream()
                .filter(world -> world.getValue().name().equals("nether")).map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        assertEquals(1, store.purgeBatch(shard, BEFORE, nether, LIMIT));
    }

    @FunctionalInterface
    private interface Meanwhile {

        void run() throws SQLException;
    }
}
