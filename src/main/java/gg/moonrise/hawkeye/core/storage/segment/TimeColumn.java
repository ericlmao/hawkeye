package gg.moonrise.hawkeye.core.storage.segment;

import gg.moonrise.hawkeye.util.codec.binary.ByteReader;
import gg.moonrise.hawkeye.util.codec.binary.ByteWriter;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.util.Arrays;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The raw time frame of a format 3 segment ({@link SharedFrame#TIME}): every row's slot, in stored order, in one of
 * two forms chosen by the rows (a mode byte first):
 * <ul>
 *   <li>{@link #STEPS} (rows that mostly repeat or follow the slot before them: a busy block's history): a varint
 *       per row, {@code d} for a step of {@code d} from the previous slot (the first from the base slot) below 127,
 *       {@code d + 1} from 127 on, and 127 for a step back; the slots stepped back to are kept apart, after the
 *       varints, as offsets from the base slot in byte planes. Layout: mode, varint count of steps back, byte
 *       width, the varints, then {@code width} planes of the offsets (plane {@code b} holds byte {@code b} of
 *       each, least significant first).</li>
 *   <li>{@link #OFFSETS} (scattered rows, whose steps are as random as the slots themselves): every row's offset
 *       from the base slot in byte planes. Layout: mode, byte width, {@code width} planes.</li>
 * </ul>
 * The width is the fewest bytes that hold the segment's slot span (at least 1). Byte planes put the slowly
 * changing high bytes together, where zstd finds them.
 */
final class TimeColumn {

    /** Steps from the previous slot, the steps back kept apart. */
    static final int STEPS = 0;

    /** Offsets from the base slot. */
    static final int OFFSETS = 1;

    private static final int BACK = 127;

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
        int width = width(slotSpan);
        int repeats = 0;
        long previous = baseSlot;
        for (long slot : slots) {
            repeats += slot == previous ? 1 : 0;
            previous = slot;
        }
        // Scattered rows (fewer than a fifth repeat the slot before them) are cheaper as offsets.
        if ((long) repeats * 5 < slots.length) {
            byte[] out = new byte[2 + slots.length * width];
            out[0] = OFFSETS;
            out[1] = (byte) width;
            planes(slots, slots.length, baseSlot, width, out, 2);
            return out;
        }
        ByteWriter steps = new ByteWriter(slots.length + 16);
        long[] back = new long[16];
        int backs = 0;
        previous = baseSlot;
        for (long slot : slots) {
            long step = slot - previous;
            if (step < 0) {
                steps.writeByte(BACK);
                if (backs == back.length) {
                    back = Arrays.copyOf(back, backs * 2);
                }
                back[backs++] = slot;
            } else {
                steps.writeVarLong(step < BACK ? step : step + 1);
            }
            previous = slot;
        }
        ByteWriter out = new ByteWriter(steps.size() + backs * width + 16);
        out.writeByte(STEPS).writeVarLong(backs).writeByte(width);
        byte[] head = out.toByteArray();
        byte[] frame = new byte[head.length + steps.size() + backs * width];
        System.arraycopy(head, 0, frame, 0, head.length);
        System.arraycopy(steps.toByteArray(), 0, frame, head.length, steps.size());
        planes(back, backs, baseSlot, width, frame, head.length + steps.size());
        return frame;
    }

    /**
     * Reads slots one row at a time, without an array of them.
     *
     * @param raw      the raw frame
     * @param rows     how many rows the segment holds
     * @param baseSlot the smallest slot
     * @param slotSpan the largest slot minus the smallest
     * @return the reader, at the first row
     * @throws CodecException when the frame's head is corrupt
     */
    static @NotNull Slots slots(byte @NotNull [] raw, int rows, long baseSlot, long slotSpan) {
        if (raw.length < 2) {
            throw new CodecException("the time column is " + raw.length + " bytes");
        }
        int mode = raw[0];
        return switch (mode) {
            case OFFSETS -> {
                int width = checkedWidth(raw[1], slotSpan);
                if (raw.length != 2 + (long) rows * width) {
                    throw new CodecException("the time column holds " + raw.length + " bytes, " + rows
                            + " rows of " + width + " need " + (2 + (long) rows * width));
                }
                yield new Slots(raw, false, null, 2, rows, width, baseSlot, slotSpan);
            }
            case STEPS -> {
                ByteReader head = new ByteReader(raw, 1, raw.length - 1);
                int backs = head.readVarInt();
                int width = checkedWidth(head.readByte(), slotSpan);
                int stepsStart = raw.length - head.remaining();
                long planesStart = raw.length - (long) backs * width;
                if (backs > rows || planesStart < stepsStart) {
                    throw new CodecException("the time column's " + backs + " steps back do not fit it");
                }
                yield new Slots(raw, true, new ByteReader(raw, stepsStart, (int) planesStart - stepsStart),
                        (int) planesStart, backs, width, baseSlot, slotSpan);
            }
            default -> throw new CodecException("unknown time column mode " + mode);
        };
    }

    /** A time column read row by row ({@link #slots}). Not thread-safe. */
    static final class Slots {

        private final byte[] raw;
        private final boolean steps;
        private final ByteReader stepReader;
        private final int planes;
        private final int planeCount;
        private final int width;
        private final long baseSlot;
        private final long slotSpan;
        private int index;
        private long slot;

        private Slots(byte @NotNull [] raw, boolean steps, @Nullable ByteReader stepReader, int planes, int planeCount,
                int width, long baseSlot, long slotSpan) {
            this.raw = raw;
            this.steps = steps;
            this.stepReader = stepReader;
            this.planes = planes;
            this.planeCount = planeCount;
            this.width = width;
            this.baseSlot = baseSlot;
            this.slotSpan = slotSpan;
            this.slot = baseSlot;
        }

        /**
         * The next row's slot, checked to lie in the segment's slot range.
         *
         * @return the slot
         * @throws CodecException when the column is corrupt
         */
        long next() {
            if (!steps) {
                long offset = offset(raw, planes, planeCount, index++, width);
                if (offset > slotSpan) {
                    throw new CodecException("slot outside the segment's slot range");
                }
                return baseSlot + offset;
            }
            long step = stepReader.readVarLong();
            if (step == BACK) {
                if (index == planeCount) {
                    throw new CodecException("more steps back than the time column holds");
                }
                long offset = offset(raw, planes, planeCount, index++, width);
                if (offset > slotSpan || baseSlot + offset >= slot) {
                    throw new CodecException("a step back that does not go back");
                }
                slot = baseSlot + offset;
            } else {
                long forward = step < BACK ? step : step - 1;
                if (forward > baseSlot + slotSpan - slot) {
                    throw new CodecException("slot outside the segment's slot range");
                }
                slot += forward;
            }
            return slot;
        }

        /**
         * Checks that every byte was read, after the last row.
         *
         * @throws CodecException when bytes are left
         */
        void finish() {
            if (steps && (stepReader.hasRemaining() || index != planeCount)) {
                throw new CodecException("unread bytes in the time column");
            }
        }
    }

    /** The fewest bytes that hold a slot span, at least 1. */
    private static int width(long slotSpan) {
        return Math.max(1, (64 - Long.numberOfLeadingZeros(slotSpan) + 7) / 8);
    }

    private static int checkedWidth(int stored, long slotSpan) {
        if (stored != width(slotSpan)) {
            throw new CodecException("time column width " + stored + " for a slot span of " + slotSpan);
        }
        return stored;
    }

    /** Writes values minus a base as {@code width} byte planes of {@code count} bytes each. */
    private static void planes(long @NotNull [] values, int count, long base, int width, byte @NotNull [] out,
            int at) {
        for (int i = 0; i < count; i++) {
            long offset = values[i] - base;
            for (int b = 0; b < width; b++) {
                out[at + b * count + i] = (byte) (offset >>> (b * 8));
            }
        }
    }

    private static long offset(byte @NotNull [] raw, int at, int count, int index, int width) {
        long offset = 0;
        for (int b = 0; b < width; b++) {
            offset |= (raw[at + b * count + index] & 0xFFL) << (b * 8);
        }
        return offset;
    }
}
