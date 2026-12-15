package gg.moonrise.hawkeye.core.repository.coreprotect.packed;

import gg.moonrise.hawkeye.core.repository.coreprotect.codec.ColdSegmentCodec;
import gg.moonrise.hawkeye.core.repository.coreprotect.reader.TableScan;
import gg.moonrise.hawkeye.entity.importer.source.SourceCursor;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Time order over the packed layout of the {@code ericlmao/CoreProtect} fork ({@link PackedStore}): each
 * table is read a UTC day at a time. A day's segments hold its rows ordered by place, a compacted day in
 * a few segments that each span the whole day, so nothing smaller than the day can be read in time order:
 * every segment of the day is decoded, together with the day's rows still waiting in the ordinary table,
 * into a {@link SortSpool} on disk, whose buckets are then sorted and handed out by {@code (time, rowid)}.
 * Row ids are kept when a row is packed, so a cursor means the same row whether it waited or was packed
 * when the cursor was stored, and a resumed run decodes the cursor's day again and continues after it.
 *
 * <p>One day of one table is read in a single transaction. Reading is sequential: a cursor other than
 * the last row handed out starts the table's day over. Used by one thread; closing deletes the spool
 * files.
 */
@Slf4j
public final class PackedScan implements TableScan, AutoCloseable {

    /** How many spooled bytes one bucket may hold before it is divided again instead of sorted in memory. */
    public static final long BUCKET_BYTES = 4L << 20;

    /** The rows one bucket of a day's first division is meant to hold. */
    private static final int BUCKET_ROWS = 16_384;

    private static final String SPOOL_SUFFIX = ".spool";

    private static final Comparator<SourceRow> ORDER = Comparator.comparingLong(SourceRow::time)
            .thenComparingLong(SourceRow::rowId);

    private final @NotNull PackedStore store;
    private final @NotNull Path folder;
    private final long bucketBytes;
    private final Map<SourceTable, Stream> streams = new EnumMap<>(SourceTable.class);
    private int spools;

    /**
     * A scan. Spool files left in the folder by a run that did not end are deleted.
     *
     * @param store  the packed store
     * @param folder where spool files are written (created when missing); on disk, not a RAM-backed folder
     * @throws SQLException when the folder cannot be prepared
     */
    public PackedScan(@NotNull PackedStore store, @NotNull Path folder) throws SQLException {
        this(store, folder, BUCKET_BYTES);
    }

    /**
     * A scan with its own bucket limit.
     *
     * @param store       the packed store
     * @param folder      where spool files are written
     * @param bucketBytes how many spooled bytes one bucket may hold before it is divided again
     * @throws SQLException when the folder cannot be prepared
     */
    public PackedScan(@NotNull PackedStore store, @NotNull Path folder, long bucketBytes) throws SQLException {
        this.store = store;
        this.folder = folder;
        this.bucketBytes = bucketBytes;
        try {
            Files.createDirectories(folder);
            try (DirectoryStream<Path> stale = Files.newDirectoryStream(folder, "*" + SPOOL_SUFFIX)) {
                for (Path file : stale) {
                    Files.deleteIfExists(file);
                }
            }
        } catch (IOException e) {
            throw new SQLException("the import spool folder " + folder + " cannot be used: " + e, e);
        }
    }

    @Override
    public @NotNull List<SourceRow> read(@NotNull SourceTable table, @NotNull SourceCursor after, int limit)
            throws SQLException {
        if (limit <= 0) {
            return List.of();
        }
        Stream stream = streams.get(table);
        if (stream == null || !stream.position.equals(after)) {
            if (stream != null) {
                stream.close();
            }
            stream = new Stream(table, after);
            streams.put(table, stream);
        }
        try {
            return stream.next(limit);
        } catch (IOException e) {
            throw new SQLException("the import spool in " + folder + " failed: " + e, e);
        }
    }

    @Override
    public long remaining(@NotNull SourceTable table, @NotNull SourceCursor after) throws SQLException {
        Stream stream = streams.get(table);
        if (stream == null || !stream.position.equals(after) || stream.day == Stream.NO_DAY) {
            return store.rowsAfter(table, after.time());
        }
        return stream.buffered() + store.rowsAfter(table, (stream.day + 1) * PackedStore.DAY_SECONDS - 1);
    }

    /** A time-order cursor does not depend on where its row is stored: it is kept. */
    @Override
    public @NotNull SourceCursor anchor(@NotNull SourceTable table, @NotNull SourceCursor cursor) {
        return cursor;
    }

    @Override
    public void close() {
        for (Stream stream : streams.values()) {
            stream.close();
        }
        streams.clear();
    }

    private @NotNull Path spoolFile() {
        return folder.resolve("day-" + ProcessHandle.current().pid() + "-" + spools++ + SPOOL_SUFFIX);
    }

    /** One table's place in the scan: the day it is on, that day's spools and the sorted rows of one bucket. */
    private final class Stream {

        private static final long NO_DAY = Long.MIN_VALUE;

        private final @NotNull SourceTable table;
        private final @NotNull PackedRows rows;
        private final Deque<SortSpool> spools = new ArrayDeque<>();
        private final Deque<SourceRow> sorted = new ArrayDeque<>();
        private @NotNull SourceCursor position;
        private @Nullable List<Long> days;
        private int nextDay;
        private long day = NO_DAY;
        private Map<Long, Integer> flags = Map.of();

        private Stream(@NotNull SourceTable table, @NotNull SourceCursor after) throws SQLException {
            this.table = table;
            this.rows = new PackedRows(table, store);
            this.position = after;
        }

        private @NotNull List<SourceRow> next(int limit) throws SQLException, IOException {
            while (sorted.isEmpty()) {
                if (!sortNextBucket() && !openNextDay()) {
                    return List.of();
                }
            }
            List<SourceRow> page = new ArrayList<>(Math.min(limit, sorted.size()));
            while (page.size() < limit && !sorted.isEmpty()) {
                page.add(sorted.removeFirst());
            }
            position = page.getLast().cursor();
            return page;
        }

        private long buffered() {
            long count = sorted.size();
            for (SortSpool spool : spools) {
                count += spool.remaining();
            }
            return count;
        }

        /** Sorts the next bucket of the day into {@link #sorted}; {@code false} when the day has no more. */
        private boolean sortNextBucket() throws SQLException, IOException {
            while (!spools.isEmpty()) {
                SortSpool spool = spools.peek();
                if (!spool.hasNext()) {
                    spools.pop().close();
                    continue;
                }
                if (spool.nextBytes() > bucketBytes && spool.canRefine()) {
                    spools.push(spool.refineNext(spoolFile(), bucketBytes));
                    continue;
                }
                List<SourceRow> bucket = new ArrayList<>();
                for (SortSpool.Entry entry : spool.readNext()) {
                    bucket.add(rows.row(entry.rowId(), entry.values(), flags.get(entry.rowId())));
                }
                bucket.sort(ORDER);
                sorted.addAll(bucket);
                if (!sorted.isEmpty()) {
                    return true;
                }
            }
            return false;
        }

        /** Spools the next day that has rows after the cursor; {@code false} when the table is read to its end. */
        private boolean openNextDay() throws SQLException, IOException {
            if (days == null) {
                days = store.days(table, Math.floorDiv(Math.max(0, position.time()), PackedStore.DAY_SECONDS));
            }
            while (nextDay < days.size()) {
                day = days.get(nextDay++);
                if (spool(day) > 0) {
                    return true;
                }
            }
            return false;
        }

        private long spool(long day) throws SQLException, IOException {
            long[] added = new long[1];
            long began = System.nanoTime();
            SourceCursor after = position;
            try {
                store.snapshot(() -> {
                    List<PackedStore.Segment> segments = store.segments(table, day);
                    long expected = 0;
                    long first = Long.MAX_VALUE;
                    long last = Long.MIN_VALUE;
                    for (PackedStore.Segment segment : segments) {
                        expected += segment.rowCount();
                        first = Math.min(first, segment.startRowId());
                        last = Math.max(last, segment.endRowId());
                    }
                    flags = segments.isEmpty() ? Map.of() : store.flags(table, first, last);
                    SortSpool spool = open(day, expected);
                    spools.push(spool);
                    for (PackedStore.Segment segment : segments) {
                        ColdSegmentCodec.Rows decoded = store.rows(table, segment);
                        for (int row = 0; row < decoded.size(); row++) {
                            added[0] += add(spool, after, decoded.getRowId(row), decoded.getValues(row));
                        }
                    }
                    store.waiting(table, day, (rowId, values) -> added[0] += add(spool, after, rowId, values));
                    finish(spool);
                });
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
            log.debug("Spooled day {} of the CoreProtect table {}: {} row(s) in {} ms", day, table.tableName(),
                    added[0], (System.nanoTime() - began) / 1_000_000);
            return added[0];
        }

        private @NotNull SortSpool open(long day, long expected) {
            try {
                long from = day * PackedStore.DAY_SECONDS;
                return SortSpool.byTime(spoolFile(), from, from + PackedStore.DAY_SECONDS - 1,
                        (int) Math.min(SortSpool.MAX_BUCKETS, expected / BUCKET_ROWS + 1));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /** Adds a row that lies after the cursor; returns how many were added. */
        private int add(@NotNull SortSpool spool, @NotNull SourceCursor after, long rowId, Object @NotNull [] values) {
            long time = rows.time(values);
            if (time < after.time() || time == after.time() && rowId <= after.rowId()) {
                return 0;
            }
            try {
                spool.add(time, rowId, values);
                return 1;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private void finish(@NotNull SortSpool spool) {
            try {
                spool.finish();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private void close() {
            while (!spools.isEmpty()) {
                try {
                    spools.pop().close();
                } catch (IOException e) {
                    log.warn("Could not delete an import spool file in {}", folder, e);
                }
            }
            sorted.clear();
        }
    }
}
