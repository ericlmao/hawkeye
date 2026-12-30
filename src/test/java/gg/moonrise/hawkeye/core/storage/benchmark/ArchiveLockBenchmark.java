package gg.moonrise.hawkeye.core.storage.benchmark;

import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.index.SegmentIndexRepository;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.archive.SegmentCache;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.index.PlaceIndex;
import gg.moonrise.hawkeye.core.storage.index.SegmentIndex;
import gg.moonrise.hawkeye.core.storage.index.place.PlaceChunk;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Opt-in ({@code HAWKEYE_BENCH_LOCKS=<folder on disk>}): how long background archive work keeps the event writer
 * waiting on SQLite's write lock. A template database of {@link #SEGMENTS} segments of {@link #SEGMENT} synthetic
 * events over three worlds is built once in the folder and copied for every pass. Two passes, each while another
 * thread writes {@link #WRITE_EVENTS} hot events every {@link #WRITE_GAP_MILLIS} ms and times every write:
 * catching up the whole segment index from empty, purging one world from every segment (each is rewritten), and
 * four exact counts running side by side (how many pooled connections the writer has left).
 * Per pass it reports the work's wall time, the writer's longest and 99th percentile write (medians of
 * {@link #REPEATS}) and its writes that failed with {@code SQLITE_BUSY}, plus a SHA-256 of the archive and index tables afterwards (equal before and after a change
 * that must not change what is stored). Appends one line starting with {@code archiveLocks} to
 * {@code report.txt} in the folder. {@code HAWKEYE_BENCH_LOCKS_PASSES} picks passes ({@code catchup,purge,lookups}),
 * and {@code HAWKEYE_BENCH_LOCKS_SEGMENTS} the size of a new template (64 segments by default).
 */
@EnabledIfEnvironmentVariable(named = "HAWKEYE_BENCH_LOCKS", matches = ".+")
public class ArchiveLockBenchmark {

    private static final int SEGMENTS = BenchResults.setting("HAWKEYE_BENCH_LOCKS_SEGMENTS", 64);
    private static final int SEGMENT = 65_536;
    private static final int REPEATS = 1;
    private static final int WRITE_EVENTS = 100;
    private static final long WRITE_GAP_MILLIS = 10;
    private static final long SEED = 12_10;
    private static final long START = EventIds.EPOCH_MILLIS + Duration.ofDays(600).toMillis();
    private static final String PURGED_WORLD = "world_nether";
    private static final int LOOKUP_THREADS = 4;
    private static final long LOOKUP_MILLIS = 8_000;

    @Test
    public void writerWaitsDuringCatchUpAndPurge() throws Exception {
        Path folder = Path.of(System.getenv("HAWKEYE_BENCH_LOCKS"));
        // A kept template is used again, so one of another size than 64 has its size in its name.
        Path template = folder.resolve(SEGMENTS == 64 ? "template" : "template-" + SEGMENTS);
        long lastMillis = template(template);
        List<Pass> catchUps = new ArrayList<>();
        List<Pass> purges = new ArrayList<>();
        List<Pass> lookups = new ArrayList<>();
        String chosen = System.getenv().getOrDefault("HAWKEYE_BENCH_LOCKS_PASSES", "catchup,purge,lookups");
        for (int i = 0; i < REPEATS; i++) {
            if (chosen.contains("lookups")) {
                lookups.add(pass(folder, template, "lookups", setup -> () -> lookups(setup)));
            }
            if (chosen.contains("catchup")) {
                catchUps.add(pass(folder, template, "catchup", setup -> {
                    setup.database().transaction(connection -> {
                        new SegmentIndexRepository().reset(connection, setup.database().sql());
                        return null;
                    });
                    return () -> setup.index().catchUp(setup.harness().shard(), Integer.MAX_VALUE);
                }));
            }
            if (chosen.contains("purge")) {
                purges.add(pass(folder, template, "purge", setup -> {
                    Set<Integer> nether = setup.store().worlds(setup.harness().shard(), List.of()).entrySet()
                            .stream().filter(entry -> entry.getValue().name().equals(PURGED_WORLD))
                            .map(Map.Entry::getKey).collect(Collectors.toSet());
                    return () -> {
                        while (setup.store().purgeBatch(setup.harness().shard(), lastMillis + 1, nether, 10_000)
                                > 0) {
                            // one batch after another, like PurgeService
                        }
                    };
                }));
            }
        }
        String line = "archiveLocks segments=" + SEGMENTS + " segmentEvents=" + SEGMENT + " " + summary("catchUp",
                catchUps) + " " + summary("purge", purges) + " " + summary("lookups", lookups);
        Files.writeString(folder.resolve("report.txt"), line + System.lineSeparator(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /**
     * {@link #LOOKUP_THREADS} exact counts side by side for {@link #LOOKUP_MILLIS}, as the query pool runs them
     * (two players opening a lookup: page and count each): every count holds a pooled connection for its scan.
     */
    private static void lookups(@NotNull Setup setup) throws Exception {
        LookupQuery breaks = LookupQuery.at(new Area.Everywhere()).withActions(Set.of(Action.BLOCK_BREAK));
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LOOKUP_MILLIS);
        ExecutorService pool = Executors.newFixedThreadPool(LOOKUP_THREADS);
        try {
            List<Future<?>> counts = new ArrayList<>();
            for (int i = 0; i < LOOKUP_THREADS; i++) {
                counts.add(pool.submit(() -> {
                    while (System.nanoTime() < end) {
                        setup.store().count(setup.harness().shard(), breaks, new ShardScope.All());
                    }
                    return null;
                }));
            }
            for (Future<?> count : counts) {
                count.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** Builds the template once; returns the time of its newest event. */
    private static long template(@NotNull Path folder) throws Exception {
        Path done = folder.resolve("last-millis.txt");
        if (Files.exists(done)) {
            return Long.parseLong(Files.readString(done).trim());
        }
        Files.createDirectories(folder);
        SqliteHarness harness = SqliteHarness.open(folder);
        long last;
        try (ExecutorService pack = Executors.newFixedThreadPool(3)) {
            Setup setup = Setup.of(harness);
            ServerNode node = harness.register("survival", "survival");
            SyntheticServer server = new SyntheticServer(SEED, START, 2.0);
            IdAssigner ids = new IdAssigner();
            List<PendingEvent> numbered = new ArrayList<>();
            last = START;
            for (int segment = 0; segment < SEGMENTS; ) {
                List<PendingEvent> batch = new ArrayList<>(2_000);
                for (int i = 0; i < 2_000; i++) {
                    batch.add(server.next());
                }
                last = batch.getLast().epochMillis();
                ids.add(batch);
                numbered.addAll(ids.take(last, false));
                while (numbered.size() >= SEGMENT && segment < SEGMENTS) {
                    setup.store().writeArchived(harness.shard(), node, "survival",
                            List.copyOf(numbered.subList(0, SEGMENT)), pack);
                    numbered.subList(0, SEGMENT).clear();
                    segment++;
                }
            }
        } finally {
            harness.close();
        }
        Files.writeString(done, Long.toString(last));
        return last;
    }

    /** One pass on a fresh copy of the template while the writer thread writes. */
    private static @NotNull Pass pass(@NotNull Path folder, @NotNull Path template, @NotNull String name,
            @NotNull Prepare prepare) throws Exception {
        Path run = folder.resolve("run-" + name);
        Files.createDirectories(run);
        for (String file : List.of("hawkeye.db-wal", "hawkeye.db-shm")) {
            Files.deleteIfExists(run.resolve(file));
        }
        Files.copy(template.resolve("hawkeye.db"), run.resolve("hawkeye.db"), StandardCopyOption.REPLACE_EXISTING);
        SqliteHarness harness = SqliteHarness.open(run);
        try {
            Setup setup = Setup.of(harness);
            Work work = prepare.apply(setup);
            ServerNode node = harness.register("survival", "survival");
            EventClock clock = new EventClock(Clock.systemUTC());
            List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
            AtomicBoolean done = new AtomicBoolean();
            AtomicInteger failures = new AtomicInteger();
            ExecutorService writer = Executors.newSingleThreadExecutor();
            Future<?> writing = writer.submit(() -> {
                Actor actor = Actor.player(new UUID(7, 7), "writer");
                int x = 0;
                while (!done.get()) {
                    List<PendingEvent> batch = new ArrayList<>(WRITE_EVENTS);
                    for (int i = 0; i < WRITE_EVENTS; i++, x++) {
                        batch.add(new PendingEvent(clock.next(), "world", BlockPositions.pack(x % 1_000, 64, x / 1_000),
                                actor, Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, null));
                    }
                    long start = System.nanoTime();
                    try {
                        setup.store().write(harness.shard(), node, "survival", batch);
                    } catch (SQLException e) {
                        // SQLITE_BUSY: the lock was held past the busy timeout; the writer would retry later.
                        failures.incrementAndGet();
                    }
                    latencies.add(System.nanoTime() - start);
                    Thread.sleep(WRITE_GAP_MILLIS);
                }
                return null;
            });
            long start = System.nanoTime();
            try {
                work.run();
            } finally {
                done.set(true);
                writing.get(60, TimeUnit.SECONDS);
                writer.shutdownNow();
            }
            double seconds = (System.nanoTime() - start) / 1e9;
            List<Long> sorted = latencies.stream().sorted().toList();
            double maxMs = sorted.getLast() / 1e6;
            double p99Ms = sorted.get(Math.min(sorted.size() - 1, (int) Math.ceil(sorted.size() * 0.99) - 1)) / 1e6;
            return new Pass(seconds, maxMs, p99Ms, sorted.size(), failures.get(), digest(harness.database()));
        } finally {
            harness.close();
        }
    }

    /** What the archive and its index hold, independent of row order (the hot table is left out). */
    private static @NotNull String digest(@NotNull Database database) throws SQLException {
        return database.read(connection -> {
            List<String> rows = new ArrayList<>();
            for (String table : List.of(database.sql().tables().segment(), database.sql().tables().segmentFlag(),
                    database.sql().tables().regionSegment(), database.sql().tables().blockSegment(),
                    database.sql().tables().actorSegment(), database.sql().tables().textSegment(),
                    database.sql().tables().segmentIndex())) {
                try (Statement statement = connection.createStatement();
                        ResultSet result = statement.executeQuery("SELECT * FROM " + table)) {
                    ResultSetMetaData meta = result.getMetaData();
                    while (result.next()) {
                        MessageDigest row = sha256();
                        row.update(table.getBytes(StandardCharsets.UTF_8));
                        for (int column = 1; column <= meta.getColumnCount(); column++) {
                            byte[] bytes = result.getBytes(column);
                            row.update(bytes == null ? new byte[] {-1} : bytes);
                            row.update((byte) 0);
                        }
                        rows.add(HexFormat.of().formatHex(row.digest()));
                    }
                }
            }
            Collections.sort(rows);
            MessageDigest all = sha256();
            rows.forEach(row -> all.update(row.getBytes(StandardCharsets.UTF_8)));
            return HexFormat.of().formatHex(all.digest()).substring(0, 16) + "/" + rows.size();
        });
    }

    private static @NotNull MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static @NotNull String summary(@NotNull String name, @NotNull List<Pass> passes) {
        if (passes.isEmpty()) {
            return name + "=skipped";
        }
        return name + "Seconds=" + fmt(median(passes.stream().map(Pass::seconds).toList())) + " " + name
                + "WriterMaxMs=" + fmt(median(passes.stream().map(Pass::maxMs).toList())) + " " + name
                + "WriterP99Ms=" + fmt(median(passes.stream().map(Pass::p99Ms).toList())) + " " + name
                + "Writes=" + passes.stream().map(pass -> Integer.toString(pass.writes())).toList() + " " + name
                + "WriterFailures=" + passes.stream().map(pass -> Integer.toString(pass.failures())).toList() + " "
                + name
                + "Digest=" + passes.stream().map(Pass::digest).distinct().toList();
    }

    private static double median(@NotNull List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        return sorted.get(sorted.size() / 2);
    }

    private static @NotNull String fmt(double value) {
        return String.format("%.1f", value);
    }

    /** The storage objects of one database. */
    private record Setup(@NotNull SqliteHarness harness, @NotNull EventStore store, @NotNull SegmentIndex index) {

        private static @NotNull Setup of(@NotNull SqliteHarness harness) {
            SegmentRepository segments = new SegmentRepository();
            SegmentCache cache = new SegmentCache();
            SegmentIndex index = Archives.index(segments, cache, PlaceIndex.BUSY_SEGMENTS, PlaceChunk.EXACT_SEGMENTS);
            Archive archive = new Archive(new EventRepository(), segments, cache, index);
            EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                    new ActorRepository()), archive);
            return new Setup(harness, store, index);
        }

        private @NotNull Database database() {
            return harness.database();
        }
    }

    /** Sets a pass up on its copy and returns the work to measure. */
    @FunctionalInterface
    private interface Prepare {
        @NotNull Work apply(@NotNull Setup setup) throws Exception;
    }

    /** Work measured in a pass. */
    @FunctionalInterface
    private interface Work {
        void run() throws Exception;
    }

    /** One pass's figures. */
    private record Pass(double seconds, double maxMs, double p99Ms, int writes, int failures,
            @NotNull String digest) {
    }
}
