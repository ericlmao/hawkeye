package gg.moonrise.hawkeye.core.storage.archive;

import gg.moonrise.hawkeye.core.repository.archive.SegmentRange;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * Events to look up in the archive, because their rolled-back flag changes or they may be stored a second time, and
 * the rows that hold them there as far as they are known. The rows of a segment never change, so
 * {@link Archive#locate} looks them up before the transaction that needs them, and what it found stays right however
 * long that waits. Ids are kept as numbers: a rollback can name millions. Not thread-safe.
 */
public final class FlagTargets {

    /** No event has this id. */
    private static final long EMPTY = -1;
    /** Spreads ids, which differ mostly in their middle bits, over the upper bits. */
    private static final long SPREAD = 0x9E3779B97F4A7C15L;
    /** From this many targets per row on, searching for every row costs less than building a table of the targets. */
    private static final int SEARCH_FROM = 16;

    private final long[] ids;
    /** Segment id to the targets in it; none for a segment that only spans one. */
    private final Map<Long, Found> found = new HashMap<>();
    /** Whether the last look listed a segment that was gone before its ids could be read. */
    private boolean missed;

    /**
     * Targets whose segments are not known yet.
     *
     * @param ids event ids, in any order, from either tier
     */
    public FlagTargets(@NotNull Collection<Long> ids) {
        long[] sorted = ids.stream().mapToLong(Long::longValue).toArray();
        Arrays.sort(sorted);
        // By hand: distinct() of a LongStream boxes every id.
        int size = 0;
        for (long id : sorted) {
            if (size == 0 || id != sorted[size - 1]) {
                sorted[size++] = id;
            }
        }
        this.ids = size == sorted.length ? sorted : Arrays.copyOf(sorted, size);
    }

    /**
     * Whether there is nothing to flag.
     *
     * @return {@code true} without an id
     */
    public boolean isEmpty() {
        return ids.length == 0;
    }

    /**
     * The smallest target.
     *
     * @return the id
     */
    public long first() {
        return ids[0];
    }

    /**
     * The largest target.
     *
     * @return the id
     */
    public long last() {
        return ids[ids.length - 1];
    }

    /**
     * Whether a target lies in the id range of a segment, so the segment can hold it.
     *
     * @param segment the segment
     * @return {@code true} when one does
     */
    public boolean mayBeIn(@NotNull SegmentRange segment) {
        int index = firstAtOrAfter(segment.firstId());
        return index < ids.length && ids[index] <= segment.lastId();
    }

    /**
     * How many events these are.
     *
     * @return the count, each once
     */
    public int size() {
        return ids.length;
    }

    /**
     * Whether the archive may hold one of them, as far as {@link Archive#locate} could tell: a segment it looked at
     * does, or one was replaced before it could look, and the events are in another one now.
     *
     * @return {@code false} when none of them was archived at that time
     */
    public boolean mayBeArchived() {
        return missed || found.values().stream().anyMatch(here -> here.rows().length > 0);
    }

    /**
     * Notes how a look at the archive went.
     *
     * @param listed the segments it was to read
     */
    void looked(@NotNull Collection<SegmentRange> listed) {
        missed = listed.stream().anyMatch(segment -> !found.containsKey(segment.id()));
    }

    /**
     * The rows of a segment to flag.
     *
     * @param segment the segment id
     * @return their ordinals, ascending; empty while the segment was not looked at
     */
    public @NotNull Optional<int[]> rowsIn(long segment) {
        return Optional.ofNullable(found.get(segment)).map(Found::rows);
    }

    /**
     * The targets a segment holds.
     *
     * @param segment the segment id
     * @return their ids; empty while the segment was not looked at
     */
    public @NotNull Optional<long[]> idsIn(long segment) {
        return Optional.ofNullable(found.get(segment)).map(Found::ids);
    }

    /**
     * Finds the targets among the rows of a segment and keeps their ordinals.
     *
     * @param segment the segment
     * @param rowIds  the id of every row, by ordinal (rows are ordered by place, not by id)
     */
    void find(@NotNull SegmentRange segment, long @NotNull [] rowIds) {
        int from = firstAtOrAfter(segment.firstId());
        int last = Arrays.binarySearch(ids, segment.lastId());
        int to = last >= 0 ? last + 1 : -last - 1;
        int[] rows = new int[Math.min(to - from, rowIds.length)];
        int size = 0;
        if (to - from >= (long) SEARCH_FROM * rowIds.length) {
            // A small segment that spans many targets.
            for (int ordinal = 0; ordinal < rowIds.length; ordinal++) {
                if (Arrays.binarySearch(ids, from, to, rowIds[ordinal]) >= 0) {
                    rows[size++] = ordinal;
                }
            }
        } else if (rows.length > 0) {
            // Every row asks, and few are targets: a table answers in one step, where a search among the sorted ids
            // costs more than all the rest of the lookup.
            long[] table = table(from, to);
            for (int ordinal = 0; ordinal < rowIds.length && size < rows.length; ordinal++) {
                if (table[slot(table, rowIds[ordinal])] == rowIds[ordinal]) {
                    rows[size++] = ordinal;
                }
            }
        }
        int[] ordinals = Arrays.copyOf(rows, size);
        found.put(segment.id(), new Found(ordinals, Arrays.stream(ordinals).mapToLong(row -> rowIds[row]).toArray()));
    }

    /** Some of the ids in an open-addressing table that is at most two thirds full. */
    private long @NotNull [] table(int from, int to) {
        long[] table = new long[Integer.highestOneBit((to - from) + (to - from) / 2) * 2];
        Arrays.fill(table, EMPTY);
        for (int i = from; i < to; i++) {
            table[slot(table, ids[i])] = ids[i];
        }
        return table;
    }

    /** Where an id is in a table, or the empty slot where it would be. */
    private static int slot(long @NotNull [] table, long id) {
        int slot = (int) (id * SPREAD >>> Long.numberOfLeadingZeros(table.length - 1));
        while (table[slot] != EMPTY && table[slot] != id) {
            slot = slot + 1 & table.length - 1;
        }
        return slot;
    }

    private int firstAtOrAfter(long id) {
        int at = Arrays.binarySearch(ids, id);
        return at >= 0 ? at : -at - 1;
    }

    /** The targets in one segment: their ascending ordinals, and the id at each. */
    private record Found(int @NotNull [] rows, long @NotNull [] ids) {
    }
}
