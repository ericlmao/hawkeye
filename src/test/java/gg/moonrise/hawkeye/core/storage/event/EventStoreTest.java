package gg.moonrise.hawkeye.core.storage.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.sql.Tables;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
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
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class EventStoreTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;
    private static final Actor ALEX = Actor.player(UUID.fromString("00000000-0000-0000-0000-00000000000a"), "Alex");
    private static final Actor STEVE = Actor.player(UUID.fromString("00000000-0000-0000-0000-00000000000b"), "Steve");
    private static final Actor TNT = Actor.source("tnt");
    private static final String STONE = "minecraft:stone";
    private static final String AIR = "minecraft:air";
    private static final String STAIRS = "minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]";

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private EventStore store;
    private ServerNode survival;
    private final AtomicInteger sequence = new AtomicInteger();

    @BeforeEach
    public void setUp() throws SQLException {
        harness = SqliteHarness.open(folder);
        store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create());
        survival = harness.register("survival", "survival");
    }

    @AfterEach
    public void tearDown() {
        harness.close();
    }

    @Test
    public void writesAndReadsBackEveryField() throws SQLException {
        byte[] sign = PayloadCodec.encode(new Payload.Text("hello"));
        PendingEvent live = event(T0 - 1_000, "world", 0, 64, 0, ALEX, Action.BLOCK_BREAK, STONE, AIR, 0, null);
        List<PendingEvent> batch = List.of(
                event(T0, "world", 10, 64, -20, ALEX, Action.BLOCK_BREAK, STAIRS, AIR, 0, null),
                event(T0 + 5, "world", 10, 64, -20, STEVE, Action.CHAT, "", null, 0, sign),
                event(T0 + 9, "world", 11, 65, -21, ALEX, Action.CONTAINER_WITHDRAW, "minecraft:diamond", null, 12,
                        null),
                // stored as rolled back
                new PendingEvent(live.stamp(), live.world(), live.position(), live.actor(), live.action(),
                        live.subject(), live.secondary(), live.amount(), live.data(), true));
        assertEquals(4, write(survival, "survival", batch));
        assertEquals(0, write(survival, "survival", batch), "a retried batch is written once");

        List<StoredEvent> events = find(LookupQuery.at(new Area.Everywhere()));
        assertEquals(4, events.size());
        assertTrue(events.get(3).rolledBack(), "an event stored as rolled back is flagged");
        StoredEvent withdraw = events.getFirst();
        assertEquals(Action.CONTAINER_WITHDRAW, withdraw.action());
        assertEquals("minecraft:diamond", withdraw.subject());
        assertEquals(12, withdraw.amount());
        assertNull(withdraw.secondary());
        assertEquals("survival", withdraw.server());
        StoredEvent chat = events.get(1);
        assertEquals("Steve", chat.actor().name());
        assertEquals(new Payload.Text("hello"), chat.payload().orElseThrow());
        StoredEvent broke = events.get(2);
        assertEquals(STAIRS, broke.subject());
        assertEquals(AIR, broke.secondary());
        assertEquals("world", broke.world());
        assertEquals(10, broke.x());
        assertEquals(64, broke.y());
        assertEquals(-20, broke.z());
        assertEquals(T0, broke.epochMillis());
        assertFalse(broke.rolledBack());
    }

    @Test
    public void aBoxIsExactAcrossChunkBordersAndNegativeCoordinates() throws SQLException {
        List<PendingEvent> events = new ArrayList<>();
        for (int x = -40; x <= 40; x += 4) {
            for (int z = -40; z <= 40; z += 4) {
                for (int y : new int[] {-64, 0, 70, 319}) {
                    events.add(event(T0, "world", x, y, z, ALEX, Action.BLOCK_PLACE, STONE, AIR, 0, null));
                }
            }
        }
        events.add(event(T0, "nether", 0, 70, 0, ALEX, Action.BLOCK_PLACE, STONE, AIR, 0, null));
        write(survival, "survival", events);

        Area.Box box = new Area.Box("world", -17, 0, -9, 13, 100, 31);
        long expected = events.stream()
                .filter(event -> event.world().equals("world"))
                .filter(event -> box.contains(BlockPositions.x(event.position()), BlockPositions.y(event.position()),
                        BlockPositions.z(event.position())))
                .count();
        LookupQuery query = LookupQuery.at(box);
        assertEquals(expected, store.count(harness.shard(), query, all()));
        List<StoredEvent> found = store.find(harness.shard(), query, all(), 0, 10_000, true);
        assertEquals(expected, found.size());
        assertTrue(found.stream().allMatch(event -> box.contains(event.x(), event.y(), event.z())));

        // A wide box is read as edge and interior chunk ranges and stays exact.
        List<PendingEvent> wide = new ArrayList<>();
        for (int x = -3000; x <= 3000; x += 250) {
            for (int z : new int[] {-500, -101, -100, 0, 100, 101, 500}) {
                wide.add(event(T0, "wide", x, 64, z, ALEX, Action.BLOCK_PLACE, STONE, AIR, 0, null));
            }
        }
        write(survival, "survival", wide);
        Area.Box wideBox = new Area.Box("wide", -2001, -64, -100, 2010, 320, 100);
        long inWideBox = wide.stream().filter(event -> wideBox.contains(BlockPositions.x(event.position()),
                BlockPositions.y(event.position()), BlockPositions.z(event.position()))).count();
        assertEquals(inWideBox, store.count(harness.shard(), LookupQuery.at(wideBox), all()));

        // Several worlds read every one of them; a name the shard never saw only adds nothing.
        assertEquals(1 + wide.size(), store.count(harness.shard(),
                LookupQuery.at(new Area.Worlds(Set.of("nether", "wide", "nowhere"))), all()));
    }

    @Test
    public void filtersByActorTypeActionAndTime() throws SQLException {
        write(survival, "survival", List.of(
                event(T0, "world", 0, 64, 0, ALEX, Action.BLOCK_PLACE, STAIRS, AIR, 0, null),
                event(T0 + 60_000, "world", 1, 64, 0, ALEX, Action.BLOCK_BREAK, STONE, AIR, 0, null),
                event(T0 + 120_000, "world", 2, 64, 0, STEVE, Action.BLOCK_BREAK, STAIRS, AIR, 0, null),
                event(T0 + 180_000, "world", 3, 64, 0, TNT, Action.BLOCK_BREAK, STONE, AIR, 0, null)));
        LookupQuery base = LookupQuery.at(new Area.Everywhere());

        assertEquals(2, find(withActors(base, Set.of("alex"))).size(), "names match case-insensitively");
        assertEquals(1, find(withActors(base, Set.of("#tnt"))).size());
        assertEquals(0, find(withActors(base, Set.of("nobody"))).size(), "an unknown actor matches nothing");
        assertEquals(2, find(withTypes(base, Set.of("minecraft:oak_stairs"))).size(), "a material matches its states");
        assertEquals(3, find(base.withActions(Set.of(Action.BLOCK_BREAK))).size());
        assertEquals(2, find(base.withTime(new TimeWindow(T0 + 60_000, T0 + 120_000))).size());
        LookupQuery excluding = new LookupQuery(base.servers(), base.area(), base.time(), Set.of(), Set.of("steve"),
                Set.of(), Set.of(), Set.of("minecraft:oak_stairs"), RollbackState.ANY);
        assertEquals(2, find(excluding).size());
    }

    @Test
    public void purgesInBatchesOldestFirst() throws SQLException {
        List<PendingEvent> events = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            events.add(event(T0 + i * 1000L, "world", i, 64, 0, ALEX, Action.BLOCK_PLACE, STONE, AIR, 0, null));
        }
        write(survival, "survival", events);
        assertEquals(10, store.purgeBatch(harness.shard(), T0 + 20_000, List.of(), 10));
        assertEquals(10, store.purgeBatch(harness.shard(), T0 + 20_000, List.of(), 10));
        assertEquals(0, store.purgeBatch(harness.shard(), T0 + 20_000, List.of(), 10));
        List<StoredEvent> left = find(LookupQuery.at(new Area.Everywhere()));
        assertEquals(10, left.size());
        assertEquals(20, left.getLast().x());
    }

    @Test
    public void aPurgeOfOneWorldDoesNotLookAtTheOthersAgainAndStillTakesWhatCameInBehindIt() throws SQLException {
        List<PendingEvent> events = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            events.add(event(T0 + i * 1000L, i % 2 == 0 ? "world" : "nether", i, 64, 0, ALEX, Action.BLOCK_PLACE, STONE,
                    AIR, 0, null));
        }
        write(survival, "survival", events);
        Set<Integer> nether = store.worlds(harness.shard(), Set.of("survival")).entrySet().stream()
                .filter(world -> world.getValue().name().equals("nether")).map(Map.Entry::getKey)
                .collect(Collectors.toSet());

        PurgeBatch first = store.purgeBatch(harness.shard(), T0 + 30_000, nether, 5, PurgeCursor.START);
        assertEquals(5, first.deleted());
        write(survival, "survival", List.of(event(T0 + 500, "nether", 100, 64, 0, ALEX, Action.BLOCK_PLACE, STONE, AIR,
                0, null)));
        PurgeBatch second = store.purgeBatch(harness.shard(), T0 + 30_000, nether, 5, first.next());
        assertEquals(5, second.deleted());
        assertTrue(find(LookupQuery.at(new Area.Everywhere())).stream().anyMatch(event -> event.x() == 100),
                "the second batch goes on after the first");

        int deleted = 0;
        for (PurgeCursor cursor = second.next(); !cursor.done();) {
            PurgeBatch batch = store.purgeBatch(harness.shard(), T0 + 30_000, nether, 5, cursor);
            deleted += batch.deleted();
            cursor = batch.next();
        }
        assertEquals(6, deleted, "the other five, and the late one, which no batch but one of another walk sees");
        List<StoredEvent> left = find(LookupQuery.at(new Area.Everywhere()));
        assertEquals(20, left.stream().filter(event -> event.x() % 2 == 0).count(), "every event of the other world");
        assertEquals(List.of(31, 33, 35, 37, 39), left.stream().map(StoredEvent::x).filter(x -> x % 2 == 1).sorted()
                .toList(), "and what is not old enough");
    }

    @Test
    public void serversSharingADatabaseKeepTheirWorldsApart() throws SQLException {
        ServerNode creative = harness.register("creative", "creative");
        write(survival, "survival", List.of(event(T0, "world", 0, 64, 0, ALEX, Action.BLOCK_PLACE, STONE, AIR, 0,
                null)));
        writeAs(harness.otherServerView(), creative, "creative", List.of(
                event(T0, "world", 0, 64, 0, ALEX, Action.BLOCK_BREAK, STONE, AIR, 0, null),
                event(T0 + 1, "world", 1, 64, 0, STEVE, Action.BLOCK_BREAK, STONE, AIR, 0, null)));

        LookupQuery everywhere = LookupQuery.at(new Area.Everywhere());
        ShardScope survivalOnly = new ShardScope.Scopes(Set.of("survival"));
        assertEquals(1, store.count(harness.shard(), everywhere, survivalOnly));
        assertEquals(1, store.count(harness.shard(), LookupQuery.at(new Area.Block("world", 0, 64, 0)), survivalOnly));
        assertEquals(3, store.count(harness.shard(), everywhere, all()));
        List<StoredEvent> network = find(everywhere);
        assertEquals(Set.of("survival", "creative"), Set.copyOf(network.stream().map(StoredEvent::server).toList()));
        assertTrue(creative.node() != survival.node());
        assertEquals(0, store.count(harness.shard(), everywhere, new ShardScope.Scopes(Set.of())));

        // The other server creates a world after this one has read the others.
        writeAs(harness.otherServerView(), creative, "creative", List.of(
                event(T0 + 2, "late", 0, 64, 0, STEVE, Action.BLOCK_BREAK, STONE, AIR, 0, null)));
        assertEquals("late", find(everywhere).getFirst().world());
    }

    /** On MySQL a second connection for each batch of the writer is four more round trips. */
    @Test
    public void aBatchOfKnownNamesBorrowsOneConnectionAndANewNameIsStillStored() throws SQLException {
        Actor renamed = Actor.player(UUID.fromString(ALEX.key()), "Alexander");
        write(survival, "survival", List.of(event(T0, "world", 0, 64, 0, ALEX, Action.BLOCK_PLACE, STONE, AIR, 0,
                null)));
        harness.borrowed();
        assertEquals(1, write(survival, "survival", List.of(event(T0 + 1, "world", 1, 64, 0, ALEX,
                Action.BLOCK_BREAK, AIR, STONE, 0, null))));
        assertEquals(1, harness.borrowed(), "world, actor and types are known");

        write(survival, "survival", List.of(event(T0 + 2, "world", 2, 64, 0, renamed, Action.BLOCK_PLACE, STONE, AIR,
                0, null)));
        write(survival, "survival", List.of(event(T0 + 3, "world_nether", 3, 64, 0, renamed, Action.BLOCK_PLACE,
                STONE, AIR, 0, null)));
        write(survival, "survival", List.of(event(T0 + 4, "world", 4, 64, 0, TNT, Action.BLOCK_BREAK, STAIRS, AIR,
                0, null)));
        List<StoredEvent> seen = store.find(harness.otherServerView(), LookupQuery.at(new Area.Everywhere()), all(),
                0, 10, false);
        assertEquals(List.of("Alexander", "Alexander", "Alexander", "Alexander", "#tnt"),
                seen.stream().map(event -> event.actor().name()).toList());
        assertEquals(List.of("world", "world", "world", "world_nether", "world"),
                seen.stream().map(StoredEvent::world).toList());
        assertEquals(List.of(STONE, AIR, STONE, STONE, STAIRS), seen.stream().map(StoredEvent::subject).toList());
    }

    @Test
    public void aRenamedPlayerKeepsTheirHistory() throws SQLException {
        Actor renamed = Actor.player(UUID.fromString(ALEX.key()), "Alexander");
        write(survival, "survival", List.of(event(T0, "world", 0, 64, 0, ALEX, Action.BLOCK_PLACE, STONE, AIR, 0,
                null)));
        write(survival, "survival", List.of(event(T0 + 1, "world", 1, 64, 0, renamed, Action.BLOCK_PLACE, STONE, AIR,
                0, null)));
        LookupQuery byNewName = withActors(LookupQuery.at(new Area.Everywhere()), Set.of("alexander"));
        assertEquals(2, find(byNewName).size());
        assertEquals(0, find(withActors(LookupQuery.at(new Area.Everywhere()), Set.of("alex"))).size());
    }

    @Test
    public void anImportNeverRenamesAKnownPlayerButNamesANewOne() throws SQLException {
        write(survival, "survival", List.of(event(T0, "world", 0, 64, 0, ALEX, Action.BLOCK_PLACE, STONE, AIR, 0,
                null)));
        Actor oldName = Actor.player(UUID.fromString(ALEX.key()), "OldAlex");
        Actor newcomer = Actor.player(new UUID(0, 99), "Newcomer");
        // Another cache than the live writer's, so the repository decides, not the cache.
        store.writeImported(harness.otherServerView(), survival, "survival", List.of(
                event(T0 - 5_000, "world", 1, 64, 0, oldName, Action.BLOCK_PLACE, STONE, AIR, 0, null),
                event(T0 - 4_000, "world", 2, 64, 0, newcomer, Action.BLOCK_PLACE, STONE, AIR, 0, null)),
                Runnable::run, connection -> null);

        assertEquals(2, find(withActors(LookupQuery.at(new Area.Everywhere()), Set.of("alex"))).size());
        assertEquals(0, find(withActors(LookupQuery.at(new Area.Everywhere()), Set.of("oldalex"))).size());
        assertEquals(1, find(withActors(LookupQuery.at(new Area.Everywhere()), Set.of("newcomer"))).size());
        assertEquals(Set.of("Alex", "Newcomer"), Set.copyOf(find(LookupQuery.at(new Area.Everywhere())).stream()
                .map(event -> event.actor().name()).toList()), "seen through a fresh cache too");
        assertEquals(Set.of("Alex", "Newcomer"), Set.copyOf(store.find(harness.otherServerView(),
                LookupQuery.at(new Area.Everywhere()), all(), 0, 10, true).stream()
                .map(event -> event.actor().name()).toList()));
    }

    @Test
    public void anImportedSegmentCommitsWithItsAlongsideWorkAndRollsBackWithIt() throws SQLException {
        Tables tables = harness.database().tables();
        List<PendingEvent> batch = List.of(event(T0, "world", 0, 64, 0, ALEX, Action.BLOCK_PLACE, STONE, AIR, 0,
                null));
        SQLException failure = assertThrows(SQLException.class, () -> store.writeImported(harness.shard(), survival,
                "survival", batch, Runnable::run, connection -> {
                    insertLease(connection, tables, "failed");
                    throw new SQLException("checkpoint moved");
                }));
        assertEquals("checkpoint moved", failure.getMessage());
        assertEquals(0, store.count(harness.shard(), LookupQuery.at(new Area.Everywhere()), all()),
                "the segment rolled back");
        assertEquals(0, leases("failed"), "and so did the work alongside");

        assertEquals(1, store.writeImported(harness.shard(), survival, "survival", batch, Runnable::run,
                connection -> {
                    insertLease(connection, tables, "kept");
                    return null;
                }));
        assertEquals(1, store.count(harness.shard(), LookupQuery.at(new Area.Everywhere()), all()));
        assertEquals(1, leases("kept"));
        assertEquals(0, store.writeImported(harness.shard(), survival, "survival", List.of(), Runnable::run,
                connection -> {
                    insertLease(connection, tables, "empty");
                    return null;
                }), "an empty batch runs only the work alongside");
        assertEquals(1, leases("empty"));

        // A deadlock can abort a flag write after the blocks have already changed. Retry only the SQL.
        // MariaDB tells of a lost one with a code of its own and the state of every other error.
        Deque<SQLException> failures = new ArrayDeque<>(List.of(new SQLException("deadlock", "40001"),
                new SQLException("Record has changed since last read in table", "HY000", 1020)));
        SegmentRepository contested = new SegmentRepository() {

            @Override
            public void writeFlags(@NotNull Connection connection, @NotNull Sql sql, long segment,
                    int @NotNull [] ordinals) throws SQLException {
                super.writeFlags(connection, sql, segment, ordinals);
                if (!failures.isEmpty()) {
                    throw failures.pop();
                }
            }
        };
        EventStore other = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create(contested, 2));
        LookupQuery query = LookupQuery.at(new Area.Everywhere());
        write(survival, "survival", List.of(event(T0 + 1_000, "world", 1, 64, 1, STEVE, Action.BLOCK_BREAK,
                STONE, AIR, 0, null)));
        List<Long> ids = find(query).stream().map(StoredEvent::id).toList();
        assertEquals(2, other.setRolledBack(harness.shard(), ids, true));
        assertEquals(2, find(query.withRollbackState(RollbackState.ROLLED_BACK)).size());

        failures.add(new SQLException("Lock wait timeout exceeded; try restarting transaction", "HY000", 1205));
        assertThrows(SQLException.class, () -> other.setRolledBack(harness.shard(), ids, false));
        assertEquals(2, find(query.withRollbackState(RollbackState.ROLLED_BACK)).size(), "waited for once, not again");
    }

    private static void insertLease(Connection connection, Tables tables, String name) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO " + tables.lease() + " VALUES ('" + name + "', 'test', 0)");
        }
    }

    private long leases(String name) throws SQLException {
        return harness.database().read(connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM "
                            + harness.database().tables().lease() + " WHERE name = '" + name + "'")) {
                rows.next();
                return rows.getLong(1);
            }
        });
    }

    private int write(ServerNode node, String scope, List<PendingEvent> events) throws SQLException {
        return writeAs(harness.shard(), node, scope, events);
    }

    private int writeAs(Shard shard, ServerNode node, String scope, List<PendingEvent> events) throws SQLException {
        return store.write(shard, node, scope, events);
    }

    private List<StoredEvent> find(LookupQuery query) throws SQLException {
        return store.find(harness.shard(), query, all(), 0, 1000, true);
    }

    private static ShardScope all() {
        return new ShardScope.All();
    }

    private static LookupQuery withActors(LookupQuery query, Set<String> actors) {
        return new LookupQuery(new ServerScope.Local(), query.area(), query.time(), actors, Set.of(), Set.of(),
                Set.of(), Set.of(), RollbackState.ANY);
    }

    private static LookupQuery withTypes(LookupQuery query, Set<String> types) {
        return new LookupQuery(new ServerScope.Local(), query.area(), query.time(), Set.of(), Set.of(), Set.of(),
                types, Set.of(), RollbackState.ANY);
    }

    private PendingEvent event(long millis, String world, int x, int y, int z, Actor actor, Action action,
            String subject, String secondary, int amount, byte[] data) {
        return new PendingEvent(EventIds.stamp(millis, sequence.getAndIncrement() & EventIds.MAX_SEQUENCE), world,
                BlockPositions.pack(x, y, z), actor, action, subject, secondary, amount, data);
    }
}
