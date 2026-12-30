package gg.moonrise.hawkeye.core.repository.event;

import gg.moonrise.hawkeye.core.sql.Dialect;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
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

    /** Payload bytes per multi-row insert, unless one row alone has more. */
    static final int STATEMENT_BYTES = 4 * 1024 * 1024;

    /**
     * {@link #STATEMENT_BYTES} for MySQL and MariaDB. A statement may not be larger than {@code max_allowed_packet}
     * there (some servers are set to 4 MiB), and the driver writes some bytes as two.
     */
    static final int MYSQL_STATEMENT_BYTES = 1024 * 1024;

    /** Ids per {@code IN} list of a flag update. */
    public static final int IDS_PER_STATEMENT = 500;

    /** How many events of any world a batch of a purge by world looks at by id, for each one it may delete. */
    private static final int PURGE_WINDOW = 10;

    /** Payloads per statement of {@link #setData}: each row is looked for among all of them. */
    static final int PAYLOADS_PER_STATEMENT = 100;

    /** Rows an archiving pass reads first from a server engine; each later page is four times as large. */
    private static final int FIRST_ARCHIVE_PAGE = 1_024;

    /** The most rows an archiving pass asks a server engine for at once. */
    private static final int MAX_ARCHIVE_PAGE = 16_384;

    /** Where the length of a payload is in a row of {@link #archivePage}: after the columns of the event. */
    private static final int LENGTH_COLUMN = EventSql.COLUMNS.size() + 1;

    /** How often in a row the next row may be gone before its payload is read; then the next run goes on. */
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
        int inserted = 0;
        int from = 0;
        while (from < rows.size()) {
            // As many statements of the same size in a row as there are, so that the text is made once.
            int size = insertRows(sql.dialect(), rows, from);
            String statementSql = sql.dialect().insertIgnoringDuplicates(sql.tables().event(), EventSql.COLUMNS,
                    size);
            try (PreparedStatement statement = connection.prepareStatement(statementSql)) {
                do {
                    int index = 1;
                    for (EventRow row : rows.subList(from, from + size)) {
                        index = bind(statement, index, row);
                    }
                    inserted += statement.executeUpdate();
                    from += size;
                } while (from < rows.size() && insertRows(sql.dialect(), rows, from) == size);
            }
        }
        return inserted;
    }

    /**
     * Whether {@link #insert} stores the rows with one statement. The engines store all rows of a statement or none, so
     * such an insert needs no transaction around it.
     *
     * @param dialect the engine
     * @param rows    the rows
     * @return {@code false} when it takes several statements
     */
    public static boolean fitsOneStatement(@NotNull Dialect dialect, @NotNull List<EventRow> rows) {
        return insertRows(dialect, rows, 0) == rows.size();
    }

    private static int insertRows(@NotNull Dialect dialect, @NotNull List<EventRow> rows, int from) {
        return statementRows(dialect, rows, from, ROWS_PER_STATEMENT, EventRow::data);
    }

    /** How many of the rows from one on a statement writes: up to a number, fewer when their payloads are large. */
    private static <R> int statementRows(@NotNull Dialect dialect, @NotNull List<R> rows, int from, int limit,
            @NotNull Function<R, byte[]> payload) {
        int mostBytes = dialect == Dialect.MYSQL ? MYSQL_STATEMENT_BYTES : STATEMENT_BYTES;
        int most = Math.min(rows.size() - from, limit);
        long bytes = 0;
        for (int i = 0; i < most; i++) {
            byte[] data = payload.apply(rows.get(from + i));
            bytes += data == null ? 0 : data.length;
            if (bytes > mostBytes && i > 0) {
                return i;
            }
        }
        return most;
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
     * A page of the kills of players and of all deaths, for pairing them ({@link EventSql#selectPlayerKills}). Which of
     * the kills already say who died, {@link #withoutPayload} tells.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param kill       the action code of a kill
     * @param victim     the type id of a player
     * @param death      the action code of a death
     * @param afterId    the exclusive lower id bound
     * @param limit      the most rows
     * @return the rows, oldest first, all without their payload
     * @throws SQLException when the query fails
     */
    public @NotNull List<EventRow> findPlayerKills(@NotNull Connection connection, @NotNull Sql sql, int kill,
            int victim, int death, long afterId, int limit) throws SQLException {
        BoundSql query = EventSql.selectPlayerKills(sql.tables(), kill, victim, death, afterId, limit);
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            query.bind(statement);
            try (ResultSet rows = statement.executeQuery()) {
                List<EventRow> out = new ArrayList<>();
                while (rows.next()) {
                    out.add(new EventRow(rows.getLong(1), rows.getInt(2), rows.getLong(3), rows.getInt(4),
                            rows.getInt(5), rows.getInt(6), rows.getInt(7), rows.getInt(8), rows.getInt(9), null));
                }
                return out;
            }
        }
    }

    /**
     * Which of some events are there and have no payload.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param ids        the event ids
     * @return the ids of those events; not that of an event that is gone, whose payload nobody knows
     * @throws SQLException when a query fails
     */
    public @NotNull Set<Long> withoutPayload(@NotNull Connection connection, @NotNull Sql sql,
            @NotNull List<Long> ids) throws SQLException {
        return idsOf(connection, ids, chunk -> EventSql.selectWithoutPayload(sql.tables(), chunk));
    }

    /**
     * Which of some events are there and rolled back. Nobody else changes that of those it finds before the transaction
     * ends.
     *
     * @param connection a connection inside a transaction
     * @param sql        the shard's SQL context
     * @param ids        the event ids
     * @return the ids of those events
     * @throws SQLException when a query fails
     */
    public @NotNull Set<Long> rolledBack(@NotNull Connection connection, @NotNull Sql sql,
            @NotNull Collection<Long> ids) throws SQLException {
        return idsOf(connection, List.copyOf(ids), chunk -> EventSql.selectRolledBack(sql, chunk));
    }

    /** The ids a query finds among some events, asked in pieces. */
    private static @NotNull Set<Long> idsOf(@NotNull Connection connection, @NotNull List<Long> ids,
            @NotNull Function<List<Long>, BoundSql> select) throws SQLException {
        Set<Long> found = new HashSet<>();
        for (int from = 0; from < ids.size(); from += IDS_PER_STATEMENT) {
            BoundSql query = select.apply(ids.subList(from, Math.min(ids.size(), from + IDS_PER_STATEMENT)));
            try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
                query.bind(statement);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        found.add(rows.getLong(1));
                    }
                }
            }
        }
        return found;
    }

    /**
     * Reads a page of events row by row, for a read that looks at many payloads and keeps few ({@link HotPage}).
     *
     * @param connection  the connection
     * @param sql         the shard's SQL context
     * @param columns     what to read of each event
     * @param filter      the filter
     * @param cursor      the exclusive keyset bound, 0 for the first page
     * @param limit       the most rows
     * @param newestFirst the order
     * @param sink        receives each row in that order; {@code false} ends the page
     * @return the page
     * @throws SQLException when a query fails
     */
    public @NotNull HotPage scan(@NotNull Connection connection, @NotNull Sql sql, @NotNull HotPage.Columns columns,
            @NotNull EventFilter filter, long cursor, int limit, boolean newestFirst, @NotNull Predicate<EventRow> sink)
            throws SQLException {
        return HotPage.read(connection, sql, columns,
                EventSql.selectPage(sql.tables(), columns, filter, cursor, limit, newestFirst), limit, sink);
    }

    /**
     * Reads every event of a filter's area, in no useful order, in pages along the index on the position. Paging
     * {@link #scan} through a large area reads and sorts all of it for every page; this reads it once.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param columns    what to read of each event
     * @param filter     a filter with an area
     * @param beforeId   the exclusive upper id bound, which also keeps events stored meanwhile out
     * @param pageSize   the most rows held at once
     * @param sink       receives each row; {@code false} ends the read, and no statement follows
     * @throws SQLException when a query fails
     */
    public void scanArea(@NotNull Connection connection, @NotNull Sql sql, @NotNull HotPage.Columns columns,
            @NotNull EventFilter filter, long beforeId, int pageSize, @NotNull Predicate<EventRow> sink)
            throws SQLException {
        long minId = filter.minId();
        long maxId = Math.min(filter.maxId(), beforeId - 1);
        if (minId > maxId) {
            return;
        }
        for (EventFilter.WorldRange range : filter.positions()) {
            long from = range.from();
            while (true) {
                HotPage page = scan(connection, sql, columns, filter.within(range.between(from, range.to()), minId,
                        maxId), pageSize, sink);
                if (page.ended()) {
                    return;
                }
                if (page.rows() < pageSize) {
                    break;
                }
                // The page can end within a position, which may hold more events than a page of its own.
                long position = page.position();
                while (page.goesOn(pageSize) && page.id() < maxId) {
                    page = scan(connection, sql, columns,
                            filter.within(range.between(position, position), page.id() + 1, maxId), pageSize, sink);
                }
                if (page.ended()) {
                    return;
                }
                // The last block of a world is Long.MAX_VALUE: there is no position after it.
                if (position == range.to()) {
                    break;
                }
                from = position + 1;
            }
        }
    }

    private static @NotNull HotPage scan(@NotNull Connection connection, @NotNull Sql sql,
            @NotNull HotPage.Columns columns, @NotNull EventFilter filter, int limit, @NotNull Predicate<EventRow> sink)
            throws SQLException {
        return HotPage.read(connection, sql, columns, EventSql.selectByPosition(sql.tables(), columns, filter, limit),
                limit, sink);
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
            if (!filter.seeksOneIndex()) {
                sql.planForValues(statement);
            }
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
     * Replaces the payload of events (a data migration filling in what older builds did not keep), many per
     * statement: MySQL and MariaDB answer each statement of a batch by itself. The ids go in ascending order, the
     * order in which {@link #lockUnchanged} locks the rows.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param data       event id to its new encoded payload
     * @return the number of rows updated (an event packed into the archive meanwhile is not)
     * @throws SQLException when a statement fails
     */
    public int setData(@NotNull Connection connection, @NotNull Sql sql, @NotNull Map<Long, byte[]> data)
            throws SQLException {
        List<Long> ids = data.keySet().stream().sorted().toList();
        List<byte[]> payloads = ids.stream().map(data::get).toList();
        int updated = 0;
        int from = 0;
        while (from < ids.size()) {
            int size = statementRows(sql.dialect(), payloads, from, PAYLOADS_PER_STATEMENT, Function.identity());
            try (PreparedStatement statement = connection.prepareStatement("UPDATE " + sql.tables().event()
                    + " SET data = CASE id" + " WHEN ? THEN ?".repeat(size) + " END WHERE id IN ("
                    + Dialect.placeholders(size) + ")")) {
                for (int i = 0; i < size; i++) {
                    statement.setLong(2 * i + 1, ids.get(from + i));
                    statement.setBytes(2 * i + 2, payloads.get(from + i));
                    statement.setLong(2 * size + i + 1, ids.get(from + i));
                }
                updated += statement.executeUpdate();
            }
            from += size;
        }
        return updated;
    }

    /**
     * Deletes up to {@code limit} of the oldest events between two ids.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param fromId     the inclusive lower id bound, 0 for none
     * @param belowId    the exclusive upper id bound
     * @param worlds     world ids to purge, or empty for every world
     * @param limit      the most rows
     * @return the number of rows deleted
     * @throws SQLException when the statement fails
     */
    public int deleteBatch(@NotNull Connection connection, @NotNull Sql sql, long fromId, long belowId,
            @NotNull Collection<Integer> worlds, int limit) throws SQLException {
        BoundSql delete = EventSql.deleteBatch(sql.dialect(), sql.tables(), fromId, belowId, worlds, limit);
        try (PreparedStatement statement = connection.prepareStatement(delete.sql())) {
            delete.bind(statement);
            return statement.executeUpdate();
        }
    }

    /**
     * The last of the next {@code limit} events that a purge of some worlds deletes.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param fromId     the inclusive lower id bound
     * @param belowId    the exclusive upper id bound
     * @param worlds     world ids to purge, at least one
     * @param limit      the most rows
     * @return its id, or empty when fewer than {@code limit} are left
     * @throws SQLException when the query fails
     */
    public @NotNull OptionalLong lastOfBatch(@NotNull Connection connection, @NotNull Sql sql, long fromId,
            long belowId, @NotNull Collection<Integer> worlds, int limit) throws SQLException {
        BoundSql query = EventSql.lastOfBatch(sql.tables(), fromId, belowId, worlds, limit);
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            query.bind(statement);
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? OptionalLong.of(row.getLong(1)) : OptionalLong.empty();
            }
        }
    }

    /**
     * The next events that a purge of some worlds deletes from a SQLite file. The first batch of a walk asks the index
     * by world, where a world with few events or none is found at once. After that the table is read by id, as long as
     * {@link #PURGE_WINDOW} times the limit is enough to find a full batch.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param fromId     the inclusive lower id bound, 0 at the start of a walk
     * @param belowId    the exclusive upper id bound
     * @param worlds     world ids to purge, at least one
     * @param limit      the most ids
     * @return their ids, the oldest first; fewer than {@code limit} only when no more are left
     * @throws SQLException when a query fails
     */
    public @NotNull List<Long> oldestOfWorlds(@NotNull Connection connection, @NotNull Sql sql, long fromId,
            long belowId, @NotNull Collection<Integer> worlds, int limit) throws SQLException {
        if (fromId > 0) {
            List<Long> near = ids(connection, EventSql.oldestOfWorlds(sql.tables(), fromId, belowId, worlds,
                    (long) PURGE_WINDOW * limit, limit));
            if (near.size() == limit) {
                return near;
            }
        }
        return ids(connection, EventSql.oldestOfWorlds(sql.tables(), fromId, belowId, worlds, 0, limit));
    }

    private static @NotNull List<Long> ids(@NotNull Connection connection, @NotNull BoundSql query)
            throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            query.bind(statement);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    ids.add(rows.getLong(1));
                }
            }
        }
        return ids;
    }

    /**
     * The oldest events below an id, read without a lock: an archiving pass reads them in auto-commit
     * mode, encodes them, and checks them with {@link #lockUnchanged} inside the transaction that stores
     * the segment and deletes them.
     *
     * <p>SQLite reads row by row, so the read ends where the budget does. The drivers of the server engines receive
     * the whole result of a statement before they return its first row, so there the rows are read in pages that cannot
     * exceed the budget: the server leaves out every payload above its share of what is left ({@link #archivePage}),
     * and those the budget has room for are then read by id ({@link #addWithheld}). A row written into a page that was
     * read already is not returned and waits for the next pass. When rows go away between the two statements time after
     * time, the read ends with what it has, and {@link ArchiveRows#capped()} is {@code false}.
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
        long left = maxDataBytes;
        long at = afterId;
        int size = FIRST_ARCHIVE_PAGE;
        int misses = 0;
        while (out.size() < limit) {
            int wanted = Math.min(size, limit - out.size());
            ArchivePage page = archivePage(connection, sql, at, belowId, wanted, left / wanted);
            int read = page.rows().size();
            int fitting = page.keepFitting(left, out.isEmpty());
            int complete = addWithheld(connection, sql, page);
            List<EventRow> rows = page.rows().subList(0, complete);
            out.addAll(rows);
            long bytes = dataBytes(rows);
            left -= bytes;
            at = rows.isEmpty() ? at : rows.getLast().id();
            if (complete < fitting) {
                // A purge took a row between the two statements: whatever is there now is read from that place on.
                misses = complete > 0 ? 0 : misses + 1;
                if (misses == ARCHIVE_MISSES || Thread.currentThread().isInterrupted()) {
                    return new ArchiveRows(out, false);
                }
                continue;
            }
            if (fitting < read) {
                return new ArchiveRows(out, true);
            }
            if (read < wanted) {
                break;
            }
            // Payloads of the usual size stay below their share, so that few rows are asked for twice.
            long most = left / Math.max(1, bytes / read * 4);
            size = (int) Math.max(FIRST_ARCHIVE_PAGE, Math.min(Math.min(size * 4L, MAX_ARCHIVE_PAGE), most));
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
     * The {@code limit} oldest rows between two ids. A payload larger than {@code share} does not come along: the
     * server decides in the statement that reads it, so the page cannot exceed {@code limit} shares, whatever commits
     * meanwhile.
     */
    private static @NotNull ArchivePage archivePage(@NotNull Connection connection, @NotNull Sql sql, long afterId,
            long belowId, int limit, long share) throws SQLException {
        String columns = String.join(", ", EventSql.COLUMNS.subList(0, EventSql.COLUMNS.size() - 1));
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + columns
                + ", CASE WHEN LENGTH(data) <= ? THEN data END, LENGTH(data) FROM " + sql.tables().event()
                + " WHERE id > ? AND id < ? ORDER BY id LIMIT ?")) {
            statement.setLong(1, share);
            statement.setLong(2, afterId);
            statement.setLong(3, belowId);
            statement.setInt(4, limit);
            try (ResultSet rows = statement.executeQuery()) {
                ArchivePage page = new ArchivePage(new ArrayList<>(limit), new TreeMap<>());
                while (rows.next()) {
                    int length = rows.getInt(LENGTH_COLUMN);
                    if (length > share) {
                        page.withheld().put(page.rows().size(), length);
                    }
                    page.rows().add(read(rows));
                }
                return page;
            }
        }
    }

    /**
     * Reads the rows of a page again whose payloads were withheld. An id is never given to another event, so no more
     * comes than was measured, but for the few bytes a data migration may add to a payload ({@link #setData}).
     *
     * @return how many rows of the page are complete: all, or those before the first that is not there any more
     */
    private static int addWithheld(@NotNull Connection connection, @NotNull Sql sql, @NotNull ArchivePage page)
            throws SQLException {
        List<Integer> indexes = List.copyOf(page.withheld().keySet());
        for (int from = 0; from < indexes.size(); from += IDS_PER_STATEMENT) {
            List<Integer> chunk = indexes.subList(from, Math.min(indexes.size(), from + IDS_PER_STATEMENT));
            BoundSql query = EventSql.selectIds(sql.tables(),
                    chunk.stream().map(index -> page.rows().get(index).id()).toList());
            try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
                query.bind(statement);
                try (ResultSet rows = statement.executeQuery()) {
                    for (int index : chunk) {
                        EventRow row = rows.next() ? read(rows) : null;
                        if (row == null || row.id() != page.rows().get(index).id()) {
                            return index;
                        }
                        page.rows().set(index, row);
                    }
                }
            }
        }
        return page.rows().size();
    }

    /**
     * A page of an archiving pass.
     *
     * @param rows     the rows, oldest first
     * @param withheld the lengths of the payloads the server left out, by the index of their row
     */
    private record ArchivePage(@NotNull List<EventRow> rows, @NotNull NavigableMap<Integer, Integer> withheld) {

        /**
         * Drops the rows from the first on whose payload, sent or withheld, would go past a number of bytes.
         *
         * @param first whether the first row stays all the same: one above the budget is a pass of its own
         * @return how many are left
         */
        private int keepFitting(long maxDataBytes, boolean first) {
            long sum = 0;
            int keep = 0;
            for (EventRow row : rows) {
                sum += row.data() == null ? withheld.getOrDefault(keep, 0) : row.data().length;
                if (sum > maxDataBytes && !(first && keep == 0)) {
                    break;
                }
                keep++;
            }
            rows.subList(keep, rows.size()).clear();
            withheld.tailMap(keep, true).clear();
            return keep;
        }
    }

    /**
     * Locks the hot rows in the id range of rows read earlier and tells whether every one of those rows is
     * still there with the same flags ({@link #setRolledBack}) and did not get a payload it had not
     * ({@link #setData}): no statement updates anything else. Rows in the range that were not read (written later)
     * are ignored. MySQL and PostgreSQL lock with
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
        try (PreparedStatement statement = connection.prepareStatement("SELECT id, flags, "
                + "CASE WHEN data IS NULL THEN 1 ELSE 0 END FROM " + sql.tables().event()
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
                    if (stored.getInt(2) != expected.flags()
                            || expected.data() == null && stored.getInt(3) == 0) {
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

    static @NotNull EventRow read(@NotNull ResultSet rows) throws SQLException {
        return new EventRow(rows.getLong(1), rows.getInt(2), rows.getLong(3), rows.getInt(4), rows.getInt(5),
                rows.getInt(6), rows.getInt(7), rows.getInt(8), rows.getInt(9), rows.getBytes(10));
    }
}
