package gg.moonrise.hawkeye.core.repository.archive;

import gg.moonrise.hawkeye.util.codec.binary.ByteReader;
import gg.moonrise.hawkeye.util.codec.binary.ByteWriter;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.util.Arrays;
import org.jetbrains.annotations.NotNull;

/**
 * The {@code segment_flag.ordinals} value: the ascending ordinals of a segment's rolled-back rows, in one of two
 * forms, whichever is smaller (deltas on a tie):
 * <ul>
 *   <li>deltas: each ordinal as the varint of its distance from the previous one (the first from -1), so a run of
 *       neighbouring rows costs a byte each;</li>
 *   <li>runs: a {@code 0} byte, then per run of consecutive ordinals the varint of its distance from the end of the
 *       previous run (the first from -1, so at least 1 after the first run) and the varint of its length minus one.
 *       A rollback of a place flags long runs, as rows are stored by position: 50,000 neighbouring rows are 4
 *       bytes instead of 50,000.</li>
 * </ul>
 * A delta is never 0, so the leading {@code 0} byte tells the forms apart and every value written before runs
 * existed reads as it always did. Builds before runs reject a value in the runs form.
 */
public final class FlagOrdinals {

    /** Marks the runs form. */
    private static final int RUNS = 0;

    /** The most rows a segment can hold ({@code SegmentHeader.MAX_EVENTS}): a run past it is corrupt. */
    private static final int MAX_ORDINALS = 4 * 1024 * 1024;

    private FlagOrdinals() {
    }

    /**
     * Encodes ordinals.
     *
     * @param ordinals strictly ascending, non-negative ordinals
     * @return the bytes
     * @throws IllegalArgumentException when they are not strictly ascending
     */
    public static byte @NotNull [] encode(int @NotNull [] ordinals) {
        int deltaBytes = 0;
        int runBytes = 1;
        int previous = -1;
        int runStart = -1;
        int lastEnd = -1;
        for (int ordinal : ordinals) {
            if (ordinal <= previous) {
                throw new IllegalArgumentException("ordinals must be strictly ascending and not negative");
            }
            deltaBytes += ByteWriter.varLongSize((long) ordinal - previous);
            if (runStart < 0 || ordinal != previous + 1) {
                if (runStart >= 0) {
                    runBytes += ByteWriter.varLongSize((long) previous - runStart);
                    lastEnd = previous;
                }
                runBytes += ByteWriter.varLongSize((long) ordinal - lastEnd);
                runStart = ordinal;
            }
            previous = ordinal;
        }
        if (runStart >= 0) {
            runBytes += ByteWriter.varLongSize((long) previous - runStart);
        }
        return runBytes < deltaBytes ? runs(ordinals, runBytes) : deltas(ordinals, deltaBytes);
    }

    private static byte @NotNull [] deltas(int @NotNull [] ordinals, int size) {
        ByteWriter out = new ByteWriter(size);
        int previous = -1;
        for (int ordinal : ordinals) {
            out.writeVarLong(ordinal - previous);
            previous = ordinal;
        }
        return out.toByteArray();
    }

    private static byte @NotNull [] runs(int @NotNull [] ordinals, int size) {
        ByteWriter out = new ByteWriter(size);
        out.writeByte(RUNS);
        int end = -1;
        int i = 0;
        while (i < ordinals.length) {
            int start = ordinals[i];
            int j = i + 1;
            while (j < ordinals.length && ordinals[j] == ordinals[j - 1] + 1) {
                j++;
            }
            out.writeVarLong(start - end).writeVarLong(j - i - 1L);
            end = ordinals[j - 1];
            i = j;
        }
        return out.toByteArray();
    }

    /**
     * Decodes ordinals.
     *
     * @param bytes the stored value
     * @return the ordinals, ascending
     * @throws CodecException when the bytes are corrupt
     */
    public static int @NotNull [] decode(byte @NotNull [] bytes) {
        if (bytes.length > 0 && bytes[0] == RUNS) {
            return decodeRuns(bytes);
        }
        ByteReader in = new ByteReader(bytes);
        int[] ordinals = new int[bytes.length];
        int count = 0;
        long previous = -1;
        while (in.hasRemaining()) {
            long delta = in.readVarLong();
            if (delta < 1 || previous + delta > Integer.MAX_VALUE) {
                throw new CodecException("corrupt rolled-back ordinals");
            }
            previous += delta;
            ordinals[count++] = (int) previous;
        }
        return count == ordinals.length ? ordinals : Arrays.copyOf(ordinals, count);
    }

    private static int @NotNull [] decodeRuns(byte @NotNull [] bytes) {
        ByteReader in = new ByteReader(bytes, 1, bytes.length - 1);
        int[] ordinals = new int[Math.min(MAX_ORDINALS, Math.max(16, bytes.length * 4))];
        int count = 0;
        long end = -1;
        while (in.hasRemaining()) {
            long gap = in.readVarLong();
            long length = in.readVarLong() + 1;
            if (gap < 1 || count > 0 && gap < 2 || length < 1 || end + gap + length > MAX_ORDINALS) {
                throw new CodecException("corrupt rolled-back ordinal runs");
            }
            int start = (int) (end + gap);
            if (count + length > ordinals.length) {
                ordinals = Arrays.copyOf(ordinals, (int) Math.min(MAX_ORDINALS, Math.max(ordinals.length * 2L,
                        count + length)));
            }
            for (int k = 0; k < length; k++) {
                ordinals[count++] = start + k;
            }
            end = start + length - 1;
        }
        if (count == 0) {
            throw new CodecException("rolled-back ordinal runs without a run");
        }
        return count == ordinals.length ? ordinals : Arrays.copyOf(ordinals, count);
    }
}
