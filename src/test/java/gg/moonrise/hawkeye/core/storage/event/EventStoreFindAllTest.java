package gg.moonrise.hawkeye.core.storage.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.ThreadMXBean;
import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRange;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.event.HotPage;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.benchmark.SyntheticServer;
import gg.moonrise.hawkeye.core.storage.index.PlaceIndex;
import gg.moonrise.hawkeye.core.storage.index.place.IdRuns;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.actor.ActorKind;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.LookupOrder;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TextSearch;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link EventStore#findAll} (one pass over the archive, what a rollback plans from) returns the same events in the
 * same order as paging {@link EventStore#find} oldest first to the end, over three archived segments and the hot
 * table; and every page of 10 newest first, which reads segments with page-sized row building, matches the newest
 * of them.
 */
public class EventStoreFindAllTest {

    private static final long START = EventIds.EPOCH_MILLIS + Duration.ofDays(500).toMillis();
    private static final ShardScope ALL = new ShardScope.All();

    @TempDir
    private Path folder;

    @Test
    public void oneReadReturnsWhatPagingReturns() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            Archive archive = Archives.create();
            EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                    new ActorRepository()), archive);
            ServerNode node = harness.register("survival", "survival");
            SyntheticServer server = new SyntheticServer(7, START, 40.0);
            List<PendingEvent> captured = new ArrayList<>();
            for (int i = 0; i < 9_000; i++) {
                captured.add(server.next());
            }
            IdAssigner ids = new IdAssigner();
            ids.add(captured);
            List<PendingEvent> numbered = ids.take(Long.MAX_VALUE / 2, true);
            for (int from = 0; from < 7_500; from += 2_500) {
                store.writeArchived(harness.shard(), node, "survival", numbered.subList(from, from + 2_500),
                        Archive.CALLING_THREAD);
            }
            assertEquals(7_500, store.findAll(harness.shard(), LookupQuery.at(new Area.Everywhere()), ALL, id -> true)
                    .size(), "everything is packed");
            AtomicInteger asked = new AtomicInteger();
            assertEquals(Optional.empty(), store.findAll(harness.shard(), LookupQuery.at(new Area.Everywhere()), ALL,
                    id -> asked.incrementAndGet() > 0, 10));
            assertEquals(2_500, asked.get(), "no segment is read after the one with too many");
            store.write(harness.shard(), node, "survival", numbered.subList(7_500, numbered.size()));
            List<Long> rolledBack = numbered.stream().filter(event -> event.stamp() % 7 == 0)
                    .map(event -> EventIds.fromStamp(event.stamp(), node.node())).toList();
            store.setRolledBack(harness.shard(), rolledBack, true);

            PendingEvent sample = numbered.stream().filter(event -> event.actor().kind() == ActorKind.PLAYER)
                    .skip(4_000).findFirst().orElseThrow();
            for (Map.Entry<String, LookupQuery> entry : queries(sample).entrySet()) {
                LookupQuery query = entry.getValue();
                List<StoredEvent> all = store.findAll(harness.shard(), query, ALL, id -> true);
                List<StoredEvent> paged = new ArrayList<>();
                long cursor = 0;
                while (true) {
                    List<StoredEvent> page = store.find(harness.shard(), query, ALL, cursor, 97, false);
                    paged.addAll(page);
                    if (page.isEmpty()) {
                        break;
                    }
                    cursor = page.getLast().id();
                }
                assertTrue(all.size() > 1, entry.getKey() + " matches events");
                assertEquals(ids(paged), ids(all), entry.getKey());
                assertEquals(paged.stream().map(EventStoreFindAllTest::fields).toList(),
                        all.stream().map(EventStoreFindAllTest::fields).toList(), entry.getKey());
                assertEquals(store.count(harness.shard(), query, ALL), all.size(), entry.getKey());
                assertEquals(Optional.of(ids(all)), store.findAll(harness.shard(), query, ALL, id -> true, all.size())
                        .map(EventStoreFindAllTest::ids), entry.getKey() + ", as many as wanted");
                assertEquals(Optional.empty(), store.findAll(harness.shard(), query, ALL, id -> true, all.size() - 1),
                        entry.getKey() + ", one too many");
                Set<Long> some = Set.copyOf(ids(all.stream().filter(event -> event.x() % 2 == 0).toList()));
                assertEquals(ids(all).stream().filter(some::contains).toList(),
                        ids(store.findAll(harness.shard(), query, ALL, some::contains)), entry.getKey() + ", some ids");
                List<StoredEvent> newest = store.find(harness.shard(), query, ALL, 0, 10, true);
                assertEquals(ids(all.reversed().subList(0, Math.min(10, all.size()))), ids(newest),
                        entry.getKey() + ", newest 10");
            }

            // The archiver packs events between the hot read and the archive read: both hold them for that read.
            LookupQuery everything = LookupQuery.at(new Area.Everywhere());
            List<Long> once = ids(store.findAll(harness.shard(), everything, ALL, id -> true));
            store.write(harness.shard(), node, "survival", numbered.subList(7_000, 7_500));
            assertEquals(once, ids(store.findAll(harness.shard(), everything, ALL, id -> true, once.size())
                    .orElseThrow()), "each event once, also when they are counted");
            assertEquals(once.subList(0, 7_200), ids(store.find(harness.shard(), everything, ALL, 0, 7_200, false)));
        }
    }

    /**
     * The hot table holds more events in the area than one statement returns, and more at one block (a hopper's
     * container), so a page ends inside a position, inside a chunk column and between them. The last block a position
     * can name holds as many: no position follows it.
     */
    @Test
    public void aHotAreaOfManyPagesReturnsEachEventOnce() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                    new ActorRepository()), Archives.create());
            ServerNode node = harness.register("survival", "survival");
            Actor actor = Actor.source("hopper");
            byte[] text = PayloadCodec.encode(new Payload.Text("needle"));
            byte[] other = PayloadCodec.encode(new Payload.Text("hay"));
            List<PendingEvent> events = new ArrayList<>();
            Area.Block container = new Area.Block("world", 5, 64, 5);
            Area.Block last = new Area.Block("world", BlockPositions.MAX_HORIZONTAL, BlockPositions.MAX_Y,
                    BlockPositions.MAX_HORIZONTAL);
            for (int i = 0; i < 4 * EventStore.HOT_PAGE; i++) {
                long position = switch (i % 5) {
                    case 0, 1 -> BlockPositions.pack(container.x(), container.y(), container.z());
                    case 2, 3 -> BlockPositions.pack(last.x(), last.y(), last.z());
                    default -> BlockPositions.pack(i * 7 % 90 - 45, i % 100, i * 13 % 90 - 45);
                };
                events.add(new PendingEvent(EventIds.stamp(START + i * 10L, 0), i % 50 == 1 ? "nether" : "world",
                        position, actor, Action.CONTAINER_DEPOSIT, "minecraft:stone", null, 1,
                        i % 3 == 0 ? text : i % 3 == 1 ? other : null));
            }
            store.write(harness.shard(), node, "survival", events);

            Map<String, Area> areas = new LinkedHashMap<>();
            areas.put("a box", new Area.Box("world", -30, 0, -30, 30, 90, 30));
            areas.put("the container", container);
            areas.put("the last block", last);
            for (Map.Entry<String, Area> area : areas.entrySet()) {
                for (TextSearch search : List.of(TextSearch.NONE, new TextSearch(Set.of("needle"), ""))) {
                    LookupQuery query = new LookupQuery(new ServerScope.Local(), area.getValue(), TimeWindow.ALL,
                            Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY, ItemSearch.NONE, search,
                            Set.of(), LookupOrder.NEWEST_FIRST);
                    List<Long> expected = events.stream().filter(event -> event.world().equals("world")
                                    && inside(area.getValue(), event.position())
                                    && (search.isEmpty() || event.data() == text))
                            .map(event -> EventIds.fromStamp(event.stamp(), node.node())).toList();
                    String name = area.getKey() + " " + search;
                    // Rows go through a text search after they are read, so their statements are smaller.
                    int page = search.isEmpty() ? EventStore.HOT_PAGE : EventStore.HOT_SCAN;
                    assertTrue(expected.size() > page + 500, name + ": " + expected.size());
                    assertEquals(expected, ids(store.findAll(harness.shard(), query, ALL, id -> true)), name);
                    Set<Long> some = Set.copyOf(expected.subList(700, expected.size() - 700));
                    assertEquals(expected.subList(700, expected.size() - 700),
                            ids(store.findAll(harness.shard(), query, ALL, some::contains)), name + ", some ids");
                    assertEquals(expected.size(), store.count(harness.shard(), query, ALL), name + ", counted");
                }
            }

            // Pages of a search go on where the last one ended, however many statements one takes.
            List<Long> found = new ArrayList<>();
            LookupQuery needle = needles(container);
            for (List<StoredEvent> page = store.find(harness.shard(), needle, ALL, 0, 700, true); !page.isEmpty();
                    page = store.find(harness.shard(), needle, ALL, found.getLast(), 700, true)) {
                found.addAll(ids(page));
            }
            assertEquals(ids(store.findAll(harness.shard(), needle, ALL, id -> true)).reversed(), found);

            // A rollback that finds one event too many ends there, also when that is the last one of a statement, in
            // one of the box's many chunk columns or within the container.
            List<String> statements = new ArrayList<>();
            harness.watch(statements);
            for (Area area : areas.values()) {
                LookupQuery query = LookupQuery.at(area);
                int all = (int) store.count(harness.shard(), query, ALL);
                for (int stop : new int[] {EventStore.HOT_PAGE, EventStore.HOT_PAGE + 1, all}) {
                    AtomicInteger read = new AtomicInteger();
                    AtomicInteger before = new AtomicInteger();
                    statements.clear();
                    assertEquals(Optional.empty(), store.findAll(harness.shard(), query, ALL, id -> {
                        if (read.incrementAndGet() == stop) {
                            before.set(statements.size());
                        }
                        return true;
                    }, stop - 1));
                    assertEquals(before.get(), statements.size(), area + " after " + stop + " of " + all);
                }
                EventFilter filter = harness.database().read(connection -> new QueryResolver(new DictionaryRepository(),
                        new ActorRepository()).resolve(connection, harness.shard(), query, ALL)).orElseThrow();
                for (int stop : new int[] {1, 500, 501, 1_000, 1_500}) {
                    AtomicInteger read = new AtomicInteger();
                    AtomicInteger before = new AtomicInteger();
                    harness.database().read(connection -> {
                        new EventRepository().scanArea(connection, harness.database().sql(), HotPage.Columns.ALL,
                                filter, Long.MAX_VALUE, 500, row -> {
                                    before.set(statements.size());
                                    return read.incrementAndGet() < stop;
                                });
                        return null;
                    });
                    assertEquals(stop, read.get());
                    assertEquals(before.get(), statements.size(), area + " in pages of 500, after " + stop);
                }
            }
            harness.watch(null);

            // A lookup past its timeout interrupts its thread: no page is read after the one it was reading.
            assertEquals(EventStore.HOT_SCAN, readWhenInterruptedAt(1, store, harness.shard(), needle), "by id");
            assertEquals(2 * EventStore.HOT_SCAN, readWhenInterruptedAt(EventStore.HOT_SCAN + 1, store, harness.shard(),
                    needle), "by position");
            try {
                Thread.currentThread().interrupt();
                assertThrows(SQLException.class, () -> store.count(harness.shard(), needle, ALL));
                assertThrows(SQLException.class, () -> store.find(harness.shard(), needle, ALL, 0, 5_000, true));
            } finally {
                Thread.interrupted();
            }
        }
    }

    /** Players do not wait for a count: one that went after the events they cause would end with its timeout. */
    @Test
    public void aReadEndsWhileEventsAreStoredAsFastAsItReads() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            ServerNode node = harness.register("survival", "survival");
            Area.Block container = new Area.Block("world", 5, 64, 5);
            AtomicInteger stored = new AtomicInteger();
            AtomicInteger pages = new AtomicInteger();
            EventStore writer = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                    new ActorRepository()), Archives.create());
            byte[] text = PayloadCodec.encode(new Payload.Text("needle"));
            SqlRunnable write = () -> {
                List<PendingEvent> events = new ArrayList<>();
                for (int i = 0; i < EventStore.HOT_SCAN; i++) {
                    events.add(new PendingEvent(EventIds.stamp(START + stored.incrementAndGet() * 10L, 0), "world",
                            BlockPositions.pack(5, 64, 5), Actor.source("hopper"), Action.CONTAINER_DEPOSIT,
                            "minecraft:stone", null, 1, text));
                }
                writer.write(harness.shard(), node, "survival", events);
            };
            write.run();
            write.run();
            for (Area area : List.of(new Area.Everywhere(), container)) {
                int before = stored.get();
                pages.set(0);
                List<Long> found = ids(writer.findAll(harness.shard(), needles(area), ALL, id -> {
                    if (pages.incrementAndGet() % EventStore.HOT_SCAN == 0 && pages.get() < 10 * EventStore.HOT_SCAN) {
                        try {
                            write.run();
                        } catch (SQLException e) {
                            throw new IllegalStateException(e);
                        }
                    }
                    return true;
                }));
                assertEquals(before, found.size(), area + ": what was there when it began");
            }
        }
    }

    /**
     * A purge by age cuts the segment it ends in, which gets a new id: a rollback that planned from the old one would
     * leave out what the purge kept.
     */
    @Test
    public void eventsThatAPurgeKeepsAreFoundWhileItReplacesTheirSegment() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            ServerNode node = harness.register("survival", "survival");
            Archive purging = Archives.create();
            AtomicInteger cut = new AtomicInteger();
            AtomicInteger at = new AtomicInteger();
            SegmentRepository segments = new SegmentRepository() {
                private void purge(int step) throws SQLException {
                    if (at.compareAndSet(step, 0)) {
                        purging.purge(harness.shard(), EventIds.floor(START + cut.addAndGet(125) * 10L), List.of(), 8);
                    }
                }

                @Override
                public List<SegmentRange> ranges(Connection connection, Sql sql, IdRuns ids, long minId, long maxId)
                        throws SQLException {
                    purge(1);
                    return super.ranges(connection, sql, ids, minId, maxId);
                }

                @Override
                public List<SegmentRow> rows(Connection connection, Sql sql, List<Long> ids) throws SQLException {
                    purge(2);
                    return super.rows(connection, sql, ids);
                }
            };
            EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                    new ActorRepository()), Archives.create(segments, PlaceIndex.BUSY_SEGMENTS));
            List<PendingEvent> events = new ArrayList<>();
            for (int i = 0; i < 600; i++) {
                events.add(new PendingEvent(EventIds.stamp(START + i * 10L, 0), "world", BlockPositions.pack(5, 64, 5),
                        Actor.source("hopper"), Action.CONTAINER_DEPOSIT, "minecraft:stone", null, 1, null));
            }
            for (int from = 0; from < 600; from += 100) {
                store.writeArchived(harness.shard(), node, "survival", events.subList(from, from + 100),
                        Archive.CALLING_THREAD);
            }

            LookupQuery query = LookupQuery.at(new Area.Block("world", 5, 64, 5));
            for (int step : List.of(1, 2)) {
                at.set(step);
                List<Long> found = ids(store.findAll(harness.shard(), query, ALL, id -> true));
                assertEquals(events.subList(cut.get(), 600).stream()
                        .map(event -> EventIds.fromStamp(event.stamp(), node.node())).toList(), found, "step " + step);
            }
            assertEquals(250, cut.get());
        }
    }

    /** A payload can be a whole inventory: a page that a few rows fill does not read a thousand of them. */
    @Test
    public void aSearchThatManyEventsMatchReadsFewOfTheirPayloads() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                    new ActorRepository()), Archives.create());
            ServerNode node = harness.register("survival", "survival");
            Area.Block container = new Area.Block("world", 5, 64, 5);
            byte[] payload = PayloadCodec.encode(new Payload.Text("needle " + "x".repeat(20_000)));
            List<PendingEvent> events = new ArrayList<>();
            for (int i = 0; i < EventStore.HOT_SCAN; i++) {
                events.add(new PendingEvent(EventIds.stamp(START + i * 10L, 0), "world", BlockPositions.pack(5, 64, 5),
                        Actor.source("hopper"), Action.CONTAINER_DEPOSIT, "minecraft:stone", null, 1, payload));
            }
            store.write(harness.shard(), node, "survival", events);
            store.find(harness.shard(), needles(container), ALL, 0, 9, true);

            ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
            long before = threads.getCurrentThreadAllocatedBytes();
            List<StoredEvent> page = store.find(harness.shard(), needles(container), ALL, 0, 9, true);
            long allocated = threads.getCurrentThreadAllocatedBytes() - before;

            assertEquals(9, page.size());
            assertTrue(allocated < 10_000_000, "allocated " + allocated + " bytes of 20,000,000 stored");
        }
    }

    /** Work with the database. */
    private interface SqlRunnable {

        void run() throws SQLException;
    }

    private static LookupQuery needles(Area area) {
        return new LookupQuery(new ServerScope.Local(), area, TimeWindow.ALL, Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of(), RollbackState.ANY, ItemSearch.NONE, new TextSearch(Set.of("needle"), ""), Set.of(),
                LookupOrder.NEWEST_FIRST);
    }

    /** How many rows a read goes through when its thread is interrupted at the {@code at}th. */
    private static int readWhenInterruptedAt(int at, EventStore store, Shard shard, LookupQuery query) {
        AtomicInteger read = new AtomicInteger();
        try {
            assertThrows(SQLException.class, () -> store.findAll(shard, query, ALL, id -> {
                if (read.incrementAndGet() == at) {
                    Thread.currentThread().interrupt();
                }
                return true;
            }));
        } finally {
            Thread.interrupted();
        }
        return read.get();
    }

    private static boolean inside(Area area, long position) {
        int x = BlockPositions.x(position);
        int y = BlockPositions.y(position);
        int z = BlockPositions.z(position);
        return area instanceof Area.Box box ? box.contains(x, y, z) : area.equals(new Area.Block("world", x, y, z));
    }

    private static Map<String, LookupQuery> queries(PendingEvent sample) {
        int x = BlockPositions.x(sample.position());
        int y = BlockPositions.y(sample.position());
        int z = BlockPositions.z(sample.position());
        Map<String, LookupQuery> out = new LinkedHashMap<>();
        out.put("everything", query(new Area.Everywhere(), Set.of(), Set.of(), RollbackState.ANY));
        out.put("a player, not rolled back", query(new Area.Everywhere(), Set.of(sample.actor().name()), Set.of(),
                RollbackState.ACTIVE));
        out.put("a box", query(new Area.Box(sample.world(), x - 30, y - 30, z - 30, x + 30, y + 30, z + 30), Set.of(),
                Set.of(), RollbackState.ANY));
        out.put("block changes", query(new Area.Everywhere(), Set.of(), Set.of(Action.BLOCK_BREAK,
                Action.BLOCK_PLACE), RollbackState.ROLLED_BACK));
        return out;
    }

    private static LookupQuery query(Area area, Set<String> actors, Set<Action> actions, RollbackState state) {
        return new LookupQuery(new ServerScope.Local(), area, TimeWindow.ALL, actors, Set.of(), actions, Set.of(),
                Set.of(), state);
    }

    /** Every field, the payload by content. */
    private static String fields(StoredEvent event) {
        return new StoredEvent(event.id(), event.server(), event.world(), event.position(), event.actor(), event.action(),
                event.subject(), event.secondary(), event.amount(), event.rolledBack(), null) + " "
                + (event.data() == null ? "-" : HexFormat.of().formatHex(event.data()));
    }

    private static List<Long> ids(List<StoredEvent> events) {
        return events.stream().map(StoredEvent::id).toList();
    }
}
