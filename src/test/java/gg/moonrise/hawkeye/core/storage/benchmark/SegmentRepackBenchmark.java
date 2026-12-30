package gg.moonrise.hawkeye.core.storage.benchmark;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.core.repository.archive.FlagOrdinals;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.core.storage.segment.PackedSegment;
import gg.moonrise.hawkeye.core.storage.segment.Palettes;
import gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures;
import gg.moonrise.hawkeye.core.storage.segment.SegmentHeader;
import gg.moonrise.hawkeye.core.storage.segment.Segments;
import gg.moonrise.hawkeye.core.storage.segment.SharedColumns;
import gg.moonrise.hawkeye.core.storage.segment.SharedFrame;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Executor;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/**
 * Opt-in benchmark of the archive format on real segments: reads a stratified sample of the segments of a kept
 * database (read-only), decodes them, encodes their rows again with this build's format, and reports the bytes of
 * every part (header, time, node, rank and palette frames, unit scalars, unit payloads), the encoding time (one
 * thread, zstd, as the archiver packs), and the time to decode the shared frames, every row, and to match and
 * count filters of the shapes lookups use (a busy block, the chunks around it, the busiest actor, the commonest
 * action, rolled-back rows). Run it with two builds, alternating, to compare formats on the same rows; the
 * re-encoded rows are checked against the stored ones.
 *
 * <p>{@code HAWKEYE_BENCH_REPACK=<hawkeye.db>} (opened read-only), {@code HAWKEYE_BENCH_REPACK_SEGMENTS} (how many
 * segments, spread evenly over the ids; 10 by default), {@code HAWKEYE_BENCH_REPACK_OUT=<folder>}: results are
 * appended to {@code segment-repack.tsv} there. Use {@code HAWKEYE_TEST_HEAP=4g}.
 */
@Order(2)
public class SegmentRepackBenchmark {

    private static final Executor DIRECT = Runnable::run;

    @Test
    public void repackRealSegments() throws Exception {
        String database = System.getenv("HAWKEYE_BENCH_REPACK");
        assumeTrue(database != null && !database.isBlank(), "HAWKEYE_BENCH_REPACK is not set");
        int sample = Integer.parseInt(System.getenv().getOrDefault("HAWKEYE_BENCH_REPACK_SEGMENTS", "10"));
        Path out = Path.of(System.getenv().getOrDefault("HAWKEYE_BENCH_REPACK_OUT", "build/bench"));
        Files.createDirectories(out);
        BenchResults results = new BenchResults(out.resolve("segment-repack.tsv"));
        String label = Path.of(database).getParent().getFileName() + " ";

        long[] totals = new long[9];
        long encodeNanos = 0;
        double sharedMillis = 0;
        double decodeMillis = 0;
        Map<String, Double> matchMillis = new LinkedHashMap<>();
        long events = 0;
        Properties readOnly = new Properties();
        readOnly.setProperty("open_mode", "1");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database, readOnly)) {
            for (long id : sampleIds(connection, sample)) {
                Stored stored = read(connection, id);
                SegmentHeader original = SegmentHeader.parse(stored.header());
                List<EventRow> rows = Segments.decode(original, stored.body(), stored.rolledBack());
                List<Integer> worlds = original.worlds();
                long start = System.nanoTime();
                PackedSegment packed = Segments.encode(rows, worlds, DIRECT);
                encodeNanos += System.nanoTime() - start;
                SegmentHeader header = SegmentHeader.parse(packed.header());
                byte[] body = packed.body();
                SegmentFixtures.assertRows(rows, Segments.decode(header, body, packed.rolledBack()));
                events += rows.size();
                add(totals, header, packed);

                byte[] sharedBytes = slice(body, header.shared());
                sharedMillis += median(() -> Segments.shared(header, sharedBytes).ids().length);
                decodeMillis += median(() -> Segments.decode(header, body, packed.rolledBack()).size());
                SharedColumns shared = Segments.shared(header, sharedBytes);
                Palettes palettes = Segments.palettes(header, slice(body, header.palettes()));
                for (Map.Entry<String, EventFilter> entry : filters(rows).entrySet()) {
                    EventFilter filter = entry.getValue();
                    int[] units = header.units(filter);
                    List<byte[]> frames = new ArrayList<>(units.length);
                    for (int unit : units) {
                        frames.add(slice(body, header.unit(unit)));
                    }
                    double millis = median(() -> Segments.match(header, filter, Optional.of(palettes), units,
                            frames, packed.rolledBack()).count(shared, filter::matchesId));
                    matchMillis.merge(entry.getKey(), millis, Double::sum);
                }
            }
        }
        String[] parts = {"header", "time frame", "node frame", "rank frame", "palette frame", "unit scalars",
            "unit payloads", "body", "total"};
        for (int i = 0; i < parts.length; i++) {
            results.note(label + "bytes: " + parts[i], totals[i] + String.format(" (%.4f B/event)",
                    totals[i] / (double) events));
        }
        results.note(label + "events", Long.toString(events));
        results.note(label + "ms: encode (one thread, zstd)", String.format("%.1f", encodeNanos / 1e6));
        results.note(label + "ms: decode shared frames", String.format("%.2f", sharedMillis));
        results.note(label + "ms: decode every row", String.format("%.2f", decodeMillis));
        for (Map.Entry<String, Double> entry : matchMillis.entrySet()) {
            results.note(label + "ms: match and count " + entry.getKey(), String.format("%.3f", entry.getValue()));
        }
    }

    /** The median of up to five timed runs after one untimed one, in milliseconds. */
    private static double median(@NotNull BenchResults.Work work) throws Exception {
        long sink = work.run();
        double[] times = new double[BenchResults.rounds(5)];
        for (int i = 0; i < times.length; i++) {
            long start = System.nanoTime();
            sink += work.run();
            times[i] = (System.nanoTime() - start) / 1e6;
        }
        Arrays.sort(times);
        return sink == Long.MIN_VALUE ? -1 : times[times.length / 2];
    }

    private static void add(long @NotNull [] totals, @NotNull SegmentHeader header, @NotNull PackedSegment packed) {
        totals[0] += packed.header().length;
        totals[1] += header.frameLength(SharedFrame.TIME);
        totals[2] += header.frameLength(SharedFrame.NODE);
        totals[3] += header.frameLength(SharedFrame.RANK);
        totals[4] += header.frameLength(SharedFrame.PALETTES);
        for (int u = 0; u < header.unitCount(); u++) {
            totals[5] += header.unitInfo(u).scalarLength();
            totals[6] += header.unitInfo(u).payloadLength();
        }
        totals[7] += packed.body().length;
        totals[8] += packed.header().length + packed.body().length;
    }

    /** Segment ids spread evenly over the database's. */
    private static @NotNull List<Long> sampleIds(@NotNull Connection connection, int sample) throws SQLException {
        List<Long> all = new ArrayList<>();
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT id FROM hawkeye_segment ORDER BY id")) {
            while (rows.next()) {
                all.add(rows.getLong(1));
            }
        }
        List<Long> out = new ArrayList<>();
        for (int i = 0; i < Math.min(sample, all.size()); i++) {
            out.add(all.get((int) ((long) i * all.size() / Math.min(sample, all.size()))));
        }
        return out;
    }

    private static @NotNull Stored read(@NotNull Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT s.header, s.body, f.ordinals FROM "
                + "hawkeye_segment s LEFT JOIN hawkeye_segment_flag f ON f.segment = s.id WHERE s.id = ?")) {
            statement.setLong(1, id);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                byte[] flags = rows.getBytes(3);
                return new Stored(rows.getBytes(1), rows.getBytes(2), flags == null ? new int[0]
                        : FlagOrdinals.decode(flags));
            }
        }
    }

    /** Filters of the shapes lookups use, aimed at the segment's busiest block and actor and commonest action. */
    private static @NotNull Map<String, EventFilter> filters(@NotNull List<EventRow> rows) {
        Map<Long, Integer> places = new HashMap<>();
        Map<Integer, Integer> actors = new HashMap<>();
        Map<Integer, Integer> actions = new HashMap<>();
        EventRow busiest = rows.getFirst();
        int busiestCount = 0;
        for (EventRow row : rows) {
            int count = places.merge(row.world() * 31L + row.position(), 1, Integer::sum);
            if (count > busiestCount) {
                busiestCount = count;
                busiest = row;
            }
            actors.merge(row.actor(), 1, Integer::sum);
            actions.merge(row.action(), 1, Integer::sum);
        }
        int actor = actors.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        int action = actions.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        int world = busiest.world();
        long position = busiest.position();
        int x = BlockPositions.x(position);
        int z = BlockPositions.z(position);
        List<EventFilter.WorldRange> box = BlockPositions.blockRanges(x - 8, z - 8, x + 8, z + 8).stream()
                .map(range -> EventFilter.WorldRange.of(world, range.from(), range.to())).toList();
        Map<String, EventFilter> out = new LinkedHashMap<>();
        out.put("busiest block", filter(List.of(EventFilter.WorldRange.of(world, position, position)), Set.of(),
                Set.of(), RollbackState.ANY));
        out.put("chunks around it", filter(box, Set.of(), Set.of(), RollbackState.ANY));
        out.put("busiest actor", filter(List.of(), Set.of(actor), Set.of(), RollbackState.ANY));
        out.put("commonest action", filter(List.of(), Set.of(), Set.of(action), RollbackState.ANY));
        out.put("busiest actor and action", filter(List.of(), Set.of(actor), Set.of(action), RollbackState.ANY));
        out.put("rolled back", filter(List.of(), Set.of(), Set.of(), RollbackState.ROLLED_BACK));
        return out;
    }

    private static @NotNull EventFilter filter(@NotNull List<EventFilter.WorldRange> positions,
            @NotNull Set<Integer> actors, @NotNull Set<Integer> actions, @NotNull RollbackState state) {
        return new EventFilter(0, Long.MAX_VALUE, Set.of(), positions, EventFilter.Bounds.NONE, Set.of(), actors,
                Set.of(), actions, Set.of(), Set.of(), state);
    }

    private static byte @NotNull [] slice(byte @NotNull [] body, @NotNull ByteRange range) {
        return Arrays.copyOfRange(body, range.offset(), range.offset() + range.length());
    }

    /** A stored segment. */
    private record Stored(byte @NotNull [] header, byte @NotNull [] body, int @NotNull [] rolledBack) {
    }
}
