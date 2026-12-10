package gg.moonrise.hawkeye.core.storage.segment;

import gg.moonrise.hawkeye.util.codec.binary.ByteWriter;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import org.jetbrains.annotations.NotNull;

/**
 * The raw time frame of a format 3 segment ({@link SharedFrame#TIME}): every row's slot, in stored order, in one of
 * two forms chosen by the rows (a mode byte first; {@link SharedColumns} reads them):
 * <ul>
 *   <li>{@link #DELTAS} (rows that often repeat the slot before them: a busy block's history): per row the zig-zag
 *       varint of its slot minus the previous row's (the first's minus the base slot), as in format 2.</li>
 *   <li>{@link #OFFSETS} (scattered rows, whose deltas are as random as the slots themselves): a byte width, then
 *       every row's offset from the base slot in {@code width} byte planes (plane {@code b} holds byte {@code b} of
 *       each, least significant first). The width is the fewest bytes that hold the segment's slot span (at least
 *       1); the planes put the slowly changing high bytes together, where zstd finds them.</li>
 * </ul>
 */
final class TimeColumn {

    /** Zig-zag deltas from the previous row's slot. */
    static final int DELTAS = 0;

    /** Offsets from the base slot in byte planes. */
    static final int OFFSETS = 1;

    private TimeColumn() {
    }

    /**
     * Encodes slots.
     *
     * @param slots    per row its slot, in stored order
     * @param baseSlot the smallest slot
     * @param slotSpan the largest slot minus the smallest
     * @return the raw frame
     */
    static byte @NotNull [] encode(long @NotNull [] slots, long baseSlot, long slotSpan) {
        int repeats = 0;
        long previous = baseSlot;
        for (long slot : slots) {
            repeats += slot == previous ? 1 : 0;
            previous = slot;
        }
        // Scattered rows (fewer than a fifth repeat the slot before them) are cheaper as offsets.
        if ((long) repeats * 5 < slots.length) {
            int width = width(slotSpan);
            byte[] out = new byte[2 + slots.length * width];
            out[0] = OFFSETS;
            out[1] = (byte) width;
            for (int i = 0; i < slots.length; i++) {
                long offset = slots[i] - baseSlot;
                for (int b = 0; b < width; b++) {
                    out[2 + b * slots.length + i] = (byte) (offset >>> (b * 8));
                }
            }
            return out;
        }
        ByteWriter out = new ByteWriter(slots.length + 16);
        out.writeByte(DELTAS);
        previous = baseSlot;
        for (long slot : slots) {
            out.writeZigZag(slot - previous);
            previous = slot;
        }
        return out.toByteArray();
    }

    /**
     * The byte width of an {@link #OFFSETS} frame, checked against the segment.
     *
     * @param raw      the raw frame, mode {@link #OFFSETS}
     * @param rows     how many rows the segment holds
     * @param slotSpan the largest slot minus the smallest
     * @return the width
     * @throws CodecException when the frame does not hold the rows' offsets
     */
    static int offsetWidth(byte @NotNull [] raw, int rows, long slotSpan) {
        if (raw.length < 2 || raw[1] != width(slotSpan)) {
            throw new CodecException("time column width does not suit a slot span of " + slotSpan);
        }
        int width = raw[1];
        if (raw.length != 2 + (long) rows * width) {
            throw new CodecException("the time column holds " + raw.length + " bytes, " + rows + " rows of " + width
                    + " need " + (2 + (long) rows * width));
        }
        return width;
    }

    /**
     * One row's offset in an {@link #OFFSETS} frame.
     *
     * @param raw   the frame
     * @param rows  how many rows it holds
     * @param row   the row
     * @param width the byte width
     * @return the offset from the base slot
     */
    static long offset(byte @NotNull [] raw, int rows, int row, int width) {
        long offset = 0;
        for (int b = 0; b < width; b++) {
            offset |= (raw[2 + b * rows + row] & 0xFFL) << (b * 8);
        }
        return offset;
    }

    /** The fewest bytes that hold a slot span, at least 1. */
    private static int width(long slotSpan) {
        return Math.max(1, (64 - Long.numberOfLeadingZeros(slotSpan) + 7) / 8);
    }
}
