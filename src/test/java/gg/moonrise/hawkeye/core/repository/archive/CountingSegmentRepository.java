package gg.moonrise.hawkeye.core.repository.archive;

import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.entity.storage.PurgeCursor;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A segment repository that records which segments were read or listed and how the covering index was walked. */
public final class CountingSegmentRepository extends SegmentRepository {

    private final List<Long> bodyReads = new ArrayList<>();
    private final List<Integer> rangeCounts = new ArrayList<>();
    private final List<Integer> walks = new ArrayList<>();
    private int listed;
    private Consumer<List<SegmentRow>> onListed = rows -> {
    };

    @Override
    public @NotNull List<byte[]> readRanges(@NotNull Connection connection, @NotNull Sql sql, long segment,
            @NotNull List<ByteRange> ranges) throws SQLException {
        bodyReads.add(segment);
        rangeCounts.add(ranges.size());
        return super.readRanges(connection, sql, segment, ranges);
    }

    @Override
    public @NotNull List<SegmentRange> newestRanges(@NotNull Connection connection, @NotNull Sql sql,
            @NotNull EventFilter filter, long eventCursor, @Nullable SegmentRange after, int limit) throws SQLException {
        walks.add(limit);
        return super.newestRanges(connection, sql, filter, eventCursor, after, limit);
    }

    @Override
    public @NotNull List<SegmentRow> olderThan(@NotNull Connection connection, @NotNull Sql sql, long belowId,
            @NotNull PurgeCursor after, int limit) throws SQLException {
        List<SegmentRow> rows = super.olderThan(connection, sql, belowId, after, limit);
        listed += rows.size();
        onListed.accept(rows);
        return rows;
    }

    /**
     * Runs something between the moment a purge lists segments and the moment it looks at them.
     *
     * @param action gets the segments of each page
     */
    public void onListed(@NotNull Consumer<List<SegmentRow>> action) {
        onListed = action;
    }

    /**
     * How many segments purges listed, one that two pages held counted twice.
     *
     * @return the count
     */
    public int listed() {
        return listed;
    }

    /**
     * The limits of the statements that walked the covering index since the last call, in order, and
     * forgets them.
     *
     * @return one limit per statement
     */
    public @NotNull List<Integer> takeWalks() {
        List<Integer> out = List.copyOf(walks);
        walks.clear();
        return out;
    }

    /**
     * How many byte ranges each body read since the last call asked for, in order, and forgets them.
     *
     * @return one count per read
     */
    public @NotNull List<Integer> takeRangeCounts() {
        List<Integer> out = List.copyOf(rangeCounts);
        rangeCounts.clear();
        return out;
    }

    /**
     * The segments whose bodies were read since the last call, in order, and forgets them.
     *
     * @return the segment ids
     */
    public @NotNull List<Long> takeBodyReads() {
        List<Long> out = List.copyOf(bodyReads);
        bodyReads.clear();
        return out;
    }
}
