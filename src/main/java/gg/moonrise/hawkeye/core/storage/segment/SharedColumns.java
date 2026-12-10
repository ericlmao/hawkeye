package gg.moonrise.hawkeye.core.storage.segment;

import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.codec.binary.ByteReader;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import gg.moonrise.hawkeye.util.codec.binary.Compression;
import org.jetbrains.annotations.NotNull;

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
     * Every row's id from the time, node and rank columns in one pass: the slot from the time column (format 2:
     * zig-zag deltas read here; format 3: {@link TimeColumn}), the node from its index (node 0 when the column is
     * empty), the rank from the expected rank plus the stored difference (none when the column is empty).
     */
    private static long @NotNull [] readIds(@NotNull SegmentHeader header, byte @NotNull [] time,
            byte @NotNull [] node, byte @NotNull [] rank) {
        int[] nodes = header.nodeIds();
        int nodeCount = nodes.length;
        long base = header.baseSlot();
        long last = base + header.slotSpan();
        int events = header.events();
        long span = header.slotSpan();
        // Format 2: zig-zag steps; format 3: steps with the steps back in byte planes, or offsets in byte planes.
        TimeColumn.Layout layout = header.version() == SegmentHeader.FORMAT_2 ? null
                : TimeColumn.layout(time, events, span);
        boolean offsets = layout != null && layout.mode() == TimeColumn.OFFSETS;
        ByteReader times = layout == null ? new ByteReader(time)
                : new ByteReader(time, layout.stepsStart(), layout.stepsEnd() - layout.stepsStart());
        int planes = layout == null ? 0 : layout.planes();
        int planeCount = layout == null ? 0 : layout.planeCount();
        int width = layout == null ? 0 : layout.width();
        int back = TimeColumn.BACK;
        int planeAt = 0;
        ByteReader nodeIndexes = node.length > 0 ? new ByteReader(node) : null;
        ByteReader ranks = rank.length > 0 ? new ByteReader(rank) : null;
        RankExpectation expectation = new RankExpectation(header.slotSpan(), nodeCount, events);
        long[] ids = new long[events];
        long slot = base;
        for (int i = 0; i < events; i++) {
            if (layout == null) {
                long delta = times.readZigZag();
                if (delta > last - slot || delta < base - slot) {
                    throw new CodecException("slot outside the segment's slot range");
                }
                slot += delta;
            } else if (offsets) {
                long offset = TimeColumn.offset(time, planes, planeCount, i, width);
                if (offset > span) {
                    throw new CodecException("slot outside the segment's slot range");
                }
                slot = base + offset;
            } else {
                long step = times.readVarLong();
                if (step == back) {
                    if (planeAt == planeCount) {
                        throw new CodecException("more steps back than the time column holds");
                    }
                    long offset = TimeColumn.offset(time, planes, planeCount, planeAt++, width);
                    if (offset > span || base + offset >= slot) {
                        throw new CodecException("a step back that does not go back");
                    }
                    slot = base + offset;
                } else {
                    long forward = step < back ? step : step - 1;
                    if (forward > last - slot) {
                        throw new CodecException("slot outside the segment's slot range");
                    }
                    slot += forward;
                }
            }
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
        if (planeAt != (offsets ? 0 : planeCount)) {
            throw new CodecException("unread steps back in the time column");
        }
        if (nodeIndexes != null) {
            finish(nodeIndexes, "node");
        }
        if (ranks != null) {
            finish(ranks, "rank");
        }
        return ids;
    }

    private static void finish(@NotNull ByteReader in, @NotNull String column) {
        if (in.hasRemaining()) {
            throw new CodecException(in.remaining() + " unread byte(s) in the " + column + " column");
        }
    }
}
