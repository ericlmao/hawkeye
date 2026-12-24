package gg.moonrise.hawkeye.core.storage.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.management.GarbageCollectionNotificationInfo;
import com.sun.management.ThreadMXBean;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.index.SegmentIndexRepository;
import gg.moonrise.hawkeye.core.repository.index.TextIndexRepository;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.SqliteFiles;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.archive.SegmentCache;
import gg.moonrise.hawkeye.core.storage.index.SegmentContent;
import gg.moonrise.hawkeye.core.storage.index.SegmentTexts;
import gg.moonrise.hawkeye.core.storage.index.TextGrams;
import gg.moonrise.hawkeye.core.storage.index.TextIndex;
import gg.moonrise.hawkeye.core.storage.index.TextRow;
import gg.moonrise.hawkeye.core.storage.index.place.SegmentPlaces;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.management.NotificationEmitter;
import javax.management.openmbean.CompositeData;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Opt-in ({@code HAWKEYE_BENCH_TEXT_PACK=<folder on disk>}): what adding one packed segment to the item text index
 * costs when the index is large. A template database holds {@code text_segment} rows for
 * {@code HAWKEYE_BENCH_TEXT_PACK_TRIGRAMS} trigrams (default 10,000; a list runs one size after another, so put
 * the one that may run out of heap last), each in {@link #PRESENT_PERCENT}% of
 * {@code HAWKEYE_BENCH_TEXT_PACK_SEGMENTS} segments (default 5,500) and there in one unit of {@link #UNITS}, so
 * every segment of a row keeps a unit mask. It is written once through {@link TextIndexRepository} with
 * {@link TextRow} bodies and copied for a run. A pass is one {@link TextIndex#apply} of a single new segment that
 * holds every trigram, in a transaction of its own (SQLite: {@code BEGIN IMMEDIATE}, so the transaction's time is
 * how long the write lock is held). Per pass it reports how many stored rows were decoded, the bytes the thread
 * allocated, the time of the apply and of the whole transaction, and the largest heap in use after a collection
 * during the pass; per run a SHA-256
 * over gram, newest and body of every row in gram order, before and after the passes (equal between two builds
 * that store the same rows), and the same digest of what the rows must become: each row before the passes decoded
 * on its own ({@link TextRow#fromBytes}), given the passes' segments and encoded again. Lines go to standard
 * output and to {@code report.txt} in the folder.
 * {@code HAWKEYE_BENCH_TEXT_PACK_PASSES} sets the passes (default 4), {@code HAWKEYE_BENCH_TEXT_PACK_LABEL} names
 * the run, and {@code HAWKEYE_BENCH_TEXT_PACK_OLDEST} is the oldest stored segment id the passes are given (default
 * 1, the first id of the template; 2 is a pack after a purge took the first segment, whose id most rows still
 * hold; a list runs each on a fresh copy; at most one more than the segments, so that a pass's segment is kept).
 */
@EnabledIfEnvironmentVariable(named = "HAWKEYE_BENCH_TEXT_PACK", matches = ".+")
public class TextIndexPackBenchmark {

    private static final int PRESENT_PERCENT = 77;
    private static final int UNITS = 16;
    private static final long SEED = 12_24;
    private static final long GRAM_STEP = 1_000_003L;
    private static final String BUILT = "built";

    @Test
    public void oneMoreSegmentJoinsEveryRow() throws Exception {
        Path folder = Path.of(System.getenv("HAWKEYE_BENCH_TEXT_PACK"));
        int segments = number("HAWKEYE_BENCH_TEXT_PACK_SEGMENTS", 5_500);
        int passes = number("HAWKEYE_BENCH_TEXT_PACK_PASSES", 4);
        String label = System.getenv().getOrDefault("HAWKEYE_BENCH_TEXT_PACK_LABEL", "run");
        AtomicLong afterCollection = new AtomicLong();
        watchCollections(afterCollection);
        List<String> outOfMemory = new ArrayList<>();
        for (String scale : System.getenv().getOrDefault("HAWKEYE_BENCH_TEXT_PACK_TRIGRAMS", "10000").split(",")) {
            int trigrams = Integer.parseInt(scale.trim());
            for (String id : System.getenv().getOrDefault("HAWKEYE_BENCH_TEXT_PACK_OLDEST", "1").split(",")) {
                long oldest = Long.parseLong(id.trim());
                if (oldest > segments + 1L) {
                    throw new IllegalArgumentException("HAWKEYE_BENCH_TEXT_PACK_OLDEST " + oldest
                            + " would remove the segment of the first pass, " + (segments + 1L));
                }
                Report report = new Report(folder.resolve("report.txt"), "textPack label=" + label + " segments="
                        + segments + " trigrams=" + trigrams + " oldest=" + oldest + " heapMiB="
                        + (Runtime.getRuntime().maxMemory() >> 20));
                if (!scale(folder, report, label, segments, trigrams, passes, oldest, afterCollection)) {
                    outOfMemory.add(trigrams + " trigrams, oldest " + oldest);
                }
            }
        }
        assertEquals(List.of(), outOfMemory, "runs whose pass ran out of heap");
    }

    /** The passes on a copy of the template of one size; {@code false} when a pass ran out of heap. */
    private static boolean scale(@NotNull Path folder, @NotNull Report report, @NotNull String label, int segments,
            int trigrams, int passes, long oldest, @NotNull AtomicLong afterCollection)
            throws IOException, SQLException {
        Path template = folder.resolve("template-" + segments + "-" + trigrams);
        template(template, segments, trigrams);
        Path run = folder.resolve("run-" + label + "-" + System.nanoTime());
        SqliteFiles.copy(template, run);
        try (SqliteHarness harness = SqliteHarness.open(run)) {
            Database database = harness.database();
            List<SegmentContent> contents = new ArrayList<>();
            for (int pass = 0; pass < passes; pass++) {
                contents.add(everyTrigram(segments + 1L + pass, trigrams));
            }
            String before = stored(database, contents, oldest);
            report.line("before " + before);
            TextIndex index = new TextIndex(new TextIndexRepository(), new SegmentIndexRepository(),
                    new SegmentRepository(), new SegmentCache());
            for (SegmentContent added : contents) {
                String pass = "pass=" + (added.segment() - segments - 1) + " segment=" + added.segment() + " ";
                String outcome;
                try {
                    outcome = pass(database, index, added, oldest, afterCollection);
                } catch (OutOfMemoryError e) {
                    outcome = null;
                }
                if (outcome == null) {
                    // Outside the catch block, so the rows the pass held are garbage by now.
                    report.line(pass + "outcome=OutOfMemoryError");
                    return false;
                }
                report.line(pass + outcome);
            }
            String after = stored(database, List.of(), oldest);
            report.line("after " + after);
            assertEquals(before.substring(before.lastIndexOf('=') + 1), after.substring(after.lastIndexOf('=') + 1),
                    "the rows are not the stored ones decoded, given the segments and encoded");
            return true;
        } finally {
            delete(run);
        }
    }

    /** One apply in its own transaction, measured on this thread. */
    private static @NotNull String pass(@NotNull Database database, @NotNull TextIndex index,
            @NotNull SegmentContent added, long oldest, @NotNull AtomicLong afterCollection) throws SQLException {
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        System.gc();
        long baseline = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        afterCollection.set(0);
        long collections = collections(GarbageCollectorMXBean::getCollectionCount);
        long collecting = collections(GarbageCollectorMXBean::getCollectionTime);
        long allocated = threads.getCurrentThreadAllocatedBytes();
        long[] applied = new long[1];
        long start = System.nanoTime();
        int decoded = database.transaction(connection -> {
            long from = System.nanoTime();
            int rows = index.apply(connection, database.sql(), List.of(added), oldest);
            applied[0] = System.nanoTime() - from;
            return rows;
        });
        long nanos = System.nanoTime() - start;
        allocated = threads.getCurrentThreadAllocatedBytes() - allocated;
        return String.format(Locale.ROOT, "outcome=ok decodedRows=%d allocatedBytes=%d allocatedGiB=%.3f "
                + "applyMillis=%d transactionMillis=%d collections=%d collectingMillis=%d heapBeforeMiB=%d "
                + "largestHeapAfterCollectionMiB=%d",
                decoded, allocated, allocated / (double) (1L << 30), applied[0] / 1_000_000, nanos / 1_000_000,
                collections(GarbageCollectorMXBean::getCollectionCount) - collections,
                collections(GarbageCollectorMXBean::getCollectionTime) - collecting, baseline >> 20,
                afterCollection.get() >> 20);
    }

    /** A segment of {@link #UNITS} units newer than every stored one, holding every trigram in one unit. */
    private static @NotNull SegmentContent everyTrigram(long segment, int trigrams) {
        Random random = new Random(SEED + segment);
        long[] grams = new long[trigrams];
        long[] units = new long[trigrams];
        for (int i = 0; i < trigrams; i++) {
            grams[i] = gram(i);
            units[i] = TextGrams.unitBit(random.nextInt(UNITS));
        }
        return new SegmentContent(SegmentPlaces.builder(segment).build(), new int[0],
                new SegmentTexts(grams, units, UNITS));
    }

    /** Writes the template once: a row per trigram, built decoded and stored as {@link TextRow#toBytes} gives it. */
    private static void template(@NotNull Path template, int segments, int trigrams) throws IOException, SQLException {
        if (Files.exists(template.resolve(BUILT))) {
            return;
        }
        delete(template);
        Files.createDirectories(template);
        TextIndexRepository repository = new TextIndexRepository();
        Random random = new Random(SEED);
        try (SqliteHarness harness = SqliteHarness.open(template)) {
            Database database = harness.database();
            for (int from = 0; from < trigrams; from += TextIndexRepository.WRITE_BATCH) {
                List<TextIndexRepository.Row> rows = new ArrayList<>();
                for (int i = from; i < Math.min(trigrams, from + TextIndexRepository.WRITE_BATCH); i++) {
                    TextRow row = TextRow.empty();
                    for (long segment = 1; segment <= segments; segment++) {
                        if (random.nextInt(100) < PRESENT_PERCENT) {
                            row.add(segment, TextGrams.unitBit(random.nextInt(UNITS)), UNITS);
                        }
                    }
                    if (row.isEmpty()) {
                        // With a handful of segments chance leaves a trigram out; the digests compare stored rows.
                        row.add(1, TextGrams.unitBit(0), UNITS);
                    }
                    rows.add(new TextIndexRepository.Row(gram(i), row.segments().max(), row.toBytes()));
                }
                database.transaction(connection -> {
                    repository.write(connection, database.sql(), rows);
                    return true;
                });
            }
            database.read(connection -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("PRAGMA wal_checkpoint(TRUNCATE)");
                }
                return true;
            });
        }
        Files.writeString(template.resolve(BUILT), segments + " " + trigrams, StandardCharsets.UTF_8);
    }

    /**
     * The rows stored: how many, their body bytes, and a SHA-256 over gram, newest and body in gram order. With
     * segments still to come, also the digest the rows must have after them: every row decoded on its own, given
     * the segments in order, trimmed and encoded again.
     */
    private static @NotNull String stored(@NotNull Database database, @NotNull List<SegmentContent> later,
            long oldest) throws SQLException {
        return database.read(connection -> {
            MessageDigest digest = sha256();
            MessageDigest expected = sha256();
            long rows = 0;
            long bytes = 0;
            try (PreparedStatement statement = connection.prepareStatement("SELECT gram, newest, body FROM "
                    + database.sql().tables().textSegment() + " ORDER BY gram");
                    ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    long gram = result.getLong(1);
                    byte[] body = result.getBytes(3);
                    update(digest, gram, result.getLong(2), body);
                    rows++;
                    bytes += body.length;
                    if (!later.isEmpty()) {
                        TextRow row = TextRow.fromBytes(body);
                        int index = (int) (gram / GRAM_STEP - 1);
                        for (SegmentContent content : later) {
                            row.add(content.segment(), content.texts().units()[index], content.texts().unitCount());
                        }
                        row.dropBelow(oldest);
                        update(expected, gram, row.segments().max(), row.toBytes());
                    }
                }
            }
            String text = String.format(Locale.ROOT, "rows=%d bodyBytes=%d bodyMiB=%.1f sha256=%s", rows, bytes,
                    bytes / (double) (1 << 20), HexFormat.of().formatHex(digest.digest()));
            return later.isEmpty() ? text : text + " expectedAfterSha256=" + HexFormat.of().formatHex(
                    expected.digest());
        });
    }

    private static void update(@NotNull MessageDigest digest, long gram, long newest, byte @NotNull [] body) {
        digest.update(ByteBuffer.allocate(20).putLong(gram).putLong(newest).putInt(body.length).array());
        digest.update(body);
    }

    /** Keeps the largest heap in use right after a collection (what was live then). */
    private static void watchCollections(@NotNull AtomicLong largest) {
        Set<String> heapPools = ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> pool.getType() == MemoryType.HEAP).map(MemoryPoolMXBean::getName)
                .collect(Collectors.toSet());
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (collector instanceof NotificationEmitter emitter) {
                emitter.addNotificationListener((notification, handback) -> {
                    if (!GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION.equals(
                            notification.getType())) {
                        return;
                    }
                    Map<String, MemoryUsage> after = GarbageCollectionNotificationInfo.from(
                            (CompositeData) notification.getUserData()).getGcInfo().getMemoryUsageAfterGc();
                    long used = after.entrySet().stream().filter(entry -> heapPools.contains(entry.getKey()))
                            .mapToLong(entry -> entry.getValue().getUsed()).sum();
                    largest.accumulateAndGet(used, Math::max);
                }, null, null);
            }
        }
    }

    private static long collections(@NotNull ToLongFunction<GarbageCollectorMXBean> figure) {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(figure).filter(value -> value > 0)
                .sum();
    }

    private static long gram(int index) {
        return (index + 1L) * GRAM_STEP;
    }

    private static int number(@NotNull String name, int fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : Integer.parseInt(value.trim());
    }

    private static @NotNull MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void delete(@NotNull Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    /** Lines of one run: printed and appended to a file, each after the run's heading. */
    private record Report(@NotNull Path file, @NotNull String heading) {

        private void line(@NotNull String text) throws IOException {
            String line = heading + " " + text;
            System.out.println(line);
            Files.createDirectories(file.getParent());
            Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        }
    }
}
