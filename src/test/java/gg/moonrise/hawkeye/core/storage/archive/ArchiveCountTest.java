package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.repository.archive.CountingSegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.index.PlaceIndex;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.EventCount;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A count with a segment budget: exact while the budget covers every candidate segment, a lower bound
 * read from the newest segments when it does not, and never more segment bodies read than the budget.
 * 1,000 events in a line of blocks are packed 50 to a segment (20 segments, oldest first); a lone block
 * far away is touched in three of them.
 */
public class ArchiveCountTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;
    private static final long STEP = 7_000;
    private static final int EVENTS = 1_000;
    private static final int PER_SEGMENT = 50;
    private static final int SEGMENTS = EVENTS / PER_SEGMENT;
    private static final ShardScope ALL = new ShardScope.All();
    private static final LookupQuery EVERYWHERE = LookupQuery.at(new Area.Everywhere());
    /** Matches every event too, but only the rows tell. */
    private static final LookupQuery BREAKS = new LookupQuery(EVERYWHERE.servers(), EVERYWHERE.area(),
            EVERYWHERE.time(), Set.of(), Set.of(), Set.of(Action.BLOCK_BREAK), Set.of(), Set.of(), RollbackState.ANY);
    private static final LookupQuery LONE = LookupQuery.at(new Area.Block("world", 5_000, 64, 5_000));
    private static final Set<Integer> LONE_AT = Set.of(10, 500, 990);

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private CountingSegmentRepository segments;
    private EventStore store;
    private ServerNode node;

    @BeforeEach
    public void setUp() throws SQLException {
        harness = SqliteHarness.open(folder.resolve("archived"));
        freshReaders();
        node = harness.register("survival", "survival");
        Actor actor = Actor.player(new UUID(0, 1), "player");
        List<PendingEvent> events = new ArrayList<>();
        for (int i = 0; i < EVENTS; i++) {
            long position = LONE_AT.contains(i) ? BlockPositions.pack(5_000, 64, 5_000)
                    : BlockPositions.pack(i % 40, 64, 0);
            events.add(new PendingEvent(EventIds.stamp(T0 + i * STEP, 0), "world", position, actor,
                    Action.BLOCK_BREAK, "minecraft:stone", "minecraft:air", 0, null));
        }
        store.write(harness.shard(), node, "survival", events);
        Archive archive = Archives.create(new CountingSegmentRepository(), PlaceIndex.BUSY_SEGMENTS);
        ArchiveSettings settings = new ArchiveSettings().withPacking(PER_SEGMENT, 60, 1);
        while (archive.compact(harness.shard(), settings, T0 + EVENTS * STEP + 120_000) > 0) {
            // Pack everything.
        }
        assertEquals(SEGMENTS, archive.totals(harness.shard()).segments());
    }

    /** A new store over the same database, with empty caches and counters: what a separate test starts with. */
    private void freshReaders() {
        segments = new CountingSegmentRepository();
        store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create(segments, PlaceIndex.BUSY_SEGMENTS));
    }

    @AfterEach
    public void tearDown() {
        harness.close();
    }

    @Test
    public void aCountIsExactWithinTheBudgetAndALowerBoundBeyondIt() throws SQLException {
        long unbounded = store.count(harness.shard(), BREAKS, ALL);
        assertEquals(EVENTS, unbounded);
        segments.takeBodyReads();

        assertEquals(EventCount.of(unbounded), store.count(harness.shard(), BREAKS, ALL, SEGMENTS));
        assertEquals(EventCount.of(unbounded), store.count(harness.shard(), BREAKS, ALL, 64));

        // beyond the budget the newest segments give a lower bound
        freshReaders();
        EventCount count = store.count(harness.shard(), BREAKS, ALL, 5);

        assertFalse(count.exact());
        assertEquals(EventCount.atLeast(5L * PER_SEGMENT), count, "the five newest segments' events");
        Set<Long> read = new HashSet<>(segments.takeBodyReads());
        assertEquals(5, read.size(), "no more segment bodies than the budget: " + read);
        Set<Long> newest = new HashSet<>(newestSegments(5));
        assertEquals(newest, read, "the newest segments are the ones counted");

        // segments whose headers rule them out cost no budget
        freshReaders();
        assertEquals(EventCount.of(3), store.count(harness.shard(), LONE, ALL, 3));
        assertEquals(3, new HashSet<>(segments.takeBodyReads()).size());

        assertEquals(EventCount.atLeast(2), store.count(harness.shard(), LONE, ALL, 2));
        assertTrue(new HashSet<>(segments.takeBodyReads()).size() <= 2);
        assertEquals(EventCount.atLeast(0), store.count(harness.shard(), LONE, ALL, 0));
        assertEquals(List.of(), segments.takeBodyReads());
    }

    @Test
    public void segmentsAFilterCoversAreCountedFromTheirHeaders() throws SQLException {
        List<Long> newest = store.find(harness.shard(), EVERYWHERE, ALL, 0, 3, true).stream().map(StoredEvent::id)
                .toList();
        segments.takeBodyReads();
        assertEquals(3, store.setRolledBack(harness.shard().answeringWithin(Duration.ofSeconds(1)), newest, true));
        assertEquals(List.of(), segments.takeBodyReads(), "a time limit does not make it another database to the cache");
        freshReaders();

        assertEquals(EventCount.of(EVENTS), store.count(harness.shard(), EVERYWHERE, ALL, SEGMENTS));
        assertEquals(EventCount.atLeast(5L * PER_SEGMENT), store.count(harness.shard(), EVERYWHERE, ALL, 5),
                "the budget holds for segments that are not read either");
        assertEquals(3, store.count(harness.shard(), EVERYWHERE.withRollbackState(RollbackState.ROLLED_BACK), ALL));
        assertEquals(EVENTS - 3, store.count(harness.shard(), EVERYWHERE.withRollbackState(RollbackState.ACTIVE), ALL));
        assertEquals(List.of(), segments.takeBodyReads(), "headers and flags tell");

        // Only the two segments that a time window cuts have to be read.
        TimeWindow window = new TimeWindow(T0 + 120 * STEP, T0 + 879 * STEP);
        assertEquals(760, store.count(harness.shard(), EVERYWHERE.withTime(window), ALL));
        assertEquals(2, new HashSet<>(segments.takeBodyReads()).size());
    }

    @Test
    public void hotEventsAreAlwaysCountedExactly() throws SQLException {
        Actor actor = Actor.player(new UUID(0, 2), "late");
        List<PendingEvent> hot = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            hot.add(new PendingEvent(EventIds.stamp(T0 + (EVENTS + i) * STEP, 0), "world",
                    BlockPositions.pack(i, 64, 0), actor, Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0,
                    null));
        }
        store.write(harness.shard(), node, "survival", hot);

        assertEquals(EventCount.atLeast(30 + 2L * PER_SEGMENT), store.count(harness.shard(), EVERYWHERE, ALL, 2));
        assertEquals(EventCount.of(EVENTS + 30), store.count(harness.shard(), EVERYWHERE, ALL, SEGMENTS));
    }

    /** The archiver runs every minute, and a count reads the hot table before the archive. */
    @Test
    public void eventsPackedWhileACountRunsAreCountedOnce() throws SQLException {
        Actor actor = Actor.player(new UUID(0, 2), "late");
        List<PendingEvent> hot = new ArrayList<>();
        for (int i = 0; i < 4 * PER_SEGMENT; i++) {
            hot.add(new PendingEvent(EventIds.stamp(T0 + (EVENTS + i) * STEP, 0), "world",
                    BlockPositions.pack(i, 64, 0), actor, Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0,
                    null));
        }
        store.write(harness.shard(), node, "survival", hot);
        Archive archiver = Archives.create();
        ArchiveSettings settings = new ArchiveSettings().withPacking(PER_SEGMENT, 60, 1);
        AtomicInteger passes = new AtomicInteger();
        EventStore counting = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create(new SegmentRepository() {
                    @Override
                    public List<SegmentRow> candidates(Connection connection, Sql sql, EventFilter filter,
                            long cursor, SegmentRow after, int limit, boolean newestFirst) throws SQLException {
                        if (passes.getAndDecrement() > 0) {
                            assertEquals(PER_SEGMENT, archiver.compact(harness.shard(), settings,
                                    T0 + 2 * EVENTS * STEP));
                        }
                        return super.candidates(connection, sql, filter, cursor, after, limit, newestFirst);
                    }
                }, PlaceIndex.BUSY_SEGMENTS));

        passes.set(1);
        assertEquals(EventCount.of(EVENTS + 4 * PER_SEGMENT), counting.count(harness.shard(), EVERYWHERE, ALL, 64));

        // An archiver that packs faster than the hot table can be counted does not keep the count from ending.
        passes.set(3);
        assertEquals(EventCount.of(EVENTS + 5 * PER_SEGMENT), counting.count(harness.shard(), EVERYWHERE, ALL, 64));
        assertEquals(EVENTS + 4 * PER_SEGMENT, counting.count(harness.shard(), EVERYWHERE, ALL));

        // Events from before an outage are written last, and their segment comes after a page of newer ones.
        List<PendingEvent> late = new ArrayList<>();
        for (int i = 0; i < PER_SEGMENT + Archive.SEGMENT_PAGE; i++) {
            late.add(new PendingEvent(EventIds.stamp(T0 + (i - 2 * EVENTS) * STEP, 0), "world",
                    BlockPositions.pack(0, 64, 0), actor, Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0,
                    null));
        }
        for (PendingEvent event : late.subList(PER_SEGMENT, late.size())) {
            store.writeArchived(harness.shard(), node, "survival", List.of(event), Archive.CALLING_THREAD);
        }
        long before = counting.count(harness.shard(), EVERYWHERE, ALL);
        store.write(harness.shard(), node, "survival", late.subList(0, PER_SEGMENT));
        passes.set(1);
        assertEquals(before + PER_SEGMENT, counting.count(harness.shard(), EVERYWHERE, ALL));
    }

    /** The ids of the {@code n} newest segments: events are packed oldest first, so the largest ids. */
    private List<Long> newestSegments(int n) throws SQLException {
        return harness.database().read(connection -> {
            List<Long> ids = new ArrayList<>();
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT id FROM " + harness.database().tables().segment()
                            + " ORDER BY last_id DESC LIMIT " + n)) {
                while (rows.next()) {
                    ids.add(rows.getLong(1));
                }
            }
            return ids;
        });
    }
}
