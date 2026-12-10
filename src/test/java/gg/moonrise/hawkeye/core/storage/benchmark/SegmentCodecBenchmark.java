package gg.moonrise.hawkeye.core.storage.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.core.storage.segment.PackedSegment;
import gg.moonrise.hawkeye.core.storage.segment.Palettes;
import gg.moonrise.hawkeye.core.storage.segment.SegmentHeader;
import gg.moonrise.hawkeye.core.storage.segment.SegmentMatch;
import gg.moonrise.hawkeye.core.storage.segment.Segments;
import gg.moonrise.hawkeye.core.storage.segment.SharedColumns;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.util.codec.binary.Compression;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.Executor;
import java.util.function.LongPredicate;
import java.util.stream.IntStream;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

/**
 * Opt-in benchmark of archive format 2 in memory, without a database: encoding a segment of 262,144 events of a
 * synthetic server (the columns alone, frames stored raw; and with zstd, as the archiver does), decoding its
 * shared frames, decoding every row, and matching filters against its units (column rules, then rows or counts).
 * A second segment numbers the same events on three nodes with ranks the writer would not give, so the node and
 * rank columns are written too. The digests of both segments (header, body, rolled-back ordinals, row units) are
 * recorded: two builds that store the same bytes record the same digests.
 *
 * <p>Run with {@code HAWKEYE_BENCH_SEGMENT=<folder on disk>} and {@code HAWKEYE_TEST_HEAP=3g}; results are
 * appended to {@code segment-codec.tsv} in that folder, one line per measurement (name, median ms, runs, note).
 */
public class SegmentCodecBenchmark {

    /** Events per segment, as the archiver packs them by default. */
    public static final int EVENTS = 262_144;

    private static final long START = EventIds.EPOCH_MILLIS + Duration.ofDays(600).toMillis();
    private static final long SEED = 12_10;
    private static final Executor DIRECT = Runnable::run;

    @Test
    public void encodeAndReadASegment() throws Exception {
        String directory = System.getenv("HAWKEYE_BENCH_SEGMENT");
        assumeTrue(directory != null && !directory.isBlank(), "HAWKEYE_BENCH_SEGMENT is not set");
        Path folder = Path.of(directory);
        Files.createDirectories(folder);
        BenchResults results = new BenchResults(folder.resolve("segment-codec.tsv"));
        List<EventRow> rows = rows(EVENTS, SEED);
        List<EventRow> spread = onThreeNodes(rows);
        List<Integer> worlds = List.of(1, 2, 3);

        results.note("digest stored frames", digest(Segments.encode(rows, worlds, DIRECT, Compression.STORED)));
        results.note("digest stored frames, three nodes", digest(Segments.encode(spread, worlds, DIRECT,
                Compression.STORED)));
        PackedSegment packed = Segments.encode(rows, worlds, DIRECT, Compression.ZSTD);
        results.note("digest zstd", digest(packed));
        results.note("digest zstd, three nodes", digest(Segments.encode(spread, worlds, DIRECT, Compression.ZSTD)));

        List<PendingEvent> captured = captured(EVENTS, SEED);
        MessageDigest stamps = BenchResults.sha256();
        number(captured).forEach(event -> stamps.update(ByteBuffer.allocate(Long.BYTES).putLong(event.stamp())
                .array()));
        results.note("digest numbered stamps", BenchResults.hex(stamps));
        results.median("number 262144 events", 3, 15, () -> number(captured).size());
        results.median("encode 262144 rows, frames stored", 3, 9,
                () -> Segments.encode(rows, worlds, DIRECT, Compression.STORED).body().length);
        results.median("encode 262144 rows on three nodes, frames stored", 3, 9,
                () -> Segments.encode(spread, worlds, DIRECT, Compression.STORED).body().length);
        results.median("encode 262144 rows, zstd", 1, 3,
                () -> Segments.encode(rows, worlds, DIRECT, Compression.ZSTD).body().length);

        SegmentHeader header = SegmentHeader.parse(packed.header());
        byte[] body = packed.body();
        byte[] sharedBytes = slice(body, header.shared());
        results.median("decode shared frames", 5, 21, () -> Segments.shared(header, sharedBytes).ids().length);
        PackedSegment spreadPacked = Segments.encode(spread, worlds, DIRECT, Compression.ZSTD);
        SegmentHeader spreadHeader = SegmentHeader.parse(spreadPacked.header());
        byte[] spreadShared = slice(spreadPacked.body(), spreadHeader.shared());
        results.median("decode shared frames, three nodes", 5, 21,
                () -> Segments.shared(spreadHeader, spreadShared).ids().length);
        results.median("decode every row", 2, 9,
                () -> Segments.decode(header, body, packed.rolledBack()).size());

        SharedColumns shared = Segments.shared(header, sharedBytes);
        Palettes palettes = Segments.palettes(header, slice(body, header.palettes()));
        for (Map.Entry<String, EventFilter> entry : filters(rows).entrySet()) {
            EventFilter filter = entry.getValue();
            int[] units = header.units(filter);
            List<byte[]> frames = new ArrayList<>(units.length);
            for (int unit : units) {
                frames.add(slice(body, header.unit(unit)));
            }
            LongPredicate idRule = filter::matchesId;
            results.median("match and count: " + entry.getKey(), 3, 15,
                    () -> Segments.match(header, filter, Optional.of(palettes), units, frames, packed.rolledBack())
                            .count(shared, idRule));
            results.median("match and build rows: " + entry.getKey(), 3, 15, () -> {
                SegmentMatch match = Segments.match(header, filter, Optional.of(palettes), units, frames,
                        packed.rolledBack());
                return match.rows(shared, idRule).size();
            });
        }
    }

    /** Filters of the shapes lookups use, aimed at the busiest block, chunk and actor of the rows. */
    private static @NotNull Map<String, EventFilter> filters(@NotNull List<EventRow> rows) {
        Map<Long, Integer> places = new HashMap<>();
        Map<Integer, Integer> actors = new HashMap<>();
        EventRow busiest = rows.getFirst();
        int busiestCount = 0;
        for (EventRow row : rows) {
            int count = places.merge(row.world() * 31L + row.position(), 1, Integer::sum);
            if (count > busiestCount) {
                busiestCount = count;
                busiest = row;
            }
            actors.merge(row.actor(), 1, Integer::sum);
        }
        int actor = actors.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        int world = busiest.world();
        long position = busiest.position();
        int x = BlockPositions.x(position);
        int z = BlockPositions.z(position);
        List<EventFilter.WorldRange> box = BlockPositions.blockRanges(x - 8, z - 8, x + 8, z + 8).stream()
                .map(range -> EventFilter.WorldRange.of(world, range.from(), range.to())).toList();
        Map<String, EventFilter> out = new LinkedHashMap<>();
        out.put("busiest block", filter(List.of(EventFilter.WorldRange.of(world, position, position)), Set.of(),
                Set.of()));
        out.put("chunks around the busiest block", filter(box, Set.of(), Set.of()));
        out.put("busiest actor", filter(List.of(), Set.of(actor), Set.of()));
        out.put("block breaks", filter(List.of(), Set.of(), Set.of(Action.BLOCK_BREAK.code())));
        out.put("everything", EventFilter.everything(0, Long.MAX_VALUE));
        return out;
    }

    private static @NotNull EventFilter filter(@NotNull List<EventFilter.WorldRange> positions,
            @NotNull Set<Integer> actors, @NotNull Set<Integer> actions) {
        return new EventFilter(0, Long.MAX_VALUE, Set.of(), positions, EventFilter.Bounds.NONE, Set.of(), actors,
                Set.of(), actions, Set.of(), Set.of(), RollbackState.ANY);
    }

    /**
     * A synthetic server's events numbered by {@link IdAssigner}, with dictionary ids given in order of first
     * appearance (one in 97 rolled back).
     *
     * @param count how many
     * @param seed  the server's seed
     * @return the rows
     */
    public static @NotNull List<EventRow> rows(int count, long seed) {
        List<PendingEvent> numbered = number(captured(count + 4_096, seed));
        Map<String, Integer> worlds = new HashMap<>();
        Map<String, Integer> actors = new HashMap<>();
        Map<String, Integer> types = new HashMap<>();
        List<EventRow> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            PendingEvent event = numbered.get(i);
            int world = worlds.computeIfAbsent(event.world(), key -> worlds.size() + 1);
            int actor = actors.computeIfAbsent(event.actor().key(), key -> actors.size() + 1);
            int subject = event.subject().isEmpty() ? 0 : types.computeIfAbsent(event.subject(),
                    key -> types.size() + 1);
            int secondary = event.secondary() == null ? 0 : types.computeIfAbsent(event.secondary(),
                    key -> types.size() + 1);
            rows.add(new EventRow(EventIds.fromStamp(event.stamp(), 1), world, event.position(), actor,
                    event.action().code(), subject, secondary, Math.max(0, event.amount()),
                    i % 97 == 0 ? EventRow.ROLLED_BACK : 0, event.data()));
        }
        assertEquals(3, worlds.size(), "the synthetic server has three worlds");
        return rows;
    }

    /** A synthetic server's events as captured, with capture stamps (not numbered yet). */
    private static @NotNull List<PendingEvent> captured(int count, long seed) {
        SyntheticServer server = new SyntheticServer(seed, START, 50.0);
        List<PendingEvent> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(server.next());
        }
        return out;
    }

    /** Numbers captured events as the writer does, in batches of 2,000, taking closed slots after each. */
    private static @NotNull List<PendingEvent> number(@NotNull List<PendingEvent> captured) {
        IdAssigner ids = new IdAssigner();
        List<PendingEvent> numbered = new ArrayList<>(captured.size());
        for (int from = 0; from < captured.size(); from += 2_000) {
            List<PendingEvent> batch = captured.subList(from, Math.min(captured.size(), from + 2_000));
            ids.add(batch);
            numbered.addAll(ids.take(batch.getLast().epochMillis(), false));
        }
        numbered.addAll(ids.take(Long.MAX_VALUE / 2, true));
        return numbered;
    }

    /** The same rows spread over three nodes, keeping each slot's ranks: the rank column is then not empty. */
    private static @NotNull List<EventRow> onThreeNodes(@NotNull List<EventRow> rows) {
        SplittableRandom random = new SplittableRandom(SEED);
        return rows.stream().map(row -> new EventRow(EventIds.fromSlot(EventIds.slot(row.id()), 1 + random.nextInt(3),
                EventIds.rank(row.id())), row.world(), row.position(), row.actor(), row.action(), row.subject(),
                row.secondary(), row.amount(), row.flags(), row.data())).toList();
    }

    private static byte @NotNull [] slice(byte @NotNull [] body, @NotNull ByteRange range) {
        return Arrays.copyOfRange(body, range.offset(), range.offset() + range.length());
    }

    private static @NotNull String digest(@NotNull PackedSegment segment) {
        MessageDigest digest = BenchResults.sha256();
        digest.update(segment.header());
        digest.update(segment.body());
        BenchResults.update(digest, segment.rolledBack());
        BenchResults.update(digest, segment.rowUnits());
        BenchResults.update(digest, IntStream.of(segment.events()).toArray());
        return segment.header().length + "+" + segment.body().length + " bytes " + BenchResults.hex(digest);
    }
}
