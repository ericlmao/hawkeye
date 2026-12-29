package gg.moonrise.hawkeye.core.repository.event;

import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.Interruption;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reads and writes the {@code event} table on a borrowed connection. Stateless: the caller owns the
 * connection and the transaction.
 */
@SpringComponent
public final class EventRepository {

    /** Rows per multi-row insert (10 columns each, well inside every engine's parameter limit). */
    public static final int ROWS_PER_STATEMENT = 500;

    /** Ids per {@code IN} list of a flag update. */
    public static final int IDS_PER_STATEMENT = 500;

    /** Rows an archiving pass reads first from a server engine; each later page is four times as large. */
    private static final int FIRST_ARCHIVE_PAGE = 1_024;

    /** The most rows an archiving pass asks a server engine for at once. */
    private static final int MAX_ARCHIVE_PAGE = 16_384;

    /** How often in a row the measured rows may have changed before they are read until the pass is left to the next. */
    private static final int ARCHIVE_MISSES = 3;

    /**
     * Inserts events, skipping ids that already exist (so retrying a batch whose commit result was lost
     * is harmless).
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param rows       the rows
     * @return the number of rows inserted
     * @throws SQLException when a statement fails
     */
    public int insert(@NotNull Connection connection, @NotNull Sql sql, @NotNull List<EventRow> rows)
            throws SQLException {
        int full = rows.size() - rows.size() % ROWS_PER_STATEMENT;
        return insert(connection, sql, rows.subList(0, full), ROWS_PER_STATEMENT)
                + insert(connection, sql, rows.subList(full, rows.size()), rows.size() - full);
    }

    /** Inserts rows with one statement, {@code size} at a time; their count is a multiple of it. */
    private static int insert(@NotNull Connection connection, @NotNull Sql sql, @NotNull List<EventRow> rows, int size)
            throws SQLException {
        if (rows.isEmpty()) {
            return 0;
        }
        int inserted = 0;
        String statementSql = sql.dialect().insertIgnoringDuplicates(sql.tables().event(), EventSql.COLUMNS, size);
        try (PreparedStatement statement = connection.prepareStatement(statementSql)) {
            for (int from = 0; from < rows.size(); from += size) {
                int index = 1;
                for (EventRow row : rows.subList(from, from + size)) {
                    index = bind(statement, index, row);
                }
                inserted += statement.executeUpdate();
            }
        }
        return inserted;
    }

    /**
     * Reads a page of events.
     *
     * @param connection  the connection
     * @param sql         the shard's SQL context
     * @param filter      the filter
     * @param cursor      the exclusive keyset bound, 0 for the first page
     * @param limit       the most rows
     * @param newestFirst the order
     * @return the rows in that order
     * @throws SQLException when the query fails
     */
    public @NotNull List<EventRow> find(@NotNull Connection connection, @NotNull Sql sql, @NotNull EventFilter filter,
            long cursor, int limit, boolean newestFirst) throws SQLException {
        return rows(connection, EventSql.select(sql.tables(), filter, cursor, limit, newestFirst), limit);
    }

    /**
     * Reads every event of a filter's area, in no useful order, in pages along the index on the position. Paging
     * {@link #find} through a large area reads and sorts all of it for every page; this reads it once.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param filter     a filter with an area
     * @param afterId    the exclusive lower id bound
     * @param pageSize   the most rows held at once
     * @param sink       receives each row; one that is stored while this reads may be missing
     * @throws SQLException when a query fails
     */
    public void scanArea(@NotNull Connection connection, @NotNull Sql sql, @NotNull EventFilter filter, long afterId,
            int pageSize, @NotNull Consumer<EventRow> sink) throws SQLException {
        if (afterId >= filter.maxId()) {
            return;
        }
        long minId = Math.max(filter.minId(), afterId + 1);
        for (EventFilter.WorldRange range : filter.positions()) {
            long from = range.from();
            while (true) {
                List<EventRow> page = scan(connection, sql, filter.within(range.between(from, range.to()), minId),
                        pageSize, sink);
                if (page.size() < pageSize) {
                    break;
                }
                // The page can end within a position, which may hold more events than a page of its own.
                long position = page.getLast().position();
                while (page.size() == pageSize && page.getLast().id() < filter.maxId()) {
                    page = scan(connection, sql, filter.within(range.between(position, position),
                            page.getLast().id() + 1), pageSize, sink);
                }
                // The last block of a world is Long.MAX_VALUE: there is no position after it.
                if (position == range.to()) {
                    break;
                }
                from = position + 1;
            }
        }
    }

    private static @NotNull List<EventRow> scan(@NotNull Connection connection, @NotNull Sql sql,
            @NotNull EventFilter filter, int limit, @NotNull Consumer<EventRow> sink) throws SQLException {
        Interruption.check();
        List<EventRow> page = rows(connection, EventSql.selectByPosition(sql.tables(), filter, limit), limit);
        page.forEach(sink);
        return page;
    }

    private static @NotNull List<EventRow> rows(@NotNull Connection connection, @NotNull BoundSql query, int limit)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            query.bind(statement);
            try (ResultSet rows = statement.executeQuery()) {
                List<EventRow> out = new ArrayList<>(Math.min(limit, 1024));
                while (rows.next()) {
                    out.add(read(rows));
                }
                return out;
            }
        }
    }

    /** Receives the payload of one row read by {@link #scanData}. */
    @FunctionalInterface
    public interface PayloadSink {

        /**
         * One row.
         *
         * @param id   its id
         * @param data its payload, or {@code null}
         */
        void accept(long id, byte @Nullable [] data);
    }

    /**
     * Reads the ids and payloads of a page of events without building rows (two columns instead of ten).
     *
     * @param connection  the connection
     * @param sql         the shard's SQL context
     * @param filter      the filter
     * @param cursor      the exclusive keyset bound, 0 for the first page
     * @param limit       the most rows
     * @param newestFirst the order
     * @param sink        receives each row in that order
     * @return how many rows were read
     * @throws SQLException when the query fails
     */
    public int scanData(@NotNull Connection connection, @NotNull Sql sql, @NotNull EventFilter filter, long cursor,
            int limit, boolean newestFirst, @NotNull PayloadSink sink) throws SQLException {
        BoundSql query = EventSql.selectData(sql.tables(), filter, cursor, limit, newestFirst);
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            query.bind(statement);
            try (ResultSet rows = statement.executeQuery()) {
                int read = 0;
                while (rows.next()) {
                    sink.accept(rows.getLong(1), rows.getBytes(2));
                    read++;
                }
                return read;
            }
        }
    }

    /**
     * Counts matching events.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param filter     the filter
     * @return the count
     * @throws SQLException when the query fails
     */
    public long count(@NotNull Connection connection, @NotNull Sql sql, @NotNull EventFilter filter)
            throws SQLException {
        BoundSql query = EventSql.count(sql.tables(), filter);
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            query.bind(statement);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getLong(1) : 0;
            }
        }
    }

    /**
     * The largest id in the hot table (an index lookup on the primary key).
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @return the id, or 0 when the table is empty
     * @throws SQLException when the query fails
     */
    public long newestId(@NotNull Connection connection, @NotNull Sql sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT MAX(id) FROM " + sql.tables().event());
                ResultSet rows = statement.executeQuery()) {
            return rows.next() ? rows.getLong(1) : 0;
        }
    }

    /**
     * The smallest id in the hot table (an index lookup on the primary key).
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @return the id, or 0 when the table is empty
     * @throws SQLException when the query fails
     */
    public long oldestId(@NotNull Connection connection, @NotNull Sql sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT MIN(id) FROM " + sql.tables().event());
                ResultSet rows = statement.executeQuery()) {
            return rows.next() ? rows.getLong(1) : 0;
        }
    }

    /**
     * Whether at least {@code count} events lie below an id: one step along the primary key past the
     * first {@code count - 1} of them, never a read of the rows.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param afterId    the exclusive lower id bound
     * @param belowId    the exclusive id bound
     * @param count      how many events, at least 1
     * @return {@code true} when there are that many
     * @throws SQLException when the query fails
     */
    public boolean hasAtLeast(@NotNull Connection connection, @NotNull Sql sql, long afterId, long belowId, int count)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT id FROM " + sql.tables().event()
                + " WHERE id > ? AND id < ? ORDER BY id LIMIT 1 OFFSET ?")) {
            statement.setLong(1, afterId);
            statement.setLong(2, belowId);
            statement.setInt(3, count - 1);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    /**
     * Whether the payloads of the events between two ids reach a number of bytes. It reads every row in between, so
     * ask {@link #hasAtLeast} first: when that is {@code false}, there are few enough. {@code LENGTH} stands directly
     * on the column: SQLite then takes it from the row's header, while a subquery that selects {@code data} first
     * makes every engine copy the payloads.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param afterId    the exclusive lower id bound
     * @param belowId    the exclusive id bound
     * @param bytes      the payload bytes
     * @return {@code true} when their payloads hold at least that many bytes
     * @throws SQLException when the query fails
     */
    public boolean payloadAtLeast(@NotNull Connection connection, @NotNull Sql sql, long afterId, long belowId,
            long bytes) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT SUM(LENGTH(data)) FROM "
                + sql.tables().event() + " WHERE id > ? AND id < ? AND data IS NOT NULL")) {
            statement.setLong(1, afterId);
            statement.setLong(2, belowId);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() && rows.getLong(1) >= bytes;
            }
        }
    }

    /**
     * The smallest id above a floor (an index seek on the primary key).
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param afterId    the exclusive lower bound
     * @return the id, or 0 when there is none
     * @throws SQLException when the query fails
     */
    public long oldestIdAfter(@NotNull Connection connection, @NotNull Sql sql, long afterId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT MIN(id) FROM " + sql.tables().event()
                + " WHERE id > ?")) {
            statement.setLong(1, afterId);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getLong(1) : 0;
            }
        }
    }

    /**
     * Sets or clears the rolled-back flag.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param ids        the event ids
     * @param rolledBack the new value
     * @return the number of rows updated
     * @throws SQLException when a statement fails
     */
    public int setRolledBack(@NotNull Connection connection, @NotNull Sql sql, @NotNull Collection<Long> ids,
            boolean rolledBack) throws SQLException {
        List<Long> all = List.copyOf(ids);
        int updated = 0;
        for (int from = 0; from < all.size(); from += IDS_PER_STATEMENT) {
            BoundSql update = EventSql.setRolledBack(sql.tables(),
                    all.subList(from, Math.min(all.size(), from + IDS_PER_STATEMENT)), rolledBack);
            try (PreparedStatement statement = connection.prepareStatement(update.sql())) {
                update.bind(statement);
                updated += statement.executeUpdate();
            }
        }
        return updated;
    }

    /**
     * Replaces the payload of events (a data migration filling in what older builds did not keep).
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param data       event id to its new encoded payload
     * @return the number of rows updated (an event packed into the archive meanwhile is not)
     * @throws SQLException when the statement fails
     */
    public int setData(@NotNull Connection connection, @NotNull Sql sql, @NotNull Map<Long, byte[]> data)
            throws SQLException {
        if (data.isEmpty()) {
            return 0;
        }
        int updated = 0;
        try (PreparedStatement statement = connection.prepareStatement("UPDATE " + sql.tables().event()
                + " SET data = ? WHERE id = ?")) {
            for (Map.Entry<Long, byte[]> entry : data.entrySet()) {
                statement.setBytes(1, entry.getValue());
                statement.setLong(2, entry.getKey());
                statement.addBatch();
            }
            for (int count : statement.executeBatch()) {
                updated += Math.max(0, count);
            }
        }
        return updated;
    }

    /**
     * Deletes up to {@code limit} of the oldest events below an id.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param belowId    the exclusive upper id bound
     * @param worlds     world ids to purge, or empty for every world
     * @param limit      the most rows
     * @return the number of rows deleted
     * @throws SQLException when the statement fails
     */
    public int deleteBatch(@NotNull Connection connection, @NotNull Sql sql, long belowId,
            @NotNull Collection<Integer> worlds, int limit) throws SQLException {
        BoundSql delete = EventSql.deleteBatch(sql.dialect(), sql.tables(), belowId, worlds, limit);
        try (PreparedStatement statement = connection.prepareStatement(delete.sql())) {
            delete.bind(statement);
            return statement.executeUpdate();
        }
    }

    /**
     * The oldest events below an id, read without a lock: an archiving pass reads them in auto-commit
     * mode, encodes them, and checks them with {@link #lockUnchanged} inside the transaction that stores
     * the segment and deletes them.
     *
     * <p>SQLite reads row by row, so the read ends where the budget does. The drivers of the server engines receive
     * the whole result of a statement before they return its first row, so there the rows are read in pages that cannot
     * exceed the budget: while payloads are small the server leaves out every one above its share ({@link #light}),
     * and from a large one on it returns a page only if it fits as a whole ({@link #fitting}). A row written into a page that was read already is not returned
     * and waits for the next pass. When the rows keep changing, the read ends with what it has, and
     * {@link ArchiveRows#capped()} is {@code false}.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param afterId      the exclusive lower id bound (rows at or below it are skipped)
     * @param belowId      the exclusive id bound
     * @param limit        the most rows
     * @param maxDataBytes the most payload ({@code data}) bytes in all: the read stops before the row that
     *                     would go past it, but always returns at least one row
     * @return the rows, oldest first, and whether the budget stopped the read
     * @throws SQLException when a query fails
     */
    public @NotNull ArchiveRows oldestForArchive(@NotNull Connection connection, @NotNull Sql sql, long afterId,
            long belowId, int limit, long maxDataBytes) throws SQLException {
        if (sql.dialect() == Dialect.SQLITE) {
            return rowByRow(connection, sql, afterId, belowId, limit, maxDataBytes);
        }
        List<EventRow> out = new ArrayList<>();
        boolean light = light(connection, sql, afterId, belowId, limit, maxDataBytes, out);
        long left = maxDataBytes - dataBytes(out);
        if (light) {
            return new ArchiveRows(out, left <= 0);
        }
        long at = out.isEmpty() ? afterId : out.getLast().id();
        int page = FIRST_ARCHIVE_PAGE;
        int misses = 0;
        while (out.size() < limit) {
            int wanted = Math.min(page, limit - out.size());
            List<EventRow> rows = fitting(connection, sql, at, belowId, wanted, left);
            boolean whole = !rows.isEmpty();
            if (!whole) {
                List<Long> lengths = lengths(connection, sql, at, belowId, wanted);
                if (lengths.isEmpty()) {
                    break;
                }
                int fits = prefix(lengths, left);
                if (fits == 0 && !out.isEmpty()) {
                    return new ArchiveRows(out, true);
                }
                // One row above the budget is a pass of its own.
                rows = fitting(connection, sql, at, belowId, Math.max(1, fits), fits == 0 ? Long.MAX_VALUE : left);
                if (rows.isEmpty()) {
                    // A late event came between the two statements, or a purge took the rows.
                    if (++misses == ARCHIVE_MISSES || Thread.currentThread().isInterrupted()) {
                        return new ArchiveRows(out, false);
                    }
                    continue;
                }
            }
            misses = 0;
            out.addAll(rows);
            at = rows.getLast().id();
            left -= dataBytes(rows);
            if (whole && rows.size() < wanted) {
                break;
            }
            // The rows may differ from the ones that were measured, so only the next row tells whether there is room.
            page = whole ? Math.min(page * 4, MAX_ARCHIVE_PAGE) : 1;
        }
        return new ArchiveRows(out, left <= 0);
    }

    /** {@link #oldestForArchive} on an engine whose driver steps through the rows. */
    private static @NotNull ArchiveRows rowByRow(@NotNull Connection connection, @NotNull Sql sql, long afterId,
            long belowId, int limit, long maxDataBytes) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + String.join(", ", EventSql.COLUMNS)
                + " FROM " + sql.tables().event() + " WHERE id > ? AND id < ? ORDER BY id LIMIT ?")) {
            statement.setLong(1, afterId);
            statement.setLong(2, belowId);
            statement.setInt(3, limit);
            try (ResultSet rows = statement.executeQuery()) {
                List<EventRow> out = new ArrayList<>(Math.min(limit, 1 << 16));
                long dataBytes = 0;
                while (rows.next()) {
                    EventRow row = read(rows);
                    long size = row.data() == null ? 0 : row.data().length;
                    if (!out.isEmpty() && dataBytes + size > maxDataBytes) {
                        return new ArchiveRows(out, true);
                    }
                    dataBytes += size;
                    out.add(row);
                }
                return new ArchiveRows(out, dataBytes >= maxDataBytes);
            }
        }
    }

    private static long dataBytes(@NotNull List<EventRow> rows) {
        return rows.stream().mapToLong(row -> row.data() == null ? 0 : row.data().length).sum();
    }

    /**
     * Reads rows as long as their payloads are small, with one pass of the server over each page. Every payload may take
     * an equal share of what is left of the budget; the server sends only the length of a larger one, so no page can
     * exceed the budget, whatever commits meanwhile. The rows before such a payload are kept. The largest payload seen
     * so far limits the pages, so that the next one of its kind fits its share.
     *
     * @param out receives the rows
     * @return {@code true} when there are no more rows or the limit is reached; {@code false} when a payload is too large
     *         for its share even of the smallest page
     */
    private static boolean light(@NotNull Connection connection, @NotNull Sql sql, long afterId, long belowId,
            int limit, long maxDataBytes, @NotNull List<EventRow> out) throws SQLException {
        long left = maxDataBytes;
        long at = afterId;
        int page = FIRST_ARCHIVE_PAGE;
        long longest = 1;
        while (out.size() < limit) {
            int wanted = Math.min(page, limit - out.size());
            List<EventRow> rows = new ArrayList<>(wanted);
            long share = left / wanted;
            long largest = lightPage(connection, sql, at, belowId, wanted, share, rows);
            out.addAll(rows);
            left -= dataBytes(rows);
            longest = Math.max(longest, largest);
            long most = Math.min(MAX_ARCHIVE_PAGE, left / longest);
            if (largest > share) {
                if (most < FIRST_ARCHIVE_PAGE) {
                    return false;
                }
                page = (int) most;
            } else if (rows.size() < wanted) {
                return true;
            } else {
                page = (int) Math.max(FIRST_ARCHIVE_PAGE, Math.min(page * 4L, most));
            }
            at = rows.isEmpty() ? at : rows.getLast().id();
        }
        return true;
    }

    /**
     * Reads the {@code limit} oldest rows between two ids up to the first whose payload is larger than {@code share}.
     *
     * @return the length of the largest payload among them, also of one that was left out; 0 without any
     */
    private static long lightPage(@NotNull Connection connection, @NotNull Sql sql, long afterId, long belowId,
            int limit, long share, @NotNull List<EventRow> out) throws SQLException {
        String columns = String.join(", ", EventSql.COLUMNS.subList(0, EventSql.COLUMNS.size() - 1));
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + columns
                + ", CASE WHEN LENGTH(data) <= ? THEN data END, LENGTH(data) FROM " + sql.tables().event()
                + " WHERE id > ? AND id < ? ORDER BY id LIMIT ?")) {
            statement.setLong(1, share);
            statement.setLong(2, afterId);
            statement.setLong(3, belowId);
            statement.setInt(4, limit);
            try (ResultSet rows = statement.executeQuery()) {
                long largest = 0;
                while (rows.next()) {
                    largest = Math.max(largest, rows.getLong(11));
                    if (largest <= share) {
                        out.add(read(rows));
                    }
                }
                return largest;
            }
        }
    }

    /**
     * The {@code limit} oldest rows between two ids, or none when their payloads are larger than {@code maxDataBytes}.
     * The server adds the lengths up in the same statement, so in the same snapshot: a large row that commits at that
     * moment cannot be received unmeasured.
     */
    private static @NotNull List<EventRow> fitting(@NotNull Connection connection, @NotNull Sql sql, long afterId,
            long belowId, int limit, long maxDataBytes) throws SQLException {
        String event = sql.tables().event();
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + String.join(", ", EventSql.COLUMNS)
                + " FROM " + event + " WHERE id > ? AND id < ? AND (SELECT COALESCE(SUM(size), 0) FROM (SELECT "
                + "LENGTH(data) AS size FROM " + event + " WHERE id > ? AND id < ? ORDER BY id LIMIT ?) AS page) <= ? "
                + "ORDER BY id LIMIT ?")) {
            statement.setLong(1, afterId);
            statement.setLong(2, belowId);
            statement.setLong(3, afterId);
            statement.setLong(4, belowId);
            statement.setInt(5, limit);
            statement.setLong(6, maxDataBytes);
            statement.setInt(7, limit);
            try (ResultSet rows = statement.executeQuery()) {
                List<EventRow> out = new ArrayList<>(limit);
                while (rows.next()) {
                    out.add(read(rows));
                }
                return out;
            }
        }
    }

    /** The payload bytes of the {@code limit} oldest rows between two ids, 0 for a row without a payload. */
    private static @NotNull List<Long> lengths(@NotNull Connection connection, @NotNull Sql sql, long afterId,
            long belowId, int limit) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT LENGTH(data) FROM "
                + sql.tables().event() + " WHERE id > ? AND id < ? ORDER BY id LIMIT ?")) {
            statement.setLong(1, afterId);
            statement.setLong(2, belowId);
            statement.setInt(3, limit);
            try (ResultSet rows = statement.executeQuery()) {
                List<Long> out = new ArrayList<>(limit);
                while (rows.next()) {
                    out.add(rows.getLong(1));
                }
                return out;
            }
        }
    }

    /** How many of the first lengths add up to at most a number of bytes. */
    private static int prefix(@NotNull List<Long> lengths, long maxDataBytes) {
        long sum = 0;
        for (int i = 0; i < lengths.size(); i++) {
            sum += lengths.get(i);
            if (sum > maxDataBytes) {
                return i;
            }
        }
        return lengths.size();
    }

    /**
     * Locks the hot rows in the id range of rows read earlier and tells whether every one of those rows is
     * still there with the same flags, the only column a statement updates ({@link #setRolledBack}). Rows
     * in the range that were not read (written later) are ignored. MySQL and PostgreSQL lock with
     * {@code FOR UPDATE} until the transaction ends; on SQLite the transaction already holds the database's
     * write lock ({@code Database#transaction}).
     *
     * @param connection a connection inside a transaction
     * @param sql        the shard's SQL context
     * @param rows       the rows read earlier, with distinct ids
     * @return whether one of them was deleted or changed, and if not, whether others are in their range
     * @throws SQLException when the query fails
     */
    public @NotNull LockedRange lockUnchanged(@NotNull Connection connection, @NotNull Sql sql,
            @NotNull List<EventRow> rows) throws SQLException {
        if (rows.isEmpty()) {
            return LockedRange.ALONE;
        }
        List<EventRow> sorted = rows.stream().sorted(Comparator.comparingLong(EventRow::id)).toList();
        String lock = sql.dialect() == Dialect.SQLITE ? "" : " FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement("SELECT id, flags FROM " + sql.tables().event()
                + " WHERE id BETWEEN ? AND ? ORDER BY id" + lock)) {
            statement.setLong(1, sorted.getFirst().id());
            statement.setLong(2, sorted.getLast().id());
            try (ResultSet stored = statement.executeQuery()) {
                int next = 0;
                boolean others = false;
                while (stored.next() && next < sorted.size()) {
                    long id = stored.getLong(1);
                    EventRow expected = sorted.get(next);
                    if (id > expected.id()) {
                        return LockedRange.CHANGED;
                    }
                    if (id < expected.id()) {
                        others = true;
                        continue;
                    }
                    if (stored.getInt(2) != expected.flags()) {
                        return LockedRange.CHANGED;
                    }
                    next++;
                }
                if (next < sorted.size()) {
                    return LockedRange.CHANGED;
                }
                return others ? LockedRange.SHARED : LockedRange.ALONE;
            }
        }
    }

    /**
     * Deletes events by id.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param ids        the event ids
     * @return the number deleted
     * @throws SQLException when a statement fails
     */
    public int deleteIds(@NotNull Connection connection, @NotNull Sql sql, @NotNull Collection<Long> ids)
            throws SQLException {
        List<Long> all = List.copyOf(ids);
        int deleted = 0;
        for (int from = 0; from < all.size(); from += IDS_PER_STATEMENT) {
            List<Long> chunk = all.subList(from, Math.min(all.size(), from + IDS_PER_STATEMENT));
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM " + sql.tables().event()
                    + " WHERE id IN (" + Dialect.placeholders(chunk.size()) + ")")) {
                for (int i = 0; i < chunk.size(); i++) {
                    statement.setLong(i + 1, chunk.get(i));
                }
                deleted += statement.executeUpdate();
            }
        }
        return deleted;
    }

    /**
     * Deletes every event in an id range, in one statement.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param first      the smallest id
     * @param last       the largest id
     * @return the number deleted
     * @throws SQLException when the statement fails
     */
    public int deleteRange(@NotNull Connection connection, @NotNull Sql sql, long first, long last)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("DELETE FROM " + sql.tables().event()
                + " WHERE id BETWEEN ? AND ?")) {
            statement.setLong(1, first);
            statement.setLong(2, last);
            return statement.executeUpdate();
        }
    }

    private static int bind(@NotNull PreparedStatement statement, int start, @NotNull EventRow row)
            throws SQLException {
        int index = start;
        statement.setLong(index++, row.id());
        statement.setInt(index++, row.world());
        statement.setLong(index++, row.position());
        statement.setInt(index++, row.actor());
        statement.setInt(index++, row.action());
        statement.setInt(index++, row.subject());
        setOptionalInt(statement, index++, row.secondary());
        setOptionalInt(statement, index++, row.amount());
        statement.setInt(index++, row.flags());
        if (row.data() == null) {
            statement.setNull(index++, Types.BINARY);
        } else {
            statement.setBytes(index++, row.data());
        }
        return index;
    }

    private static void setOptionalInt(@NotNull PreparedStatement statement, int index, int value)
            throws SQLException {
        if (value == 0) {
            statement.setNull(index, Types.INTEGER);
        } else {
            statement.setInt(index, value);
        }
    }

    private static @NotNull EventRow read(@NotNull ResultSet rows) throws SQLException {
        return new EventRow(rows.getLong(1), rows.getInt(2), rows.getLong(3), rows.getInt(4), rows.getInt(5),
                rows.getInt(6), rows.getInt(7), rows.getInt(8), rows.getInt(9), rows.getBytes(10));
    }
}
