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
import gg.moonrise.hawkeye.core.storage.segment.FormatTwoSegments;
import gg.moonrise.hawkeye.core.storage.segment.PackedSegment;
import gg.moonrise.hawkeye.core.storage.segment.SegmentHeader;
import gg.moonrise.hawkeye.core.storage.segment.Segments;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A database whose archive holds segments of both formats, as one does after an upgrade: format 2 segments of
 * earlier builds (rewritten here with the format 2 writer kept for tests) next to format 3 ones. Lookups, counts,
 * rollback flags and a purge that rewrites a format 2 segment answer as a hot-only copy of the same events does.
 */
public class MixedFormatArchiveTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;
    private static final long STEP = 7_000;
    private static final int EVENTS = 3_000;
    private static final ShardScope ALL = new ShardScope.All();

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private SqliteHarness reference;

    @AfterEach
    public void tearDown() {
        harness.close();
        reference.close();
    }

    @Test
    public void segmentsOfBothFormatsAnswerLikeTheHotTable() throws SQLException {
        harness = SqliteHarness.open(folder.resolve("archived"));
        reference = SqliteHarness.open(folder.resolve("reference"));
        ServerNode node = harness.register("survival", "survival");
        ServerNode referenceNode = reference.register("survival", "survival");
        EventStore referenceStore = store(Archives.create());
        List<PendingEvent> events = events(new Random(8));
        referenceStore.write(reference.shard(), referenceNode, "survival", events);
        store(Archives.create()).write(harness.shard(), node, "survival", events);
        Archive packer = Archives.create();
        long settled = T0 + (EVENTS - 400) * STEP;
        while (packer.compact(harness.shard(), new ArchiveSettings().withPacking(500, 60, 1), settled) > 0) {
            // pack every settled event, 500 a segment; the newest stay hot
        }
        List<Integer> formats = rewriteEverySecondAsFormatTwo();
        assertTrue(formats.size() >= 5, formats.size() + " segments");
        for (int i = 0; i < formats.size(); i++) {
            assertEquals(i % 2 == 0 ? SegmentHeader.FORMAT_2 : SegmentHeader.VERSION, formats.get(i), "segment " + i);
        }

        EventStore store = store(Archives.create());
        List<LookupQuery> queries = queries(events);
        assertSame(referenceStore, store, queries, "mixed formats");
        List<String> all = describe(referenceStore.find(reference.shard(), queries.getFirst(), ALL, 0, 10_000, true));
        assertEquals(all, describe(store.find(harness.shard(), queries.getFirst(), ALL, 0, 10_000, true)),
                "every column of every event, payloads included, reads the same from both formats");

        // Roll back a box spanning segments of both formats, then half of it again, in both copies.
        LookupQuery box = queries.get(2);
        List<Long> ids = referenceStore.find(reference.shard(), box, ALL, 0, 10_000, false).stream()
                .map(StoredEvent::id).toList();
        assertTrue(ids.size() > 100, ids.size() + " events in the box");
        assertEquals(ids.size(), store.setRolledBack(harness.shard(), ids, true));
        referenceStore.setRolledBack(reference.shard(), ids, true);
        store.setRolledBack(harness.shard(), ids.subList(0, ids.size() / 3), false);
        referenceStore.setRolledBack(reference.shard(), ids.subList(0, ids.size() / 3), false);
        assertSame(referenceStore, store, queries, "rolled back");

        // A purge deletes the two oldest segments and rewrites the third (format 2), which straddles its bound, as
        // format 3 with its flags.
        long bound = T0 + 1_200 * STEP;
        int purged = 0;
        int batch;
        while ((batch = store.purgeBatch(harness.shard(), bound, List.of(), 100)) > 0) {
            purged += batch;
        }
        int referencePurged = 0;
        while ((batch = referenceStore.purgeBatch(reference.shard(), bound, List.of(), 100)) > 0) {
            referencePurged += batch;
        }
        assertEquals(referencePurged, purged);
        List<Integer> after = formats();
        assertEquals(formats.size() - 2, after.size());
        assertEquals(formats.subList(3, formats.size()), after.subList(0, after.size() - 1), "untouched segments");
        assertEquals(SegmentHeader.VERSION, after.getLast(), "the straddling format 2 segment was rewritten");
        assertSame(referenceStore, store(Archives.create()), queries, "purged");
    }

    /** Re-encodes every second segment (by id) as format 2, keeping its rows, units and flags. */
    private List<Integer> rewriteEverySecondAsFormatTwo() throws SQLException {
        harness.database().transaction(connection -> {
            List<Long> ids = new ArrayList<>();
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT id FROM " + harness.database().tables().segment()
                            + " ORDER BY id")) {
                while (rows.next()) {
                    ids.add(rows.getLong(1));
                }
            }
            for (int i = 0; i < ids.size(); i += 2) {
                long id = ids.get(i);
                byte[] header;
                byte[] body;
                try (PreparedStatement select = connection.prepareStatement("SELECT header, body FROM "
                        + harness.database().tables().segment() + " WHERE id = ?")) {
                    select.setLong(1, id);
                    try (ResultSet rows = select.executeQuery()) {
                        rows.next();
                        header = rows.getBytes(1);
                        body = rows.getBytes(2);
                    }
                }
                SegmentHeader parsed = SegmentHeader.parse(header);
                List<EventRow> decoded = Segments.decode(parsed, body, new int[0]);
                PackedSegment old = FormatTwoSegments.encode(decoded, parsed.worlds());
                assertEquals(SegmentHeader.FORMAT_2, old.header()[0]);
                try (PreparedStatement update = connection.prepareStatement("UPDATE "
                        + harness.database().tables().segment() + " SET header = ?, body = ? WHERE id = ?")) {
                    update.setBytes(1, old.header());
                    update.setBytes(2, old.body());
                    update.setLong(3, id);
                    assertEquals(1, update.executeUpdate());
                }
            }
            return null;
        });
        return formats();
    }

    /** The format version of every segment, by id. */
    private List<Integer> formats() throws SQLException {
        return harness.database().read(connection -> {
            List<Integer> out = new ArrayList<>();
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT header FROM "
                            + harness.database().tables().segment() + " ORDER BY id")) {
                while (rows.next()) {
                    out.add(SegmentHeader.parse(rows.getBytes(1)).version());
                }
            }
            return out;
        });
    }

    private void assertSame(EventStore referenceStore, EventStore store, List<LookupQuery> queries, String label)
            throws SQLException {
        List<LookupQuery> all = new ArrayList<>(queries);
        queries.forEach(query -> all.add(query.withRollbackState(RollbackState.ROLLED_BACK)));
        for (int i = 0; i < all.size(); i++) {
            LookupQuery query = all.get(i);
            List<Long> expected = pages(referenceStore, reference, query, true);
            assertEquals(expected, pages(store, harness, query, true), label + ": newest-first pages of query " + i);
            assertEquals(expected.reversed(), pages(store, harness, query, false),
                    label + ": oldest-first pages of query " + i);
            assertEquals(expected.size(), store.count(harness.shard(), query, ALL), label + ": count of query " + i);
        }
    }

    private EventStore store(Archive archive) {
        return new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), archive);
    }

    private static List<LookupQuery> queries(List<PendingEvent> events) {
        PendingEvent sample = events.stream().filter(event -> event.action() == Action.BLOCK_BREAK).skip(30)
                .findFirst().orElseThrow();
        List<LookupQuery> queries = new ArrayList<>();
        queries.add(LookupQuery.at(new Area.Everywhere()));
        queries.add(LookupQuery.at(new Area.Block(sample.world(), BlockPositions.x(sample.position()),
                BlockPositions.y(sample.position()), BlockPositions.z(sample.position()))));
        queries.add(query(new Area.Box("world", -12, 60, -12, 12, 66, 12), Set.of(), Set.of(), Set.of()));
        queries.add(query(new Area.Everywhere(), Set.of("player2"), Set.of(), Set.of()));
        queries.add(query(new Area.Everywhere(), Set.of(), Set.of(Action.CHAT), Set.of()));
        queries.add(query(new Area.World("nether"), Set.of(), Set.of(Action.CONTAINER_DEPOSIT),
                Set.of("minecraft:diamond")));
        queries.add(query(new Area.Everywhere(), Set.of("player1"), Set.of(Action.BLOCK_PLACE),
                Set.of("minecraft:stone")).withTime(new TimeWindow(T0 + 400 * STEP, T0 + 2_000 * STEP)));
        return queries;
    }

    private static LookupQuery query(Area area, Set<String> actorNames, Set<Action> actions, Set<String> types) {
        return new LookupQuery(new ServerScope.Local(), area, TimeWindow.ALL, actorNames, Set.of(), actions, types,
                Set.of(), RollbackState.ANY);
    }

    /**
     * Events at a few busy blocks (repeated places and tuples: position runs and tuple tables) and scattered
     * ones, chat, deposits with amounts above one, and payloads of several kinds.
     */
    private static List<PendingEvent> events(Random random) {
        List<Actor> actors = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            actors.add(Actor.player(new UUID(0, i + 1), "player" + i));
        }
        long[] hoppers = new long[8];
        for (int i = 0; i < hoppers.length; i++) {
            hoppers[i] = BlockPositions.pack(random.nextInt(24) - 12, 60 + random.nextInt(6), random.nextInt(24) - 12);
        }
        List<PendingEvent> events = new ArrayList<>(EVENTS);
        for (int i = 0; i < EVENTS; i++) {
            long stamp = EventIds.stamp(T0 + i * STEP, 0);
            Actor actor = actors.get(random.nextInt(actors.size()));
            int roll = random.nextInt(10);
            if (roll == 0) {
                events.add(new PendingEvent(stamp, "world", BlockPositions.pack(random.nextInt(9), 64, 0), actor,
                        Action.CHAT, "", null, 0, ("hello " + random.nextInt(5)).getBytes()));
            } else if (roll < 4) {
                events.add(new PendingEvent(stamp, "nether", hoppers[random.nextInt(3)], actors.getFirst(),
                        Action.CONTAINER_DEPOSIT, "minecraft:diamond", null, random.nextInt(3) == 0 ? 1 + random
                        .nextInt(64) : 1, random.nextInt(4) == 0 ? new byte[] {3, 10, 0, (byte) random.nextInt(4)}
                        : null));
            } else {
                long position = random.nextInt(8) == 0
                        ? BlockPositions.pack(1_000 + random.nextInt(600), 60 + random.nextInt(10), random.nextInt(600))
                        : hoppers[random.nextInt(hoppers.length)];
                Action action = random.nextBoolean() ? Action.BLOCK_PLACE : Action.BLOCK_BREAK;
                events.add(new PendingEvent(stamp, random.nextInt(3) == 0 ? "nether" : "world", position, actor,
                        action, random.nextBoolean() ? "minecraft:stone" : "minecraft:oak_log[axis=y]",
                        "minecraft:air", 0, random.nextInt(30) == 0 ? new byte[] {5, 10, (byte) random.nextInt()}
                        : null));
            }
        }
        return events;
    }

    /** Every id the query returns, read page by page with a keyset cursor. */
    private static List<Long> pages(EventStore eventStore, SqliteHarness on, LookupQuery query, boolean newestFirst)
            throws SQLException {
        List<Long> ids = new ArrayList<>();
        long cursor = 0;
        while (true) {
            List<StoredEvent> page = eventStore.find(on.shard(), query, ALL, cursor, 41, newestFirst);
            page.forEach(event -> ids.add(event.id()));
            if (page.size() < 41) {
                return ids;
            }
            cursor = page.getLast().id();
        }
    }

    private static List<String> describe(List<StoredEvent> found) {
        return found.stream().map(event -> event.id() + " " + event.world() + " " + event.position() + " "
                + event.actor() + " " + event.action() + " " + event.subject() + " " + event.secondary() + " "
                + event.amount() + " " + event.rolledBack() + " " + Arrays.toString(event.data())).toList();
    }
}
