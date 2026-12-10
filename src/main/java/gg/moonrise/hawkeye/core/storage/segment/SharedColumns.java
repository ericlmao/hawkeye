package gg.moonrise.hawkeye.core.storage.segment;

import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.codec.binary.ByteReader;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import gg.moonrise.hawkeye.util.codec.binary.Compression;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The decoded shared frames of a segment: every row's id by ordinal, and the two palettes. Decode once
 * per segment and reuse it for any number of units ({@link Segments#decodeUnits}).
 */
public final class SharedColumns {

    private final long[] ids;
    private final Palettes palettes;

    private SharedColumns(long @NotNull [] ids, @NotNull Palettes palettes) {
        this.ids = ids;
        this.palettes = palettes;
    }

    /**
     * Decodes the shared frames.
     *
     * @param header the segment header
     * @param bytes  an array holding the shared frames
     * @param offset where they start in it
     * @param length their length; must equal {@code header.shared().length()}
     * @return the decoded columns
     * @throws CodecException when the frames are corrupt
     */
    public static @NotNull SharedColumns decode(@NotNull SegmentHeader header, byte @NotNull [] bytes, int offset,
            int length) {
        if (length != header.shared().length() || offset < 0 || offset > bytes.length - length) {
            throw new CodecException("shared frames are " + length + " bytes, the header says "
                    + header.shared().length());
        }
        int events = header.events();
        int at = offset;
        byte[] time = frame(bytes, at, header.frameLength(SharedFrame.TIME));
        at += header.frameLength(SharedFrame.TIME);
        byte[] node = frame(bytes, at, header.frameLength(SharedFrame.NODE));
        at += header.frameLength(SharedFrame.NODE);
        byte[] rank = frame(bytes, at, header.frameLength(SharedFrame.RANK));
        at += header.frameLength(SharedFrame.RANK);
        if (header.version() == SegmentHeader.FORMAT_2 && time.length < events
                || node.length > 0 && node.length < events || rank.length > 0 && rank.length < events) {
            throw new CodecException("a shared column is shorter than the " + events + " rows");
        }
        long[] ids = readIds(header, time, node, rank);
        Palettes palettes = Palettes.decode(header, bytes, at, header.frameLength(SharedFrame.PALETTES));
        return new SharedColumns(ids, palettes);
    }

    /**
     * Every row's id, by ordinal.
     *
     * @return the ids (the array itself: do not modify)
     */
    public long @NotNull [] ids() {
        return ids;
    }

    /**
     * The actor ids, most frequent first: a row's actor column indexes this.
     *
     * @return the palette (the array itself: do not modify)
     */
    public int @NotNull [] actorPalette() {
        return palettes.actors();
    }

    /**
     * The subject and secondary type ids, most frequent first.
     *
     * @return the palette (the array itself: do not modify)
     */
    public int @NotNull [] typePalette() {
        return palettes.types();
    }

    /**
     * Both palettes.
     *
     * @return the palettes
     */
    public @NotNull Palettes palettes() {
        return palettes;
    }

    private static byte @NotNull [] frame(byte @NotNull [] bytes, int offset, int length) {
        return length == 0 ? new byte[0] : Compression.decompress(bytes, offset, length);
    }

    /**
     * Every row's id from the time, node and rank columns in one pass: the slot from the time column (zig-zag
     * deltas, or in format 3 offsets in byte planes: {@link TimeColumn}), the node from its index (node 0 when the
     * column is empty), the rank from the expected rank plus the stored difference (none when the column is
     * empty).
     */
    private static long @NotNull [] readIds(@NotNull SegmentHeader header, byte @NotNull [] time,
            byte @NotNull [] node, byte @NotNull [] rank) {
        boolean format2 = header.version() == SegmentHeader.FORMAT_2;
        int mode = format2 ? TimeColumn.DELTAS : time.length == 0 ? -1 : time[0];
        ByteReader nodeIndexes = node.length > 0 ? new ByteReader(node) : null;
        ByteReader ranks = rank.length > 0 ? new ByteReader(rank) : null;
        long[] ids = switch (mode) {
            case TimeColumn.DELTAS -> fromDeltas(header, format2 ? new ByteReader(time)
                    : new ByteReader(time, 1, time.length - 1), nodeIndexes, ranks);
            case TimeColumn.OFFSETS -> fromOffsets(header, time, nodeIndexes, ranks);
            default -> throw new CodecException("unknown time column mode " + mode);
        };
        if (nodeIndexes != null) {
            finish(nodeIndexes, "node");
        }
        if (ranks != null) {
            finish(ranks, "rank");
        }
        return ids;
    }

    // fromDeltas and fromOffsets differ only in how a row's slot is read: one loop per time layout keeps the loop
    // that every format 2 segment and most format 3 ones take as tight as it was before offsets existed.

    /** The ids, the slots read as zig-zag deltas. */
    private static long @NotNull [] fromDeltas(@NotNull SegmentHeader header, @NotNull ByteReader times,
            @Nullable ByteReader nodeIndexes, @Nullable ByteReader ranks) {
        int[] nodes = header.nodeIds();
        int nodeCount = nodes.length;
        long base = header.baseSlot();
        long last = base + header.slotSpan();
        int events = header.events();
        RankExpectation expectation = new RankExpectation(header.slotSpan(), nodeCount, events);
        long[] ids = new long[events];
        long slot = base;
        for (int i = 0; i < events; i++) {
            long delta = times.readZigZag();
            if (delta > last - slot || delta < base - slot) {
                throw new CodecException("slot outside the segment's slot range");
            }
            slot += delta;
            int nodeIndex = 0;
            if (nodeIndexes != null) {
                long index = nodeIndexes.readVarLong();
                if (index < 0 || index >= nodeCount) {
                    throw new CodecException("node index " + index + " out of " + nodeCount);
                }
                nodeIndex = (int) index;
            }
            long value = expectation.advance((slot - base) * nodeCount + nodeIndex,
                    ranks == null ? 0 : ranks.readZigZag());
            if (value < 0 || value > EventIds.MAX_RANK) {
                throw new CodecException("rank " + value + " out of range");
            }
            ids[i] = EventIds.fromSlot(slot, nodes[nodeIndex], (int) value);
        }
        finish(times, "time");
        return ids;
    }

    /** The ids, the slots read as offsets from the base slot in byte planes. */
    private static long @NotNull [] fromOffsets(@NotNull SegmentHeader header, byte @NotNull [] time,
            @Nullable ByteReader nodeIndexes, @Nullable ByteReader ranks) {
        int[] nodes = header.nodeIds();
        int nodeCount = nodes.length;
        long base = header.baseSlot();
        long span = header.slotSpan();
        int events = header.events();
        int width = TimeColumn.offsetWidth(time, events, span);
        RankExpectation expectation = new RankExpectation(span, nodeCount, events);
        long[] ids = new long[events];
        for (int i = 0; i < events; i++) {
            long offset = TimeColumn.offset(time, events, i, width);
            if (offset > span) {
                throw new CodecException("slot outside the segment's slot range");
            }
            int nodeIndex = 0;
            if (nodeIndexes != null) {
                long index = nodeIndexes.readVarLong();
                if (index < 0 || index >= nodeCount) {
                    throw new CodecException("node index " + index + " out of " + nodeCount);
                }
                nodeIndex = (int) index;
            }
            long value = expectation.advance(offset * nodeCount + nodeIndex, ranks == null ? 0 : ranks.readZigZag());
            if (value < 0 || value > EventIds.MAX_RANK) {
                throw new CodecException("rank " + value + " out of range");
            }
            ids[i] = EventIds.fromSlot(base + offset, nodes[nodeIndex], (int) value);
        }
        return ids;
    }

    private static void finish(@NotNull ByteReader in, @NotNull String column) {
        if (in.hasRemaining()) {
            throw new CodecException(in.remaining() + " unread byte(s) in the " + column + " column");
        }
    }
}
