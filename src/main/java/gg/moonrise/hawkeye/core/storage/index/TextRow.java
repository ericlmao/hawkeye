package gg.moonrise.hawkeye.core.storage.index;

import gg.moonrise.hawkeye.core.storage.index.place.IdRuns;
import gg.moonrise.hawkeye.util.codec.binary.ByteReader;
import gg.moonrise.hawkeye.util.codec.binary.ByteWriter;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.util.Map;
import java.util.TreeMap;
import org.jetbrains.annotations.NotNull;

/**
 * One {@code text_segment} row: the segments whose items hold a trigram ({@link IdRuns}), and for the segments
 * where it is in only a few of their units, which units ({@link TextGrams#unitBit}). A rare name is then read
 * from the one or two units of a segment that hold it, not from all sixteen. A trigram in more than
 * {@link #MASKED_UNITS} units of a segment, or in a segment of at most that many units, keeps no mask there:
 * every unit is read. Body: the runs ({@link IdRuns#write} against 0), the mask count, then per masked segment,
 * ascending, its id as a gap from the previous one and its mask, all varints. Not thread-safe.
 */
public final class TextRow {

    /** A segment keeps a mask for a trigram only when at most this many of its units hold it. */
    public static final int MASKED_UNITS = 4;

    /** The mask of a segment without one: every unit. */
    public static final long EVERY_UNIT = -1L;

    private final IdRuns segments;
    private final TreeMap<Long, Long> masks;

    private TextRow(@NotNull IdRuns segments, @NotNull TreeMap<Long, Long> masks) {
        this.segments = segments;
        this.masks = masks;
    }

    /**
     * A row naming no segment.
     *
     * @return the row
     */
    public static @NotNull TextRow empty() {
        return new TextRow(new IdRuns(), new TreeMap<>());
    }

    /**
     * Reads a stored body.
     *
     * @param bytes the body
     * @return the row
     * @throws CodecException when the body is corrupt
     */
    public static @NotNull TextRow fromBytes(byte @NotNull [] bytes) {
        ByteReader in = new ByteReader(bytes);
        IdRuns segments = IdRuns.read(in, 0);
        int count = in.readVarInt();
        TreeMap<Long, Long> masks = new TreeMap<>();
        long segment = 0;
        for (int i = 0; i < count; i++) {
            segment += in.readVarLong();
            masks.put(segment, in.readVarLong());
        }
        if (in.hasRemaining()) {
            throw new CodecException("unread bytes after a text row");
        }
        return new TextRow(segments, masks);
    }

    /**
     * The stored body.
     *
     * @return the bytes
     */
    public byte @NotNull [] toBytes() {
        ByteWriter out = new ByteWriter(16 + masks.size() * 4);
        segments.write(out, 0);
        out.writeVarLong(masks.size());
        long previous = 0;
        for (Map.Entry<Long, Long> entry : masks.entrySet()) {
            out.writeVarLong(entry.getKey() - previous).writeVarLong(entry.getValue());
            previous = entry.getKey();
        }
        return out.toByteArray();
    }

    /**
     * Adds a segment.
     *
     * @param segment   the segment id
     * @param units     the units of the segment holding the trigram
     * @param unitCount how many units the segment has
     */
    public void add(long segment, long units, int unitCount) {
        segments.add(segment);
        if (unitCount > MASKED_UNITS && Long.bitCount(units) <= MASKED_UNITS) {
            masks.put(segment, units);
        } else {
            masks.remove(segment);
        }
    }

    /**
     * Drops the segments below a bound.
     *
     * @param bound the smallest id kept
     */
    public void dropBelow(long bound) {
        segments.dropBelow(bound);
        masks.headMap(bound).clear();
    }

    /**
     * The segments.
     *
     * @return the ids (the set itself: do not modify)
     */
    public @NotNull IdRuns segments() {
        return segments;
    }

    /**
     * The units of a segment that hold the trigram.
     *
     * @param segment the segment id
     * @return its mask, or {@link #EVERY_UNIT}
     */
    public long units(long segment) {
        return masks.getOrDefault(segment, EVERY_UNIT);
    }

    /**
     * The masks kept, by segment.
     *
     * @return the masks (the map itself: do not modify)
     */
    public @NotNull Map<Long, Long> masks() {
        return masks;
    }

    /**
     * Whether the row names no segment.
     *
     * @return {@code true} when empty
     */
    public boolean isEmpty() {
        return segments.isEmpty();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof TextRow row && segments.equals(row.segments) && masks.equals(row.masks);
    }

    @Override
    public int hashCode() {
        return segments.hashCode() * 31 + masks.hashCode();
    }

    @Override
    public @NotNull String toString() {
        return "TextRow[" + segments + ", masks=" + masks + "]";
    }
}
