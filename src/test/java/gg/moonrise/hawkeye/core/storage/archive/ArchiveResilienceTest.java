package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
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
