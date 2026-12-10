package gg.moonrise.hawkeye.core.storage.segment;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.event.EventOrder;
import gg.moonrise.hawkeye.util.codec.binary.ByteWriter;
import gg.moonrise.hawkeye.util.codec.binary.Compression;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.stream.IntStream;
import org.jetbrains.annotations.NotNull;

/**
 * The format 2 writer of earlier builds (their {@code SegmentEncoder} and {@code UnitColumns}), kept for tests
 * only: the build writes format 3 and reads both, so tests build format 2 segments with this. With stored frames
 * its bytes equal what the last format 2 build wrote ({@code FormatTwoReadTest} checks a digest of them); zstd
 * frames differ only in that they no longer carry the optional content size.
 */
public final class FormatTwoSegments {

    private static final Comparator<Keyed> STORED_ORDER = Comparator.comparingInt(Keyed::group)
            .thenComparingInt(Keyed::worldRank)
            .thenComparingLong(Keyed::position)
            .thenComparingLong(Keyed::id);

    private final int codec;
    private final Executor executor;
    private final EventRow[] rows;
    /** Per stored row: its index in the input. */
    private final int[] inputIndexes;
    private final int[] worldIndexes;
    private final int[] worlds;
    private final int unplaced;

    private FormatTwoSegments(@NotNull List<EventRow> input, @NotNull List<Integer> worldOrder, int codec,
            @NotNull Executor executor) {
        this.codec = codec;
        this.executor = executor;
        if (input.isEmpty()) {
            throw new IllegalArgumentException("a segment needs at least one event");
        }
        if (input.size() > SegmentHeader.MAX_EVENTS) {
            throw new IllegalArgumentException("a segment holds at most " + SegmentHeader.MAX_EVENTS + " events");
        }
        int[] order = worldOrder.stream().mapToInt(Integer::intValue).toArray();
        int[] sortedWorlds = order.clone();
        Arrays.sort(sortedWorlds);
        int[] rankOfSorted = new int[order.length];
        for (int i = 0; i < order.length; i++) {
            rankOfSorted[Arrays.binarySearch(sortedWorlds, order[i])] = i;
        }
        for (int i = 1; i < sortedWorlds.length; i++) {
            if (sortedWorlds[i] == sortedWorlds[i - 1]) {
                throw new IllegalArgumentException("world " + sortedWorlds[i] + " is twice in the world order");
            }
        }
        List<Keyed> keyed = new ArrayList<>(input.size());
        int[] inputRanks = new int[input.size()];
        int unplacedRows = 0;
        for (int index = 0; index < input.size(); index++) {
            EventRow row = input.get(index);
            validate(row);
            int found = Arrays.binarySearch(sortedWorlds, row.world());
            if (found < 0) {
                throw new IllegalArgumentException("world " + row.world() + " of event " + row.id()
                        + " is not in the world order");
            }
            inputRanks[index] = rankOfSorted[found];
            boolean placed = EventOrder.byPlace(row.action());
            unplacedRows += placed ? 0 : 1;
            keyed.add(placed ? new Keyed(row, 1, inputRanks[index], row.position(), row.id(), index)
                    : new Keyed(row, 0, 0, 0, row.id(), index));
        }
        keyed.sort(STORED_ORDER);
        this.unplaced = unplacedRows;
        this.rows = new EventRow[keyed.size()];
        this.inputIndexes = new int[keyed.size()];
        boolean[] present = new boolean[order.length];
        int[] worldRanks = new int[rows.length];
        for (int i = 0; i < rows.length; i++) {
            Keyed entry = keyed.get(i);
            rows[i] = entry.row();
            inputIndexes[i] = entry.input();
            worldRanks[i] = inputRanks[entry.input()];
            present[worldRanks[i]] = true;
        }
        int[] headerIndexOfRank = new int[order.length];
        int presentCount = 0;
        for (int rank = 0; rank < order.length; rank++) {
            headerIndexOfRank[rank] = present[rank] ? presentCount++ : -1;
        }
        this.worlds = new int[presentCount];
        for (int rank = 0; rank < order.length; rank++) {
            if (present[rank]) {
                worlds[headerIndexOfRank[rank]] = order[rank];
            }
        }
        this.worldIndexes = new int[rows.length];
        for (int i = 0; i < rows.length; i++) {
            worldIndexes[i] = headerIndexOfRank[worldRanks[i]];
        }
    }

    /**
     * Encodes rows as format 2 on the calling thread, with zstd when it loads (else deflate).
     *
     * @param rows       the events, in any order
     * @param worldOrder the world order; every row's world must be in it
     * @return the segment
     */
    public static @NotNull PackedSegment encode(@NotNull List<EventRow> rows, @NotNull List<Integer> worldOrder) {
        return encode(rows, worldOrder, Compression.zstdAvailable() ? Compression.ZSTD : Compression.DEFLATE,
                Runnable::run);
    }

    /**
     * Encodes rows as format 2.
     *
     * @param rows       the events, in any order
     * @param worldOrder the world order; every row's world must be in it
     * @param codec      the frame codec ({@link Compression#ZSTD} or {@link Compression#DEFLATE})
     * @param executor   where frames are compressed
     * @return the segment
     */
    public static @NotNull PackedSegment encode(@NotNull List<EventRow> rows, @NotNull List<Integer> worldOrder,
            int codec, @NotNull Executor executor) {
        return new FormatTwoSegments(rows, worldOrder, codec, executor).encode();
    }

    private @NotNull PackedSegment encode() {
        int count = rows.length;
        long[] ids = new long[count];
        long baseSlot = Long.MAX_VALUE;
        long lastSlot = Long.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            ids[i] = rows[i].id();
            long slot = EventIds.slot(ids[i]);
            baseSlot = Math.min(baseSlot, slot);
            lastSlot = Math.max(lastSlot, slot);
        }
        long[] sortedIds = ids.clone();
        Arrays.sort(sortedIds);
        for (int i = 1; i < count; i++) {
            if (sortedIds[i] == sortedIds[i - 1]) {
                throw new IllegalArgumentException("event id " + sortedIds[i] + " appears twice");
            }
        }
        IntTable nodeCounts = new IntTable();
        IntTable actorCounts = new IntTable();
        IntTable typeCounts = new IntTable();
        for (int i = 0; i < count; i++) {
            EventRow row = rows[i];
            nodeCounts.increment(EventIds.node(ids[i]));
            actorCounts.increment(row.actor());
            if (row.subject() != 0) {
                typeCounts.increment(row.subject());
            }
            if (row.secondary() != 0) {
                typeCounts.increment(row.secondary());
            }
        }
        int[] nodes = sortedKeys(nodeCounts);
        int[] actors = sortedKeys(actorCounts);
        int[] actorPalette = byFrequency(actorCounts);
        int[] typePalette = byFrequency(typeCounts);

        List<CompletableFuture<byte[]>> shared = new ArrayList<>();
        shared.add(compress(timeColumn(ids, baseSlot)));
        shared.add(nodes.length > 1 ? compress(nodeColumn(ids, nodes)) : CompletableFuture.completedFuture(new byte[0]));
        byte[] rankColumn = rankColumn(ids, baseSlot, lastSlot - baseSlot, nodes);
        shared.add(rankColumn.length > 0 ? compress(rankColumn) : CompletableFuture.completedFuture(new byte[0]));
        shared.add(compress(palettes(actorPalette, typePalette)));

        List<UnitParts> units = new ArrayList<>();
        cut(0, unplaced, false, units, actors, actorPalette, typePalette, ids, baseSlot);
        cut(unplaced, count, true, units, actors, actorPalette, typePalette, ids, baseSlot);

        byte[][] sharedFrames = shared.stream().map(FormatTwoSegments::join).toArray(byte[][]::new);
        int[] sharedLengths = Arrays.stream(sharedFrames).mapToInt(frame -> frame.length).toArray();
        ByteWriter body = new ByteWriter(64 + count * 2);
        Arrays.stream(sharedFrames).forEach(body::writeRaw);
        List<SegmentUnit> infos = new ArrayList<>(units.size());
        for (UnitParts unit : units) {
            byte[] scalars = join(unit.scalars());
            byte[] payload = join(unit.payload());
            body.writeRaw(scalars).writeRaw(payload);
            SegmentUnit info = unit.info();
            infos.add(new SegmentUnit(info.rows(), info.placed(), info.world(), info.position(), info.minSlot(),
                    info.maxSlot(), scalars.length, payload.length, info.actors(), info.actionMask()));
        }
        long[] chunks = chunkList();
        int[] chunkWorlds = new int[chunks.length / 2];
        long[] chunkBases = new long[chunks.length / 2];
        for (int i = 0; i < chunkWorlds.length; i++) {
            chunkWorlds[i] = (int) chunks[2 * i];
            chunkBases[i] = chunks[2 * i + 1];
        }
        long mask = 0;
        for (SegmentUnit info : infos) {
            mask |= info.actionMask();
        }
        long[] positions = new long[unplaced];
        for (int i = 0; i < unplaced; i++) {
            positions[i] = rows[i].position();
        }
        Regions regions = Regions.of(worldIndexes, positions, 0, unplaced);
        SegmentHeader header = SegmentHeader.of(SegmentHeader.FORMAT_2, count, unplaced, baseSlot, lastSlot - baseSlot, worlds, nodes, actors,
                mask, chunkWorlds, chunkBases, regions, sharedLengths, infos);
        return new PackedSegment(sortedIds[0], sortedIds[count - 1], count, header.toBytes(), body.toByteArray(),
                rolledBack(), rowUnits());
    }

    private void cut(int from, int to, boolean placed, @NotNull List<UnitParts> units, int @NotNull [] actors,
            int @NotNull [] actorPalette, int @NotNull [] typePalette, long @NotNull [] ids, long baseSlot) {
        IntTable actorIndex = indexes(actorPalette);
        IntTable typeIndex = indexes(typePalette);
        // Per actor palette index: the actor's index in the sorted header actor list.
        int[] headerActor = new int[actorPalette.length];
        for (int i = 0; i < actorPalette.length; i++) {
            headerActor[i] = Arrays.binarySearch(actors, actorPalette[i]);
        }
        BitSet unitActors = new BitSet(actors.length);
        for (int start = from; start < to; start += Segments.UNIT_ROWS) {
            int end = Math.min(to, start + Segments.UNIT_ROWS);
            units.add(unit(start, end, placed, actorIndex, typeIndex, headerActor, unitActors, ids, baseSlot));
        }
    }

    private @NotNull UnitParts unit(int start, int end, boolean placed, @NotNull IntTable actorIndex,
            @NotNull IntTable typeIndex, int @NotNull [] headerActor, @NotNull BitSet unitActors,
            long @NotNull [] ids, long baseSlot) {
        Columns columns = new Columns(end - start);
        long minSlot = Long.MAX_VALUE;
        long maxSlot = Long.MIN_VALUE;
        long mask = 0;
        unitActors.clear();
        for (int i = start; i < end; i++) {
            EventRow row = rows[i];
            int actor = actorIndex.get(row.actor());
            columns.add(worldIndexes[i], row, actor,
                    row.subject() == 0 ? 0 : typeIndex.get(row.subject()) + 1,
                    row.secondary() == 0 ? 0 : typeIndex.get(row.secondary()) + 1);
            long slot = EventIds.slot(ids[i]);
            minSlot = Math.min(minSlot, slot);
            maxSlot = Math.max(maxSlot, slot);
            mask |= actionBit(row.action());
            unitActors.set(headerActor[actor]);
        }
        EventRow first = rows[start];
        SegmentUnit info = new SegmentUnit(end - start, placed, placed ? worldIndexes[start] : 0,
                placed ? first.position() : 0, minSlot - baseSlot, maxSlot - baseSlot, 0, 0,
                unitActors.stream().toArray(), mask);
        byte[] payload = columns.payload();
        return new UnitParts(info, compress(columns.scalars()),
                payload.length == 0 ? CompletableFuture.completedFuture(new byte[0]) : compress(payload));
    }

    /**
     * The action mask bit of a code.
     *
     * @param code an action code (not negative)
     * @return bit {@code min(code, 63)}
     */
    public static long actionBit(int code) {
        return 1L << Math.min(code, 63);
    }

    private byte @NotNull [] timeColumn(long @NotNull [] ids, long baseSlot) {
        ByteWriter out = new ByteWriter(ids.length + 16);
        long previous = baseSlot;
        for (long id : ids) {
            long slot = EventIds.slot(id);
            out.writeZigZag(slot - previous);
            previous = slot;
        }
        return out.toByteArray();
    }

    private static byte @NotNull [] nodeColumn(long @NotNull [] ids, int @NotNull [] nodes) {
        ByteWriter out = new ByteWriter(ids.length + 16);
        for (long id : ids) {
            out.writeVarLong(Arrays.binarySearch(nodes, EventIds.node(id)));
        }
        return out.toByteArray();
    }

    /** The rank differences, or an empty array when every one is 0. */
    private static byte @NotNull [] rankColumn(long @NotNull [] ids, long baseSlot, long slotSpan,
            int @NotNull [] nodes) {
        RankExpectation expectation = new RankExpectation(slotSpan, nodes.length, ids.length);
        ByteWriter out = new ByteWriter(ids.length + 16);
        boolean any = false;
        for (long id : ids) {
            long key = (EventIds.slot(id) - baseSlot) * nodes.length
                    + (nodes.length == 1 ? 0 : Arrays.binarySearch(nodes, EventIds.node(id)));
            int rank = EventIds.rank(id);
            int difference = rank - expectation.exchange(key, rank);
            any |= difference != 0;
            out.writeZigZag(difference);
        }
        return any ? out.toByteArray() : new byte[0];
    }

    private static byte @NotNull [] palettes(int @NotNull [] actorPalette, int @NotNull [] typePalette) {
        ByteWriter out = new ByteWriter(16 + (actorPalette.length + typePalette.length) * 3);
        out.writeVarLong(actorPalette.length);
        Arrays.stream(actorPalette).forEach(out::writeVarLong);
        out.writeVarLong(typePalette.length);
        Arrays.stream(typePalette).forEach(out::writeVarLong);
        return out.toByteArray();
    }

    /** Distinct (world index, chunk base) pairs of the placed rows, flattened, in stored order. */
    private long @NotNull [] chunkList() {
        long[] out = new long[16];
        int size = 0;
        for (int i = unplaced; i < rows.length; i++) {
            long world = worldIndexes[i];
            long base = rows[i].position() & ~SegmentHeader.CHUNK_LOCAL_MASK;
            if (size > 0 && out[size - 2] == world && out[size - 1] == base) {
                continue;
            }
            if (size == out.length) {
                out = Arrays.copyOf(out, size * 2);
            }
            out[size++] = world;
            out[size++] = base;
        }
        return Arrays.copyOf(out, size);
    }

    /** Per input row: the unit it is stored in (unplaced rows are cut into units first, then placed rows). */
    private int @NotNull [] rowUnits() {
        int unplacedUnits = (unplaced + Segments.UNIT_ROWS - 1) / Segments.UNIT_ROWS;
        int[] out = new int[rows.length];
        for (int i = 0; i < rows.length; i++) {
            out[inputIndexes[i]] = i < unplaced ? i / Segments.UNIT_ROWS
                    : unplacedUnits + (i - unplaced) / Segments.UNIT_ROWS;
        }
        return out;
    }

    private int @NotNull [] rolledBack() {
        return IntStream.range(0, rows.length).filter(i -> rows[i].rolledBack()).toArray();
    }

    private @NotNull CompletableFuture<byte[]> compress(byte @NotNull [] raw) {
        return CompletableFuture.supplyAsync(() -> Compression.compress(raw, codec), executor);
    }

    private static byte @NotNull [] join(@NotNull CompletableFuture<byte[]> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw e;
        }
    }

    private static void validate(@NotNull EventRow row) {
        if (row.world() < 0 || row.actor() < 0 || row.action() < 0 || row.subject() < 0 || row.secondary() < 0
                || row.amount() < 0 || row.id() < 0) {
            throw new IllegalArgumentException("event " + row.id() + " has a negative field");
        }
        long position = row.position();
        if (BlockPositions.pack(BlockPositions.x(position), BlockPositions.y(position), BlockPositions.z(position))
                != position) {
            throw new IllegalArgumentException("event " + row.id() + " has an invalid packed position");
        }
    }

    /** The counted values (non-negative), ascending. */
    private static int @NotNull [] sortedKeys(@NotNull IntTable counts) {
        long[] entries = counts.entries();
        int[] keys = new int[entries.length];
        for (int i = 0; i < entries.length; i++) {
            keys[i] = (int) (entries[i] >>> 32);
        }
        Arrays.sort(keys);
        return keys;
    }

    /** The counted values (non-negative), most frequent first, ties by ascending value. */
    private static int @NotNull [] byFrequency(@NotNull IntTable counts) {
        long[] entries = counts.entries();
        long[] order = new long[entries.length];
        for (int i = 0; i < entries.length; i++) {
            int value = (int) (entries[i] >>> 32);
            int count = (int) entries[i];
            // descending count, then ascending value: sort (-count, value) ascending
            order[i] = ((long) (Integer.MAX_VALUE - count) << 32) | (value & 0xFFFFFFFFL);
        }
        Arrays.sort(order);
        int[] palette = new int[order.length];
        for (int i = 0; i < order.length; i++) {
            palette[i] = (int) order[i];
        }
        return palette;
    }

    /** Each palette value's index in the palette. */
    private static @NotNull IntTable indexes(int @NotNull [] palette) {
        IntTable out = new IntTable();
        for (int i = 0; i < palette.length; i++) {
            out.put(palette[i], i);
        }
        return out;
    }

    /** A row with its stored-order sort key. */
    private record Keyed(@NotNull EventRow row, int group, int worldRank, long position, long id, int input) {
    }

    /** A unit's header record (frame lengths filled in later) and its frames being compressed. */
    private record UnitParts(@NotNull SegmentUnit info, @NotNull CompletableFuture<byte[]> scalars,
            @NotNull CompletableFuture<byte[]> payload) {
    }

    /**
     * The raw columns of one unit while it is written: eleven columns, each as {@code varint byte length + bytes}:
     * world index, chunk x delta (zig-zag), chunk z delta (zig-zag), local ({@code (x & 15) << 4 | (z & 15)}, one
     * byte), y delta (zig-zag), actor palette index, action code, subject, secondary, amount and data length (0
     * for none, else length + 1); the payload frame is the data bytes in row order.
     */
    private static final class Columns {

        static final int COLUMNS = 11;

        private final ByteWriter[] columns = new ByteWriter[COLUMNS];
        private final ByteWriter payload;
        private int chunkX;
        private int chunkZ;
        private int y;

        /**
         * Empty columns.
         *
         * @param rows how many rows will be added (sizes the buffers)
         */
        Columns(int rows) {
            for (int i = 0; i < COLUMNS; i++) {
                columns[i] = new ByteWriter(rows + 16);
            }
            payload = new ByteWriter(256);
        }

        /**
         * Adds a row.
         *
         * @param world     the row's header world index
         * @param row       the row
         * @param actor     its actor palette index
         * @param subject   its subject column value
         * @param secondary its secondary column value
         */
        void add(int world, @NotNull EventRow row, int actor, int subject, int secondary) {
            long position = row.position();
            int nextChunkX = BlockPositions.chunkX(position);
            int nextChunkZ = BlockPositions.chunkZ(position);
            int nextY = BlockPositions.y(position);
            columns[0].writeVarLong(world);
            columns[1].writeZigZag((long) nextChunkX - chunkX);
            columns[2].writeZigZag((long) nextChunkZ - chunkZ);
            columns[3].writeByte((BlockPositions.x(position) & 15) << 4 | (BlockPositions.z(position) & 15));
            columns[4].writeZigZag((long) nextY - y);
            columns[5].writeVarLong(actor);
            columns[6].writeVarLong(row.action());
            columns[7].writeVarLong(subject);
            columns[8].writeVarLong(secondary);
            columns[9].writeVarLong(row.amount());
            byte[] data = row.data();
            columns[10].writeVarLong(data == null ? 0 : data.length + 1L);
            if (data != null) {
                payload.writeRaw(data);
            }
            chunkX = nextChunkX;
            chunkZ = nextChunkZ;
            y = nextY;
        }

        /**
         * The raw scalar frame.
         *
         * @return the columns, each length-prefixed
         */
        byte @NotNull [] scalars() {
            int length = 0;
            for (ByteWriter column : columns) {
                length += 5 + column.size();
            }
            ByteWriter out = new ByteWriter(length);
            for (ByteWriter column : columns) {
                out.writeBytes(column);
            }
            return out.toByteArray();
        }

        /**
         * The raw payload frame.
         *
         * @return the data bytes, empty when no row has data
         */
        byte @NotNull [] payload() {
            return payload.toByteArray();
        }
    }
}
