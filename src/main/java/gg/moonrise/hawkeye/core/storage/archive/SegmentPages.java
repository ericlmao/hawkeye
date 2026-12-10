package gg.moonrise.hawkeye.core.storage.archive;

import gg.moonrise.hawkeye.core.repository.archive.SegmentRange;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.storage.index.ReadPlan;
import gg.moonrise.hawkeye.core.storage.index.place.IdRuns;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Candidate segments of an archive read, a page at a time; an empty page ends them. */
public interface SegmentPages {

    /**
     * The next page of candidates.
     *
     * @return the page, in reading order; empty when there are no more
     * @throws SQLException when reading fails
     */
    @NotNull List<SegmentRow> next() throws SQLException;

    /**
     * The candidate segments of a read, page by page in reading order: those the segment index names when
     * it narrows the filter (their id ranges fetched first and ordered, then header and flags page by
     * page), else every segment whose id range overlaps the filter's, keyset-paged.
     *
     * @param segments    the segment repository
     * @param connection  a connection
     * @param sql         the shard's SQL context
     * @param filter      the filter
     * @param plan        the segment index's plan for the filter
     * @param cursor      the exclusive keyset bound, 0 for none
     * @param newestFirst the order
     * @return the pages
     * @throws SQLException when reading the planned segments' id ranges fails
     */
    static @NotNull SegmentPages of(@NotNull SegmentRepository segments, @NotNull Connection connection,
            @NotNull Sql sql, @NotNull EventFilter filter, @NotNull ReadPlan plan, long cursor, boolean newestFirst)
            throws SQLException {
        Optional<IdRuns> planned = plan.segments();
        if (planned.isEmpty()) {
            return new KeysetPages(segments, connection, sql, filter, cursor, newestFirst);
        }
        if (newestFirst && SegmentRepository.scattered(planned.get())) {
            return new WalkedPages(segments, connection, sql, filter, cursor, planned.get());
        }
        Comparator<SegmentRange> order = newestFirst
                ? Comparator.comparingLong(SegmentRange::lastId).thenComparingLong(SegmentRange::id).reversed()
                : Comparator.comparingLong(SegmentRange::firstId).thenComparingLong(SegmentRange::id);
        List<Long> ids = segments.ranges(connection, sql, planned.get(), filter.minId(), filter.maxId())
                .stream().filter(range -> cursor == 0 || (newestFirst ? range.firstId() < cursor : range.lastId() > cursor))
                .sorted(order).map(SegmentRange::id).toList();
        return new PlannedPages(segments, connection, sql, ids);
    }

    /** Every segment whose id range overlaps the filter's, by the {@code last_id}/{@code first_id} keyset. */
    @RequiredArgsConstructor
    final class KeysetPages implements SegmentPages {

        private final @NotNull SegmentRepository segmentRepository;
        private final @NotNull Connection connection;
        private final @NotNull Sql sql;
        private final @NotNull EventFilter filter;
        private final long cursor;
        private final boolean newestFirst;
        private @Nullable SegmentRow after;
        private boolean done;

        @Override
        public @NotNull List<SegmentRow> next() throws SQLException {
            if (done) {
                return List.of();
            }
            List<SegmentRow> page = segmentRepository.candidates(connection, sql, filter, cursor, after,
                    Archive.SEGMENT_PAGE, newestFirst);
            done = page.size() < Archive.SEGMENT_PAGE;
            if (!page.isEmpty()) {
                after = page.getLast();
            }
            return page;
        }
    }

    /**
     * The segments the segment index named, in reading order: small first pages, so a lookup that stops
     * after a segment or two fetches few headers.
     */
    @RequiredArgsConstructor
    final class PlannedPages implements SegmentPages {

        private final @NotNull SegmentRepository segmentRepository;
        private final @NotNull Connection connection;
        private final @NotNull Sql sql;
        private final @NotNull List<Long> ids;
        private int next;
        private int size = 4;

        @Override
        public @NotNull List<SegmentRow> next() throws SQLException {
            while (next < ids.size()) {
                List<Long> page = ids.subList(next, Math.min(ids.size(), next + size));
                next += page.size();
                size = Math.min(Archive.SEGMENT_PAGE, size * 2);
                List<SegmentRow> rows = segmentRepository.rows(connection, sql, page);
                if (!rows.isEmpty()) {
                    return rows;
                }
            }
            return List.of();
        }
    }

    /**
     * The segments the segment index named, newest first, when they are many (a busy place, an actor
     * seen all the time): the covering index is walked in reading order a page at a time and the named
     * ones are kept, so a lookup that fills its page from the newest segments never reads the id ranges
     * of the rest. A read of every candidate walks {@link Archive#MAX_WALK} ranges a statement.
     */
    @RequiredArgsConstructor
    final class WalkedPages implements SegmentPages {

        private final @NotNull SegmentRepository segmentRepository;
        private final @NotNull Connection connection;
        private final @NotNull Sql sql;
        private final @NotNull EventFilter filter;
        private final long cursor;
        private final @NotNull IdRuns planned;
        private final Deque<Long> pending = new ArrayDeque<>();
        private @Nullable SegmentRange after;
        private boolean walked;
        private int walk = Archive.FIRST_WALK;
        private int size = 4;

        @Override
        public @NotNull List<SegmentRow> next() throws SQLException {
            while (true) {
                while (pending.size() < size && !walked) {
                    List<SegmentRange> ranges = segmentRepository.newestRanges(connection, sql, filter, cursor, after,
                            walk);
                    walked = ranges.size() < walk;
                    if (!ranges.isEmpty()) {
                        after = ranges.getLast();
                    }
                    for (SegmentRange range : ranges) {
                        if (planned.contains(range.id())) {
                            pending.add(range.id());
                        }
                    }
                    walk = Math.min(Archive.MAX_WALK, walk * 4);
                }
                if (pending.isEmpty()) {
                    return List.of();
                }
                List<Long> page = new ArrayList<>(size);
                while (page.size() < size && !pending.isEmpty()) {
                    page.add(pending.poll());
                }
                size = Math.min(Archive.SEGMENT_PAGE, size * 2);
                List<SegmentRow> rows = segmentRepository.rows(connection, sql, page);
                if (!rows.isEmpty()) {
                    return rows;
                }
            }
        }
    }
}
