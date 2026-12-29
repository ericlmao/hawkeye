package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.index.PlaceIndex;
import gg.moonrise.hawkeye.core.storage.segment.PackedSegment;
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
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Archiving degrades instead of stalling: a payload budget per pass, and rows that cannot be encoded stay hot. */
public class ArchiveResilienceTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;
    private static final long STEP = 7_000;
    private static final int EVENTS = 300;
    private static final ShardScope ALL = new ShardScope.All();
    /** Segments of 16,384 events, settled after 60 s, short segments after 24 h. */
    private static final ArchiveSettings SETTINGS = new ArchiveSettings().withPacking(16_384, 60, 24);

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private EventStore store;
    private Archive archive;
    private List<Long> ids;

    @BeforeEach
    public void setUp() throws SQLException {
        harness = SqliteHarness.open(folder);
        archive = Archives.create();
        store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), archive);
        ServerNode node = harness.register("survival", "survival");
        Random random = new Random(9);
        List<PendingEvent> events = new ArrayList<>();
        for (int i = 0; i < EVENTS; i++) {
            byte[] data = new byte[1_000];
            random.nextBytes(data);
            data[0] = 2;
            events.add(new PendingEvent(EventIds.stamp(T0 + i * STEP, 0), "world",
                    BlockPositions.pack(random.nextInt(32), 64, random.nextInt(32)),
                    Actor.player(new UUID(0, 1 + random.nextInt(3)), "player"), Action.BLOCK_BREAK, "minecraft:chest",
                    "minecraft:air", 0, data));
        }
        store.write(harness.shard(), node, "survival", events);
        ids = everything().stream().map(StoredEvent::id).sorted().toList();
        assertEquals(EVENTS, ids.size());
    }

    @AfterEach
    public void tearDown() {
        harness.close();
    }

    @Test
    public void aPayloadBudgetPacksSeveralSmallerSegmentsEvenForAYoungBatch() throws SQLException {
        archive.tune(50_000);
        // Settled but young: without the budget nothing would be packed before after-hours (fewer than 16,384).
        long now = T0 + EVENTS * STEP + 120_000;
        int packed = runUntilIdle(now);

        assertEquals(EVENTS, packed);
        assertTrue(archive.totals(harness.shard()).segments() >= 6, "about 50 rows of 1 KB per segment: "
                + archive.totals(harness.shard()).segments());
        assertEquals(0, hotRows());
        assertEquals(ids, everything().stream().map(StoredEvent::id).sorted().toList(), "every event is still found");
    }

    @Test
    public void aRowThatCannotBeEncodedStaysHotWhileItsNeighboursAreArchived() throws SQLException {
        long poisoned = ids.get(EVENTS / 2);
        harness.database().read(connection -> {
            try (PreparedStatement statement = connection.prepareStatement("UPDATE "
                    + harness.database().tables().event() + " SET amount = -5 WHERE id = ?")) {
                statement.setLong(1, poisoned);
                return statement.executeUpdate();
            }
        });
        long old = T0 + EVENTS * STEP + 25 * 3_600_000L;

        int packed = runUntilIdle(old);

        assertEquals(EVENTS - 1, packed, "both sides of the row are archived");
        assertEquals(1, hotRows());
        assertEquals(poisoned, (long) harness.database().<Long>read(connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT id FROM " + harness.database().tables().event())) {
                rows.next();
                return rows.getLong(1);
            }
        }));
        assertEquals(ids, everything().stream().map(StoredEvent::id).sorted().toList(), "lookups return every row");
        assertEquals(0, archive.compact(harness.shard(), SETTINGS, old), "a pass over only the skipped row packs nothing");
    }

    @Test
    public void anOversizedPayloadIsLeftBehindAndTheRestIsPackedUnderTheBudget() throws SQLException {
        // A budget below one payload: every row is a pass of its own, as a 64 MiB payload would be at the real limit.
        archive.tune(10);
        // Twelve rows prove the point; a pass per row over all 300 would only take longer.
        List<Long> kept = ids.subList(0, 12);
        harness.database().read(connection -> {
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM "
                    + harness.database().tables().event() + " WHERE id > ?")) {
                statement.setLong(1, kept.getLast());
                return statement.executeUpdate();
            }
        });
        long old = T0 + EVENTS * STEP + 25 * 3_600_000L;

        assertEquals(kept.size(), runUntilIdle(old), "one row per pass, never a frame above the budget");
        assertEquals(kept.size(), archive.totals(harness.shard()).segments(), "a segment per row");
        assertEquals(0, hotRows());
        assertEquals(kept, everything().stream().map(StoredEvent::id).sorted().toList());
    }

    /**
     * MySQL and MariaDB end the connection when a statement is above their limit. The pass used to fail there, and
     * every later one with the same events. This is SQLite with a limit such a server could have.
     */
    @Test
    public void aSegmentAboveTheServersLimitIsPackedAsSeveralAndASingleEventAboveItStaysHot() throws SQLException {
        long limit = 60_000;
        List<Long> sizes = new ArrayList<>();
        Archive limited = Archives.create(new SegmentRepository() {
            @Override
            public long maxStatementBytes(@NotNull Connection connection, @NotNull Sql sql) {
                return limit;
            }

            @Override
            public long insert(@NotNull Connection connection, @NotNull Sql sql, @NotNull PackedSegment segment)
                    throws SQLException {
                sizes.add(statementBytes(segment));
                return super.insert(connection, sql, segment);
            }
        }, PlaceIndex.BUSY_SEGMENTS);
        long oversized = ids.get(200);
        byte[] large = new byte[70_000];
        new Random(4).nextBytes(large);
        harness.database().read(connection -> new EventRepository().setData(connection, harness.database().sql(),
                Map.of(oversized, large)));
        archive = limited;
        long old = T0 + EVENTS * STEP + 25 * 3_600_000L;
        harness.borrowed();

        assertEquals(EVENTS - 1, runUntilIdle(old), "both sides of the large event are archived");
        int borrowed = harness.borrowed();

        assertTrue(sizes.stream().allMatch(size -> size <= limit), sizes.toString());
        assertTrue(sizes.size() >= 6 && sizes.size() <= 24, "300 KB in segments of " + sizes);
        // A pass borrows five times, and once more for each further try: the first one and those at the large event.
        assertTrue(borrowed <= sizes.size() * 5 + 20, borrowed + " for " + sizes.size() + " segments");
        assertEquals(1, hotRows());
        List<StoredEvent> all = everything();
        assertEquals(ids, all.stream().map(StoredEvent::id).sorted().toList());
        assertArrayEquals(large, all.stream().filter(event -> event.id() == oversized).findFirst().orElseThrow()
                .data());
    }

    /**
     * Encoding is most of a pass, and an attempt that is too large is thrown away. So after one the passes read less,
     * and they read more again only when that much would fit: not because the half that was stored in the end is small.
     */
    @Test
    public void aSegmentThatWasTooLargeIsNotTriedAgainInEveryPass() throws SQLException {
        List<Integer> sizes = new ArrayList<>();
        archive = Archives.create(new SegmentRepository() {
            @Override
            public long maxStatementBytes(@NotNull Connection connection, @NotNull Sql sql) {
                return 56_000;
            }

            @Override
            public long insert(@NotNull Connection connection, @NotNull Sql sql, @NotNull PackedSegment segment)
                    throws SQLException {
                sizes.add(segment.events());
                return super.insert(connection, sql, segment);
            }
        }, PlaceIndex.BUSY_SEGMENTS);
        archive.tune(100_000);
        // The payloads of 1 KB of the others are random: 50 of them are too large for a segment, 25 are not.
        Map<Long, byte[]> compressible = new HashMap<>();
        ids.subList(0, 50).forEach(id -> compressible.put(id, new byte[1_000]));
        ids.subList(200, EVENTS).forEach(id -> compressible.put(id, new byte[1_000]));
        harness.database().read(connection -> new EventRepository().setData(connection, harness.database().sql(),
                compressible));
        harness.borrowed();

        assertEquals(EVENTS, runUntilIdle(T0 + EVENTS * STEP + 25 * 3_600_000L));

        assertEquals(List.of(50, 25, 25, 25, 25, 25, 25, 25, 50, 25), sizes);
        // A pass borrows five times, the one that finds nothing once, and one more time for each further attempt.
        assertEquals(sizes.size() * 5 + 1 + 2, harness.borrowed(), "100 events were tried once, and 50 once");
        assertEquals(ids, everything().stream().map(StoredEvent::id).sorted().toList());
    }

    @Test
    public void anImportAboveTheServersLimitIsStoredAsSeveralSegmentsOrNotAtAll() throws SQLException {
        archive = Archives.create(new SegmentRepository() {
            @Override
            public long maxStatementBytes(@NotNull Connection connection, @NotNull Sql sql) {
                return 60_000;
            }
        }, PlaceIndex.BUSY_SEGMENTS);
        store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), archive);
        ServerNode node = harness.register("import", "survival");
        Random random = new Random(5);
        List<PendingEvent> events = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            byte[] data = new byte[i == 199 ? 70_000 : 1_000];
            random.nextBytes(data);
            events.add(new PendingEvent(EventIds.stamp(T0 - i * STEP, 0), "world", BlockPositions.pack(i, 64, 0),
                    Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:chest", "minecraft:air", 0, data));
        }

        List<String> alongside = new ArrayList<>();
        SQLException failure = assertThrows(SQLException.class, () -> store.writeImported(harness.shard(), node,
                "survival", events, Runnable::run, connection -> alongside.add("too large")));
        long largest = EventIds.fromStamp(events.getLast().stamp(), node.node());
        assertTrue(failure.getMessage().contains("event " + largest) && failure.getMessage().contains("60000"),
                failure.getMessage());
        assertEquals(0, archive.totals(harness.shard()).segments());

        assertEquals(199, store.writeImported(harness.shard(), node, "survival", events.subList(0, 199),
                Runnable::run, connection -> alongside.add("stored")));
        assertEquals(List.of("stored"), alongside, "once, with all segments");
        assertEquals(199, archive.totals(harness.shard()).events());
        assertTrue(archive.totals(harness.shard()).segments() >= 4);
        List<StoredEvent> imported = everything().stream().filter(event -> event.server().equals("import"))
                .sorted(Comparator.comparingLong(StoredEvent::id).reversed()).toList();
        assertEquals(199, imported.size());
        for (int i = 0; i < 199; i++) {
            assertArrayEquals(events.get(i).data(), imported.get(i).data());
        }
    }

    /** Runs passes as the archiver does, until one packs nothing; fails if that never happens. */
    private int runUntilIdle(long now) throws SQLException {
        int total = 0;
        for (int pass = 0; pass < 10_000; pass++) {
            int moved = archive.compact(harness.shard(), SETTINGS, now);
            if (moved == 0) {
                return total;
            }
            total += moved;
        }
        throw new AssertionError("the passes did not end");
    }

    private List<StoredEvent> everything() throws SQLException {
        return store.find(harness.shard(), LookupQuery.at(new Area.Everywhere()), ALL, 0, 10_000, true);
    }

    private long hotRows() throws SQLException {
        return harness.database().read(connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM "
                            + harness.database().tables().event())) {
                rows.next();
                return rows.getLong(1);
            }
        });
    }
}
