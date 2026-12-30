package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRange;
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
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Packing while the hot table keeps changing: a pass reads and encodes without a lock and stores in one
 * short transaction, so other writers commit meanwhile (on SQLite a deferred transaction failed with
 * {@code SQLITE_BUSY_SNAPSHOT} then), and a pass whose rows changed before it stored them stores nothing.
 */
public class ArchiveConcurrencyTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;
    private static final long NOW = T0 + 86_400_000L * 10;
    private static final ShardScope ALL = new ShardScope.All();
    private static final LookupQuery EVERYTHING = LookupQuery.at(new Area.Everywhere());
    private static final Actor ALEX = Actor.player(new UUID(0, 1), "alex");

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private EventStore store;
    private Archive archive;
    private ServerNode node;

    @BeforeEach
    public void setUp() throws SQLException {
        harness = SqliteHarness.open(folder);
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
    public void packingSucceedsWhileAnotherThreadKeepsCommittingEventsAndEveryEventIsStoredOnce()
            throws Exception {
        ArchiveSettings settings = new ArchiveSettings().withPacking(16_384, 60, 1);
        Set<Long> expected = new HashSet<>();
        for (int from = 0; from < 20_000; from += 2_000) {
            List<PendingEvent> batch = new ArrayList<>();
            for (int i = from; i < from + 2_000; i++) {
                batch.add(event(T0 + i * 10L, 0));
            }
            write(batch, expected);
        }
        AtomicBoolean done = new AtomicBoolean();
        AtomicInteger batches = new AtomicInteger();
        List<PendingEvent> written = new ArrayList<>();
        ExecutorService writer = Executors.newSingleThreadExecutor();
        Future<?> writing = writer.submit(() -> {
            int next = 0;
            while (!done.get()) {
                // Late events inside the packed id range, numbered apart from the first ones.
                List<PendingEvent> batch = new ArrayList<>();
                for (int i = 0; i < 100; i++, next++) {
                    batch.add(event(T0 + next % 20_000 * 10L, 1 + next / 20_000));
                }
                store.write(harness.shard(), node, "survival", batch);
                written.addAll(batch);
                batches.incrementAndGet();
            }
            return null;
        });
        int first;
        int second;
        int during;
        try {
            while (batches.get() == 0 && !writing.isDone()) {
                Thread.onSpinWait();
            }
            int before = batches.get();
            first = archive.compact(harness.shard(), settings, NOW);
            during = batches.get() - before;
            second = archive.compact(harness.shard(), settings, NOW);
        } finally {
            done.set(true);
            writing.get(30, TimeUnit.SECONDS);
            writer.shutdownNow();
        }
        written.forEach(event -> expected.add(EventIds.fromStamp(event.stamp(), node.node())));

        assertTrue(during > 0, "the other thread committed while the pass ran");
        assertEquals(16_384, first, "a full segment");
        assertTrue(second > 0, "the rest, old enough for a short segment");
        assertEquals(first + second, archive.totals(harness.shard()).events());
        List<Long> found = store.find(harness.shard(), EVERYTHING, ALL, 0, 1_000_000, true).stream()
                .map(StoredEvent::id).toList();
        assertEquals(expected.size(), found.size(), "every event once, across both tiers");
        assertEquals(expected, new HashSet<>(found));
        assertEquals(expected.size(), store.count(harness.shard(), EVERYTHING, ALL));
    }

    @Test
    public void aRollbackFlagSetAfterTheRowsWereReadIsNotLost() throws SQLException {
        ArchiveSettings settings = new ArchiveSettings().withPacking(500, 60, 1);
        write(oldEvents(600), new HashSet<>());
        PreparedSegment stale = archive.prepareCompaction(harness.shard(), settings, NOW).orElseThrow();
        long flagged = stale.rows().get(10).id();

        assertEquals(1, store.setRolledBack(harness.shard(), List.of(flagged), true));
        assertFalse(archive.commitCompaction(harness.shard(), stale), "the pass that saw the old flag stores nothing");
        assertEquals(0, archive.totals(harness.shard()).segments());
        assertEquals(600, store.count(harness.shard(), EVERYTHING, ALL));

        // Nor is the victim of an older kill, which the data migration may write while another server packs.
        PreparedSegment nameless = archive.prepareCompaction(harness.shard(), settings, NOW).orElseThrow();
        int named = harness.database().transaction(connection -> new EventRepository().setData(connection,
                harness.database().sql(), Map.of(flagged, new byte[] {1})));
        assertEquals(1, named);
        assertFalse(archive.commitCompaction(harness.shard(), nameless), "nor does the pass that saw no payload");

        assertEquals(500, archive.compact(harness.shard(), settings, NOW));
        assertEquals(500, archive.totals(harness.shard()).events());
        List<Long> rolledBack = store.find(harness.shard(), EVERYTHING.withRollbackState(RollbackState.ROLLED_BACK),
                ALL, 0, 1_000, true).stream().map(StoredEvent::id).toList();
        assertEquals(List.of(flagged), rolledBack, "the archived event reads as rolled back");
        assertEquals(600, store.count(harness.shard(), EVERYTHING, ALL));
    }

    @Test
    public void aRowPurgedAfterTheRowsWereReadIsNotResurrected() throws SQLException {
        ArchiveSettings settings = new ArchiveSettings().withPacking(500, 60, 1);
        write(oldEvents(600), new HashSet<>());
        PreparedSegment stale = archive.prepareCompaction(harness.shard(), settings, NOW).orElseThrow();
        long purged = stale.rows().get(42).id();

        int deleted = harness.database().read(connection -> new EventRepository().deleteIds(connection,
                harness.database().sql(), List.of(purged)));
        assertEquals(1, deleted);
        assertFalse(archive.commitCompaction(harness.shard(), stale), "the pass that read the purged row stores nothing");
        assertEquals(0, archive.totals(harness.shard()).segments());

        assertEquals(500, archive.compact(harness.shard(), settings, NOW));
        List<Long> found = store.find(harness.shard(), EVERYTHING, ALL, 0, 1_000, true).stream()
                .map(StoredEvent::id).toList();
        assertEquals(599, found.size());
        assertFalse(found.contains(purged), "the purged event is in neither tier");
    }

    @Test
    public void anEventWrittenIntoThePackedRangeAfterTheReadStaysHot() throws SQLException {
        ArchiveSettings settings = new ArchiveSettings().withPacking(500, 60, 1);
        write(oldEvents(500), new HashSet<>());
        PreparedSegment prepared = archive.prepareCompaction(harness.shard(), settings, NOW).orElseThrow();
        PendingEvent late = event(T0 + 250 * 10L, 1);
        write(List.of(late), new HashSet<>());

        assertTrue(archive.commitCompaction(harness.shard(), prepared), "a late write does not make the pass stale");
        assertEquals(500, archive.totals(harness.shard()).events());
        List<Long> found = store.find(harness.shard(), EVERYTHING, ALL, 0, 1_000, true).stream()
                .map(StoredEvent::id).toList();
        assertEquals(501, found.size());
        assertEquals(1, found.stream().filter(id -> id == EventIds.fromStamp(late.stamp(), node.node())).count());
    }

    @Test
    public void aPageReadWhileItsHotEventsAreArchivedIsStillFull() throws SQLException {
        ArchiveSettings settings = new ArchiveSettings().withPacking(500, 60, 1);
        // The events still hot are the newest when reading newest first, and the oldest after the cursor otherwise.
        for (boolean newestFirst : new boolean[] {true, false}) {
            long base = newestFirst ? T0 : T0 + 1_000_000;
            long hot = newestFirst ? base + 100_000 : base;
            Set<Long> ids = new TreeSet<>();
            write(List.of(event(base + 50_000, 0), event(base + 50_010, 0)), ids);
            assertEquals(2, archive.compact(harness.shard(), settings, NOW));
            write(List.of(event(hot, 0), event(hot + 10, 0)), ids);
            EventStore overtaken = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                    new ActorRepository()), Archives.create(new SegmentRepository() {
                        @Override
                        public List<SegmentRow> candidates(Connection connection, Sql sql, EventFilter filter,
                                long cursor, SegmentRow after, int limit, boolean newest) throws SQLException {
                            archive.compact(harness.shard(), settings, NOW);
                            return super.candidates(connection, sql, filter, cursor, after, limit, newest);
                        }
                    }, 2));
            List<Long> expected = new ArrayList<>(ids);
            if (newestFirst) {
                Collections.reverse(expected);
            }

            long cursor = newestFirst ? 0 : EventIds.floor(base - 1);
            List<Long> page = overtaken.find(harness.shard(), EVERYTHING, ALL, cursor, 3, newestFirst).stream()
                    .map(StoredEvent::id).toList();

            assertEquals(expected.subList(0, 3), page, newestFirst ? "newest first" : "oldest first");
        }
    }

    @Test
    public void flagsReachEventsThatMoveWhileTheirRowsAreLookedUp() throws SQLException {
        ArchiveSettings settings = new ArchiveSettings().withPacking(500, 60, 1);
        Set<Long> ids = new TreeSet<>();
        write(oldEvents(500), ids);
        assertEquals(500, archive.compact(harness.shard(), settings, NOW));
        write(List.of(event(T0 + 10_000, 0), event(T0 + 10_010, 0)), ids);
        AtomicInteger listings = new AtomicInteger();
        AtomicBoolean pack = new AtomicBoolean();
        EventStore overtaken = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create(new SegmentRepository() {
                    @Override
                    public List<SegmentRange> overlapping(Connection connection, Sql sql, long minId, long maxId,
                            Predicate<SegmentRange> wanted) throws SQLException {
                        List<SegmentRange> listed = super.overlapping(connection, sql, minId, maxId, wanted);
                        if (pack.getAndSet(false)) {
                            assertEquals(1, archive.compact(harness.shard(), settings, NOW));
                        }
                        return listed;
                    }

                    @Override
                    public List<SegmentRow> rows(Connection connection, Sql sql, List<Long> segments)
                            throws SQLException {
                        List<SegmentRow> listed = super.rows(connection, sql, segments);
                        if (listings.getAndIncrement() == 0) {
                            // The listed segment is replaced before its ids are read, and the hot events are packed.
                            SegmentRow old = listed.getFirst();
                            assertTrue(archive.replace(harness.shard(), old, archive.rows(harness.shard(), old,
                                    EventFilter.everything(0, Long.MAX_VALUE)).orElseThrow()));
                            assertEquals(2, archive.compact(harness.shard(), settings, NOW));
                        }
                        return listed;
                    }
                }, 2));

        assertEquals(502, overtaken.setRolledBack(harness.shard(), ids, true));

        assertTrue(listings.get() > 1, "the new segments were read too");
        assertEquals(502, store.count(harness.shard(), EVERYTHING.withRollbackState(RollbackState.ROLLED_BACK), ALL));

        // An id that is given twice is found twice in the event table, once by each of two statements. That does not
        // stand for the other event, which was packed after the archive was asked.
        Set<Long> later = new TreeSet<>();
        write(List.of(event(T0 + 10_020, 0), event(NOW, 0)), later);
        List<Long> given = new ArrayList<>(Collections.nCopies(501, Collections.max(later)));
        given.add(Collections.min(later));
        pack.set(true);
        assertEquals(2, overtaken.setRolledBack(harness.shard(), given, true));
        assertFalse(pack.get());
        assertEquals(504, store.count(harness.shard(), EVERYTHING.withRollbackState(RollbackState.ROLLED_BACK), ALL));
    }

    /**
     * Older builds left events in both tiers. A purge that replaced their segment between its listing and its reading
     * hid the archived copy, and only the other one was marked: the event was there to be rolled back once more.
     */
    @Test
    public void flagsReachBothCopiesWhenAPurgeReplacesTheirSegmentBeforeItIsRead() throws SQLException {
        ArchiveSettings settings = new ArchiveSettings().withPacking(500, 60, 1);
        Set<Long> ids = new TreeSet<>();
        write(oldEvents(500), ids);
        assertEquals(500, archive.compact(harness.shard(), settings, NOW));
        store.write(harness.shard(), node, "survival", oldEvents(500));
        List<Long> twice = List.copyOf(ids).subList(300, 302);
        AtomicInteger purged = new AtomicInteger();
        AtomicBoolean purge = new AtomicBoolean();
        EventStore overtaken = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create(new SegmentRepository() {
                    @Override
                    public List<SegmentRange> overlapping(Connection connection, Sql sql, long minId, long maxId,
                            Predicate<SegmentRange> wanted) throws SQLException {
                        List<SegmentRange> listed = super.overlapping(connection, sql, minId, maxId, wanted);
                        if (purge.getAndSet(false)) {
                            assertEquals(100, archive.purge(harness.shard(), EventIds.floor(T0
                                    + purged.addAndGet(100) * 10L), List.of(), 8));
                        }
                        return listed;
                    }
                }, 2));

        for (boolean rolledBack : new boolean[] {true, false}) {
            purge.set(true);
            assertEquals(2, overtaken.setRolledBack(harness.shard(), twice, rolledBack));
            assertFalse(purge.get());
            assertEquals(rolledBack ? 4 : 0, store.count(harness.shard(),
                    EVERYTHING.withRollbackState(RollbackState.ROLLED_BACK), ALL), "copies that are rolled back");
        }
    }

    /**
     * A spool file that could not be deleted is stored again by the next start, when its events may be archived. They
     * came back into the hot table as events that are not rolled back, so a rollback applied them a second time.
     */
    @Test
    public void whatIsSentAgainAfterItWasPackedIsStoredOnceAndStaysRolledBack() throws SQLException {
        ArchiveSettings settings = new ArchiveSettings().withPacking(500, 60, 1);
        Set<Long> ids = new TreeSet<>();
        List<PendingEvent> file = new ArrayList<>(oldEvents(500));
        write(file, ids);
        assertEquals(500, archive.compact(harness.shard(), settings, NOW));
        PendingEvent waiting = event(T0 + 10_000, 0);
        write(List.of(waiting), ids);
        file.add(waiting);
        file.add(event(T0 + 10_010, 0));
        List<Long> known = List.copyOf(ids);
        assertEquals(2, store.setRolledBack(harness.shard(), List.of(known.get(10), known.get(500)), true));
        AtomicBoolean packed = new AtomicBoolean();
        EventStore overtaken = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create(new SegmentRepository() {
                    @Override
                    public List<SegmentRange> overlapping(Connection connection, Sql sql, long minId, long maxId,
                            Predicate<SegmentRange> wanted) throws SQLException {
                        List<SegmentRange> listed = super.overlapping(connection, sql, minId, maxId, wanted);
                        if (!packed.getAndSet(true)) {
                            // The one that is still hot is packed after the archive was asked.
                            assertEquals(1, archive.compact(harness.shard(), settings, NOW));
                        }
                        return listed;
                    }
                }, 2));

        for (int attempt = 0; attempt < 2; attempt++) {
            overtaken.writeAgain(harness.shard(), node, "survival", file);
            assertEquals(502, store.count(harness.shard(), EVERYTHING, ALL), "each once, the new one included");
            assertEquals(2, store.count(harness.shard(), EVERYTHING.withRollbackState(RollbackState.ROLLED_BACK),
                    ALL), "and none is there to be rolled back again");
        }

        // As older builds left them: in both. A rollback or an undo finds every copy and tells of one.
        store.write(harness.shard(), node, "survival", file);
        assertEquals(1_003, store.count(harness.shard(), EVERYTHING, ALL));
        assertEquals(2, store.setRolledBack(harness.shard(), List.of(known.get(20), known.get(30)), true));
        assertEquals(6, store.count(harness.shard(), EVERYTHING.withRollbackState(RollbackState.ROLLED_BACK), ALL));
        assertEquals(1, store.setRolledBack(harness.shard(), List.of(known.get(30)), false));
        assertEquals(4, store.count(harness.shard(), EVERYTHING.withRollbackState(RollbackState.ROLLED_BACK), ALL));
        // Those builds flagged only the copy in the hot table.
        harness.database().transaction(connection -> new EventRepository().setRolledBack(connection,
                harness.database().sql(), List.of(known.get(40)), true));
        store.writeAgain(harness.shard(), node, "survival", file);
        assertEquals(502, store.count(harness.shard(), EVERYTHING, ALL));
        assertEquals(Set.of(known.get(10), known.get(500), known.get(20), known.get(40)),
                new HashSet<>(store.find(harness.shard(), EVERYTHING.withRollbackState(RollbackState.ROLLED_BACK),
                        ALL, 0, 1_000, true).stream().map(StoredEvent::id).toList()));
    }

    private void write(List<PendingEvent> batch, Set<Long> ids) throws SQLException {
        store.write(harness.shard(), node, "survival", batch);
        batch.forEach(event -> ids.add(EventIds.fromStamp(event.stamp(), node.node())));
    }

    private static List<PendingEvent> oldEvents(int count) {
        List<PendingEvent> events = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            events.add(event(T0 + i * 10L, 0));
        }
        return events;
    }

    private static PendingEvent event(long millis, int sequence) {
        int spot = (int) ((millis - T0) / 10);
        return new PendingEvent(EventIds.stamp(millis, sequence), "world",
                BlockPositions.pack(spot % 64, 64, spot / 64 % 64), ALEX, Action.BLOCK_PLACE, "minecraft:stone",
                "minecraft:air", 0, null);
    }
}
