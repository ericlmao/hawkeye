package gg.moonrise.hawkeye.core.service.importer.pipeline;

import gg.moonrise.hawkeye.entity.importer.source.SourceCursor;
import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import java.sql.SQLException;
import java.util.Collection;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * The run's estimate of the source rows still to read, for progress only: the rows counted last, less those read since.
 * Counting asks the source per table ({@code CoreProtectSource#remaining}). In rowid order that costs nothing, but on
 * ClickHouse it is a full count that can time out, so between two counts there, failed ones included, passes
 * {@link #TIME_ORDER_MILLIS}. Only the end of a run that leaves rows for the next one counts regardless
 * ({@link #count}). A failure keeps the previous estimate (0 before the first) and never fails the import.
 * The first failure is logged at DEBUG, later ones are not. Used by the import thread only.
 */
@Slf4j
public final class RowEstimate {

    /** How long after a count of a source in time order the next one waits. */
    public static final long TIME_ORDER_MILLIS = 10 * 60_000L;

    private final @NotNull Counter counter;
    private final @NotNull String description;
    private final long betweenMillis;
    private long counted;
    private long readWhenCounted;
    private long triedMillis;
    private boolean tried;
    private boolean failed;

    /**
     * An estimate with nothing counted yet.
     *
     * @param counter       counts the rows after a cursor
     * @param description   the source, for the log
     * @param betweenMillis how long {@link #refresh} waits after a count before it counts again
     */
    public RowEstimate(@NotNull Counter counter, @NotNull String description, long betweenMillis) {
        this.counter = counter;
        this.description = description;
        this.betweenMillis = betweenMillis;
    }

    /**
     * Counts again, unless the last count is too recent.
     *
     * @param tables    the tables
     * @param cursors   where each table continues
     * @param rowsRead  the rows the run has read
     * @param nowMillis the current time
     * @return the estimate
     */
    public long refresh(@NotNull Collection<SourceTable> tables, @NotNull Function<SourceTable, SourceCursor> cursors,
            long rowsRead, long nowMillis) {
        return tried && nowMillis - triedMillis < betweenMillis ? left(rowsRead)
                : count(tables, cursors, rowsRead, nowMillis);
    }

    /**
     * Counts again.
     *
     * @param tables    the tables
     * @param cursors   where each table continues
     * @param rowsRead  the rows the run has read
     * @param nowMillis the current time
     * @return the new estimate, or the previous one when counting failed
     */
    public long count(@NotNull Collection<SourceTable> tables, @NotNull Function<SourceTable, SourceCursor> cursors,
            long rowsRead, long nowMillis) {
        tried = true;
        triedMillis = nowMillis;
        long sum = 0;
        try {
            for (SourceTable table : tables) {
                sum += counter.remaining(table, cursors.apply(table));
            }
        } catch (SQLException e) {
            if (!failed) {
                failed = true;
                log.debug("Could not estimate the rows left in {}; progress keeps the previous estimate",
                        description, e);
            }
            return left(rowsRead);
        }
        counted = sum;
        readWhenCounted = rowsRead;
        return sum;
    }

    /**
     * The estimate from the last count.
     *
     * @param rowsRead the rows the run has read
     * @return rows, 0 before the first count
     */
    public long left(long rowsRead) {
        return Math.max(0, counted - (rowsRead - readWhenCounted));
    }

    /** Counts the rows of one table after a cursor. */
    @FunctionalInterface
    public interface Counter {

        /**
         * About how many rows follow a cursor.
         *
         * @param table the table
         * @param after the last row consumed
         * @return the estimate
         * @throws SQLException when counting fails
         */
        long remaining(@NotNull SourceTable table, @NotNull SourceCursor after) throws SQLException;
    }
}
