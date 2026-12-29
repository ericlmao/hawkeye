package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.migration.DataMigrationRepository;
import gg.moonrise.hawkeye.core.sql.Schema;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.entity.storage.MigrationProgress;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Writing the victims of older player kills into the hot table and the archive, on SQLite. */
public class KillVictimMigrationTest {

    private static final long T0 = 1_767_225_600_000L;
    private static final ShardScope ALL = new ShardScope.All();
    private static final ArchiveSettings SEGMENTS_OF_30 = new ArchiveSettings().withPacking(30, 60, 1);
    private static final Actor LAVA = Actor.source("lava");
    private static final Actor KILLER = Actor.player(new UUID(0, 99), "Killer");
    private static final LookupQuery KILLS = LookupQuery.at(new Area.Everywhere()).withActions(
            Set.of(Action.ENTITY_KILL));

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private EventStore store;
    private Archive archive;
    private ServerNode node;
    private final DataMigrationRepository migrations = new DataMigrationRepository();
    private final List<PendingEvent> events = new ArrayList<>();
    private final Map<Integer, Actor> victims = new HashMap<>();
    private int sequence;

    @BeforeEach
    public void setUp() throws SQLException {
        harness = SqliteHarness.open(folder.resolve("db"));
        archive = Archives.create();
        store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), archive);
        node = harness.register("survival", "survival");
    }

    @AfterEach
    public void tearDown() {
        harness.close();
    }

    @Test
    public void aFreshDatabaseHasTheMigrationPendingAndFinishesAtOnce() throws SQLException {
        assertEquals(new MigrationProgress(MigrationProgress.Phase.HOT, 0, 0), progress());

        KillVictimMigration.Step step = migration().run(harness.shard(), Long.MAX_VALUE);

        assertEquals(new KillVictimMigration.Step(true, 0), step);
        assertTrue(progress().done());
    }

    @Test
    public void archivedAndHotKillsGetTheirVictims() throws SQLException {
        // 20 deaths (a snapshot, a kill and a break each), packed into segments of 30 so no death is split; then
        // two more deaths and a kill nobody's death explains, which stay hot.
        for (int i = 0; i < 20; i++) {
            death(i, T0 + i * 10_000L);
        }
        while (archive.compact(harness.shard(), SEGMENTS_OF_30, T0 + 86_400_000L) > 0) {
            // Pack everything settled.
        }
        long segments = archive.totals(harness.shard()).segments();
        assertTrue(segments >= 2, "segments: " + segments);
        long late = T0 + 90_000_000L;
        death(100, late);
        death(101, late + 10_000);
        // A kill whose victim is unknown: imported history, or death snapshots turned off.
        write(new PendingEvent(EventIds.stamp(late + 20_000, sequence++), "world", BlockPositions.pack(5, 64, 5), LAVA,
                Action.ENTITY_KILL, KillVictimMigration.PLAYER, null, 0, null));
        // A kill of today, which says who died and with what health.
        long today = late + 30_000;
        death(102, today);
        PendingEvent nameless = events.remove(events.size() - 2);
        write(new PendingEvent(nameless.stamp(), "world", nameless.position(), nameless.actor(), Action.ENTITY_KILL,
                KillVictimMigration.PLAYER, null, 0, PayloadCodec.encode(new Payload.EntityInfo(
                        victims.get(102).uuid().orElseThrow(), victims.get(102).name(), 20))));
        store.write(harness.shard(), node, "survival", events);
        assertEquals(23, unnamed().size());

        KillVictimMigration.Step step = migration().run(harness.shard(), Long.MAX_VALUE);

        assertEquals(new KillVictimMigration.Step(true, 22), step);
        assertEquals(1, unnamed().size());
        for (StoredEvent kill : kills()) {
            if (kill.data() != null) {
                Payload.EntityInfo info = (Payload.EntityInfo) kill.payload().orElseThrow();
                assertEquals(victims.get(kill.x()), Actor.player(info.uuid(), info.name()), "kill at " + kill.x());
                assertEquals(kill.x() == 102 ? 20 : 0, info.maxHealth(), "only older kills are written");
            }
        }
        assertEquals(segments, archive.totals(harness.shard()).segments(), "each segment replaced by one");
        assertEquals(70, archive.totals(harness.shard()).events() + hotCount(), "no event lost or added");
        assertEquals(new KillVictimMigration.Step(true, 0), migration().run(harness.shard(), Long.MAX_VALUE));

        // The killer still finds their kills (odd x) through the index of the rewritten segments.
        LookupQuery byKiller = new LookupQuery(KILLS.servers(), KILLS.area(), KILLS.time(), Set.of(KILLER.name()),
                Set.of(), Set.of(Action.ENTITY_KILL), Set.of(), Set.of(), KILLS.rollbackState());
        List<StoredEvent> found = store.find(harness.shard(), byKiller, ALL, 0, 100, true);
        assertEquals(11, found.size());
        assertTrue(found.stream().allMatch(kill -> kill.payload().orElseThrow() instanceof Payload.EntityInfo));
    }

    @Test
    public void aRunStopsWhenItsTimeIsUpAndResumes() throws SQLException {
        for (int i = 0; i < 20; i++) {
            death(i, T0 + i * 10_000L);
        }
        while (archive.compact(harness.shard(), SEGMENTS_OF_30, T0 + 86_400_000L) > 0) {
            // Pack everything settled.
        }
        // A clock that is always past the deadline: the hot table is done, no segment is started.
        KillVictimMigration stopped = new KillVictimMigration(archive, new EventRepository(), new SegmentRepository(),
                migrations, Clock.fixed(Instant.ofEpochMilli(10), ZoneOffset.UTC));

        assertFalse(stopped.run(harness.shard(), 5).done());
        assertEquals(MigrationProgress.Phase.SEGMENTS, progress().phase());
        assertEquals(20, unnamed().size());

        // The time is up after the first of the two segments, which are listed together: the next run starts behind it.
        AtomicLong time = new AtomicLong();
        InstantSource ticking = () -> Instant.ofEpochMilli(time.incrementAndGet());
        KillVictimMigration slow = new KillVictimMigration(archive, new EventRepository(), new SegmentRepository(),
                migrations, ticking.withZone(ZoneOffset.UTC));
        assertEquals(new KillVictimMigration.Step(false, 10), slow.run(harness.shard(), 3));
        assertEquals(2, progress().nextSegment());
        assertEquals(10, unnamed().size());

        assertEquals(new KillVictimMigration.Step(true, 10), migration().run(harness.shard(), Long.MAX_VALUE));
        assertTrue(unnamed().isEmpty());
    }

    @Test
    public void aSegmentThatARollbackChangesAfterItWasListedIsWhereTheNextRunGoesOn() throws SQLException {
        for (int i = 0; i < 20; i++) {
            death(i, T0 + i * 10_000L);
        }
        while (archive.compact(harness.shard(), SEGMENTS_OF_30, T0 + 86_400_000L) > 0) {
            // Pack everything settled.
        }
        StoredEvent rolledBack = kills().stream().filter(kill -> kill.x() == 15).findFirst().orElseThrow();
        SegmentRepository changing = new SegmentRepository() {
            @Override
            public List<SegmentRow> byIdBetween(Connection connection, Sql sql, long fromId, long toId, int limit)
                    throws SQLException {
                List<SegmentRow> listed = super.byIdBetween(connection, sql, fromId, toId, limit);
                assertEquals(List.of(1L, 2L), listed.stream().map(SegmentRow::id).toList());
                store.setRolledBack(harness.shard(), List.of(rolledBack.id()), true);
                return listed;
            }
        };
        KillVictimMigration disturbed = new KillVictimMigration(archive, new EventRepository(), changing, migrations,
                Clock.systemUTC());

        assertEquals(new KillVictimMigration.Step(false, 10), disturbed.run(harness.shard(), Long.MAX_VALUE));
        assertEquals(2, progress().nextSegment(), "behind the first segment, not behind the changed one");
        assertEquals(10, unnamed().size());

        assertEquals(new KillVictimMigration.Step(true, 10), migration().run(harness.shard(), Long.MAX_VALUE));
        assertTrue(unnamed().isEmpty());
        assertEquals(List.of(15), kills().stream().filter(StoredEvent::rolledBack).map(StoredEvent::x).toList());
    }

    @Test
    public void aSegmentWithoutADeathIsNotRead() throws SQLException {
        // Imported kills have no snapshot next to them. The body is damaged, so reading it would end the run.
        store.writeArchived(harness.shard(), node, "survival", List.of(new PendingEvent(EventIds.stamp(T0, 0), "world",
                BlockPositions.pack(1, 64, 0), LAVA, Action.ENTITY_KILL, KillVictimMigration.PLAYER, null, 0, null)),
                Archive.CALLING_THREAD);
        harness.database().transaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                return statement.executeUpdate("UPDATE " + harness.database().tables().segment() + " SET body = x'00'");
            }
        });

        assertEquals(new KillVictimMigration.Step(true, 0), migration().run(harness.shard(), Long.MAX_VALUE));
    }

    @Test
    public void pairingTakesThePlayersDeathAtTheSameBlockWithinASecond() {
        KillVictimMigration.Codes codes = new KillVictimMigration.Codes(Action.ENTITY_KILL.code(),
                Action.SNAPSHOT_DEATH.code(), 7);
        Actor alex = Actor.player(new UUID(0, 1), "Alex");
        Map<Integer, Actor> actors = Map.of(1, alex, 2, LAVA);
        long here = BlockPositions.pack(1, 64, 1);
        EventRow kill = row(1, T0, here, 3, codes.kill(), 7, null);
        EventRow named = row(2, T0, here, 3, codes.kill(), 7, new byte[] {1});
        EventRow otherType = row(3, T0, here, 3, codes.kill(), 8, null);
        EventRow tooLate = row(4, T0 + 1_500, here, 1, codes.death(), 0, null);
        EventRow notAPlayer = row(5, T0, here, 2, codes.death(), 0, null);
        EventRow elsewhere = row(6, T0, BlockPositions.pack(2, 64, 1), 1, codes.death(), 0, null);

        assertTrue(KillVictimMigration.victims(List.of(kill, named, otherType, tooLate, notAPlayer, elsewhere), codes,
                ids -> actors).isEmpty());

        EventRow death = row(7, T0 + 400, here, 1, codes.death(), 0, null);
        Map<Long, byte[]> data = KillVictimMigration.victims(List.of(kill, named, otherType, death), codes,
                ids -> actors);
        assertEquals(Set.of(kill.id()), data.keySet());
        assertEquals(new Payload.EntityInfo(alex.uuid().orElseThrow(), "Alex", 0),
                PayloadCodec.decode(data.get(kill.id())));
    }

    /** A player dying by lava at x, y 64, z 0: the snapshot, then the kill, at the same moment. */
    private void death(int x, long millis) {
        Actor victim = Actor.player(new UUID(1, x), "victim" + x);
        victims.put(x, victim);
        long position = BlockPositions.pack(x, 64, 0);
        events.add(new PendingEvent(EventIds.stamp(millis, sequence++), "world", position, victim,
                Action.SNAPSHOT_DEATH, "", null, 0, PayloadCodec.encode(new Payload.Snapshot("", List.of()))));
        events.add(new PendingEvent(EventIds.stamp(millis, sequence++), "world", position, x % 2 == 0 ? LAVA : KILLER,
                Action.ENTITY_KILL, KillVictimMigration.PLAYER, null, 0, null));
        // Something else at the moment, so segments hold more than deaths.
        events.add(new PendingEvent(EventIds.stamp(millis, sequence++), "world", position, victim, Action.BLOCK_BREAK,
                "minecraft:stone", "minecraft:air", 0, null));
        if (events.size() >= 30) {
            flushEvents();
        }
    }

    private void write(PendingEvent event) {
        events.add(event);
    }

    private void flushEvents() {
        try {
            store.write(harness.shard(), node, "survival", List.copyOf(events));
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        events.clear();
    }

    private List<StoredEvent> kills() throws SQLException {
        return store.find(harness.shard(), KILLS, ALL, 0, 1_000, true);
    }

    private List<StoredEvent> unnamed() throws SQLException {
        return kills().stream().filter(kill -> kill.data() == null).toList();
    }

    private long hotCount() throws SQLException {
        return harness.database().read(connection -> new EventRepository().count(connection,
                harness.database().sql(), EventFilter.everything(0, Long.MAX_VALUE)));
    }

    private MigrationProgress progress() throws SQLException {
        return harness.database().read(connection -> migrations.find(connection, harness.database().sql(),
                Schema.KILL_VICTIMS)).orElseThrow();
    }

    private KillVictimMigration migration() {
        return new KillVictimMigration(archive, new EventRepository(), new SegmentRepository(), migrations,
                Clock.systemUTC());
    }

    private static EventRow row(long sequence, long millis, long position, int actor, int action, int subject,
            byte[] data) {
        return new EventRow(EventIds.compose(millis, 1, (int) sequence), 1, position, actor, action, subject, 0, 0, 0,
                data);
    }
}
