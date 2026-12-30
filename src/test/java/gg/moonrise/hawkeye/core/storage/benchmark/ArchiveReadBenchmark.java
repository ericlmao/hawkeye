package gg.moonrise.hawkeye.core.storage.benchmark;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.service.lookup.page.LookupPager;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.ActorKind;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/**
 * Opt-in benchmark of archived reads through {@link EventStore} on SQLite: pages of 10 (newest first), a deep
 * oldest-first page of {@link LookupPager#WALK_ROWS}, bounded and exact counts, for a busy block, the chunks around
 * it, the busiest player, an action and everything. The database holds a synthetic server's events,
 * {@link #SEGMENTS} segments (8, or {@code HAWKEYE_BENCH_ARCHIVE_SEGMENTS}) of 262,144 written like an import (numbered by {@link IdAssigner}) and
 * {@link #HOT_EVENTS} left in the hot table. It is built once and kept; the digests of the segment, flag and
 * segment-index tables are recorded, so two builds that must store the same bytes can be compared by them.
 *
 * <p>Run with {@code HAWKEYE_BENCH_ARCHIVE=<folder on disk>} (and {@code SQLITE_TMPDIR} off {@code /tmp},
 * {@code HAWKEYE_TEST_HEAP=3g}); {@code HAWKEYE_BENCH_REUSE=1} measures a kept database again without writing.
 * Results are appended to {@code archive-read.tsv} in that folder, one line per measurement (name, median ms,
 * runs, note). {@link #TARGETS} holds the chosen block and players for {@code RollbackPlanBenchmark}.
 */
@Order(1)
public class ArchiveReadBenchmark {

    /** Archived segments written. {@code RollbackPlanBenchmark} plans two hours of them, which takes at least 3. */
    public static final int SEGMENTS = BenchResults.setting("HAWKEYE_BENCH_ARCHIVE_SEGMENTS", 8);

    /** Events left in the hot table. */
    public static final int HOT_EVENTS = 100_000;

    /** The file in the database folder naming the busiest block and player. */
    public static final String TARGETS = "targets.properties";

    private static final int SEGMENT = 262_144;
    private static final long START = EventIds.EPOCH_MILLIS + Duration.ofDays(600).toMillis();
    private static final long SEED = 12_11;
    private static final double MEAN_GAP_MILLIS = 50.0;
    private static final ShardScope ALL = new ShardScope.All();

    @Test
    public void readsOfAnArchivedServer() throws Exception {
        String directory = System.getenv("HAWKEYE_BENCH_ARCHIVE");
        assumeTrue(directory != null && !directory.isBlank(), "HAWKEYE_BENCH_ARCHIVE is not set");
        Path folder = Path.of(directory);
        Path databaseFolder = folder.resolve("archive-read");
        boolean reuse = "1".equals(System.getenv("HAWKEYE_BENCH_REUSE")) && Files.exists(databaseFolder.resolve(TARGETS));
        Files.createDirectories(databaseFolder);
        BenchResults results = new BenchResults(folder.resolve("archive-read.tsv"));
        Archive archive = Archives.create();
        EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), archive);
        try (SqliteHarness harness = SqliteHarness.open(databaseFolder)) {
            if (!reuse) {
                long began = System.nanoTime();
                Properties targets = write(store, harness);
                results.note("write " + SEGMENTS + " segments and the hot rows", String.format("%.1f s",
                        (System.nanoTime() - began) / 1e9));
                try (BufferedWriter out = Files.newBufferedWriter(databaseFolder.resolve(TARGETS),
                        StandardCharsets.UTF_8)) {
                    targets.store(out, "the busiest block and player");
                }
                Database database = harness.database();
                for (String table : List.of(database.tables().segment(), database.tables().segmentFlag(),
                        database.tables().regionSegment(), database.tables().blockSegment(),
                        database.tables().actorSegment(), database.tables().textSegment(),
                        database.tables().segmentIndex(), database.tables().event())) {
                    results.note("digest " + table, BenchResults.tableDigest(database, table));
                }
            }
            Properties targets = targets(databaseFolder);
            for (Map.Entry<String, LookupQuery> entry : queries(targets).entrySet()) {
                measure(results, store, harness, entry.getKey(), entry.getValue());
            }
        }
    }

    /** Page, deep page, bounded and exact count of one query, with a digest of what the pages hold. */
    private static void measure(@NotNull BenchResults results, @NotNull EventStore store,
            @NotNull SqliteHarness harness, @NotNull String name, @NotNull LookupQuery query) throws Exception {
        List<StoredEvent> page = store.find(harness.shard(), query, ALL, 0, 10, true);
        List<StoredEvent> deep = store.find(harness.shard(), query, ALL, 0, LookupPager.WALK_ROWS, false);
        long exact = store.count(harness.shard(), query, ALL);
        results.note(name + ": rows", "page " + page.size() + ", deep page " + deep.size() + ", exact count " + exact
                + ", ids " + ids(page) + " / " + ids(deep));
        results.median(name + ": page of 10", 2, 15, () -> store.find(harness.shard(), query, ALL, 0, 10, true)
                .size());
        results.median(name + ": oldest " + LookupPager.WALK_ROWS, 1, 9, () -> store.find(harness.shard(), query, ALL,
                0, LookupPager.WALK_ROWS, false).size());
        results.median(name + ": count of " + LookupPager.COUNT_SEGMENTS + " segments", 1, 9,
                () -> store.count(harness.shard(), query, ALL, LookupPager.COUNT_SEGMENTS).total());
        results.median(name + ": exact count", 1, 7, () -> store.count(harness.shard(), query, ALL));
    }

    /** A digest of an id sequence: two builds reading the same rows in the same order agree on it. */
    private static @NotNull String ids(@NotNull List<StoredEvent> events) {
        long hash = 1;
        for (StoredEvent event : events) {
            hash = hash * 1_000_003 + event.id();
        }
        return Long.toHexString(hash);
    }

    /**
     * The queries measured, by name.
     *
     * @param targets the busiest block and player
     * @return the queries
     */
    public static @NotNull Map<String, LookupQuery> queries(@NotNull Properties targets) {
        String world = targets.getProperty("world");
        int x = Integer.parseInt(targets.getProperty("x"));
        int y = Integer.parseInt(targets.getProperty("y"));
        int z = Integer.parseInt(targets.getProperty("z"));
        String player = targets.getProperty("player");
        Map<String, LookupQuery> out = new LinkedHashMap<>();
        out.put("busiest block", LookupQuery.at(new Area.Block(world, x, y, z)));
        out.put("radius 5 at the busiest block", LookupQuery.at(box(world, x, y, z, 5)));
        out.put("radius 40 at the busiest block", LookupQuery.at(box(world, x, y, z, 40)));
        out.put("busiest player", query(new Area.Everywhere(), Set.of(player), Set.of()));
        out.put("block breaks", query(new Area.Everywhere(), Set.of(), Set.of(Action.BLOCK_BREAK)));
        out.put("everything", query(new Area.Everywhere(), Set.of(), Set.of()));
        out.put("name search", new LookupQuery(new ServerScope.Local(), new Area.Everywhere(), TimeWindow.ALL,
                Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY,
                new ItemSearch(Set.of("nothing like it"), Set.of())));
        return out;
    }

    /**
     * A box around a block.
     *
     * @param world  the world
     * @param x      the centre x
     * @param y      the centre y
     * @param z      the centre z
     * @param radius the radius
     * @return the box
     */
    public static @NotNull Area box(@NotNull String world, int x, int y, int z, int radius) {
        return new Area.Box(world, x - radius, Math.max(BlockPositions.MIN_Y, y - radius), z - radius, x + radius,
                Math.min(BlockPositions.MAX_Y, y + radius), z + radius);
    }

    private static @NotNull LookupQuery query(@NotNull Area area, @NotNull Set<String> actors,
            @NotNull Set<Action> actions) {
        return new LookupQuery(new ServerScope.Local(), area, TimeWindow.ALL, actors, Set.of(), actions, Set.of(),
                Set.of(), RollbackState.ANY);
    }

    /** Writes the archived segments and the hot rows; returns the busiest block and player. */
    private static @NotNull Properties write(@NotNull EventStore store, @NotNull SqliteHarness harness)
            throws Exception {
        ServerNode node = harness.register("survival", "survival");
        SyntheticServer server = new SyntheticServer(SEED, START, MEAN_GAP_MILLIS);
        IdAssigner ids = new IdAssigner();
        Map<String, Integer> blocks = new HashMap<>();
        Map<String, Integer> players = new HashMap<>();
        List<PendingEvent> numbered = new ArrayList<>();
        long total = (long) SEGMENTS * SEGMENT + HOT_EVENTS;
        long made = 0;
        int archived = 0;
        try (ExecutorService pack = Executors.newFixedThreadPool(3)) {
            while (made < total) {
                List<PendingEvent> batch = new ArrayList<>(2_000);
                for (int i = 0; i < 2_000 && made < total; i++, made++) {
                    PendingEvent event = server.next();
                    batch.add(event);
                    blocks.merge(event.world() + " " + event.position(), 1, Integer::sum);
                    if (event.actor().kind() == ActorKind.PLAYER) {
                        players.merge(event.actor().name(), 1, Integer::sum);
                    }
                }
                ids.add(batch);
                numbered.addAll(ids.take(batch.getLast().epochMillis(), made >= total));
                while (archived < SEGMENTS && numbered.size() >= SEGMENT) {
                    store.writeArchived(harness.shard(), node, "survival", List.copyOf(numbered.subList(0, SEGMENT)),
                            pack);
                    numbered.subList(0, SEGMENT).clear();
                    archived++;
                }
            }
        }
        for (int from = 0; from < numbered.size(); from += 2_000) {
            store.write(harness.shard(), node, "survival", numbered.subList(from, Math.min(numbered.size(),
                    from + 2_000)));
        }
        String block = blocks.entrySet().stream().max(Map.Entry.<String, Integer>comparingByValue()
                .thenComparing(Map.Entry.comparingByKey())).orElseThrow().getKey();
        String[] parts = block.split(" ");
        long position = Long.parseLong(parts[1]);
        Properties targets = new Properties();
        targets.setProperty("world", parts[0]);
        targets.setProperty("x", Integer.toString(BlockPositions.x(position)));
        targets.setProperty("y", Integer.toString(BlockPositions.y(position)));
        targets.setProperty("z", Integer.toString(BlockPositions.z(position)));
        targets.setProperty("blockEvents", Integer.toString(blocks.get(block)));
        Map.Entry<String, Integer> player = players.entrySet().stream().max(Map.Entry.<String, Integer>comparingByValue()
                .thenComparing(Map.Entry.comparingByKey())).orElseThrow();
        targets.setProperty("player", player.getKey());
        targets.setProperty("playerEvents", Integer.toString(player.getValue()));
        return targets;
    }

    /**
     * Reads a kept database's targets.
     *
     * @param databaseFolder the folder holding the database
     * @return the targets
     * @throws IOException when the file cannot be read
     */
    public static @NotNull Properties targets(@NotNull Path databaseFolder) throws IOException {
        Properties targets = new Properties();
        try (BufferedReader in = Files.newBufferedReader(databaseFolder.resolve(TARGETS), StandardCharsets.UTF_8)) {
            targets.load(in);
        }
        return targets;
    }
}
