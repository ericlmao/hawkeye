package gg.moonrise.hawkeye.core.repository.event;

import gg.moonrise.hawkeye.core.sql.Interruption;
import gg.moonrise.hawkeye.core.sql.Sql;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.function.Predicate;
import org.jetbrains.annotations.NotNull;

/**
 * A page of hot events that was handed on row by row, for a read that looks at many payloads and keeps few. A payload
 * can be a whole inventory, the drivers of the server engines receive a whole result before they return its first row,
 * and an engine that sorts a page sorts the payloads with it. So the statement leaves out every payload above its share
 * of {@link #BYTES}, and those are read by id afterwards, a few megabytes at a time.
 *
 * @param rows     how many rows the statement returned; fewer than asked for mean that nothing is left
 * @param position the position of the last one
 * @param id       the id of the last one
 * @param ended    whether the reader has enough: rows can be left, but it wants no other page
 */
public record HotPage(int rows, long position, long id, boolean ended) {

    /** The most payload bytes the statement of a page returns. */
    public static final int BYTES = 16 * 1024 * 1024;

    /** The most payload bytes read by id at once, unless one payload alone is larger. */
    private static final int WITHHELD_BYTES = 4 * 1024 * 1024;

    /** What a page returns of each event. */
    public enum Columns {

        /** All of it. */
        ALL(EventSql.COLUMNS.subList(0, EventSql.COLUMNS.size() - 1)) {
            @Override
            @NotNull EventRow read(@NotNull ResultSet rows) throws SQLException {
                return EventRepository.read(rows);
            }
        },

        /** The id, the position and the payload, the rest zero: a count needs no more, and it takes half the time. */
        PAYLOAD(List.of("id", "pos")) {
            @Override
            @NotNull EventRow read(@NotNull ResultSet rows) throws SQLException {
                return new EventRow(rows.getLong(1), 0, rows.getLong(2), 0, 0, 0, 0, 0, 0, rows.getBytes(3));
            }
        },

        /** The id and the payload, the rest zero: for a count that is not paged by position. */
        UNPLACED_PAYLOAD(List.of("id")) {
            @Override
            @NotNull EventRow read(@NotNull ResultSet rows) throws SQLException {
                return new EventRow(rows.getLong(1), 0, 0, 0, 0, 0, 0, 0, 0, rows.getBytes(2));
            }
        };

        private final String select;
        private final int length;

        Columns(@NotNull List<String> columns) {
            select = String.join(", ", columns) + ", CASE WHEN LENGTH(data) <= ? THEN data END, LENGTH(data)";
            length = columns.size() + 2;
        }

        /** The select list, with the largest payload that comes along ({@link #share}) as its parameter. */
        @NotNull String select() {
            return select;
        }

        abstract @NotNull EventRow read(@NotNull ResultSet rows) throws SQLException;
    }

    /**
     * Whether to read on after this page.
     *
     * @param limit the most rows it could have
     * @return {@code true} when more rows may be left and the reader wants them
     */
    public boolean goesOn(int limit) {
        return !ended && rows == limit;
    }

    /**
     * The largest payload that comes with its row.
     *
     * @param limit the most rows of the page
     * @return its length in bytes
     */
    static long share(int limit) {
        return BYTES / limit;
    }

    /**
     * Reads a page. A row that goes away before its payload is read is left out: it was purged, or it is in the archive
     * now, which every read goes through after the hot table.
     *
     * @param connection the connection
     * @param sql        the shard's SQL context
     * @param columns    the columns of the statement
     * @param query      a statement of {@link EventSql#selectPage} or {@link EventSql#selectByPosition}
     * @param limit      its most rows
     * @param sink       receives each row in the order of the statement; {@code false} ends the page
     * @return the page
     * @throws SQLException when a query fails or the thread is interrupted
     */
    static @NotNull HotPage read(@NotNull Connection connection, @NotNull Sql sql, @NotNull Columns columns,
            @NotNull BoundSql query, int limit, @NotNull Predicate<EventRow> sink) throws SQLException {
        Interruption.check();
        List<EventRow> rows = new ArrayList<>(Math.min(limit, 1024));
        NavigableMap<Integer, Integer> withheld = new TreeMap<>();
        long share = share(limit);
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            query.bind(statement);
            try (ResultSet found = statement.executeQuery()) {
                while (found.next()) {
                    EventRow row = columns.read(found);
                    if (row.data() == null) {
                        // Without one, or withheld: only its length tells.
                        int length = found.getInt(columns.length);
                        if (length > share) {
                            withheld.put(rows.size(), length);
                        }
                    }
                    rows.add(row);
                }
            }
        }
        if (rows.isEmpty()) {
            return new HotPage(0, 0, 0, false);
        }
        EventRow last = rows.getLast();
        Map<Long, byte[]> payloads = Map.of();
        for (int i = 0; i < rows.size(); i++) {
            EventRow row = rows.get(i);
            if (row.data() == null && withheld.containsKey(i)) {
                if (!payloads.containsKey(row.id())) {
                    payloads = payloads(connection, sql, rows, withheld.tailMap(i, true));
                }
                byte[] data = payloads.get(row.id());
                if (data == null) {
                    continue;
                }
                row = row.withData(data);
            }
            if (!sink.test(row)) {
                return new HotPage(rows.size(), last.position(), last.id(), true);
            }
        }
        return new HotPage(rows.size(), last.position(), last.id(), false);
    }

    /**
     * The payloads of the first of some rows, by id: as many as {@link #WITHHELD_BYTES} has room for. Nothing else is
     * read again: the filter chose the rows as they were, and a rollback may have flagged them since.
     */
    private static @NotNull Map<Long, byte[]> payloads(@NotNull Connection connection, @NotNull Sql sql,
            @NotNull List<EventRow> rows, @NotNull NavigableMap<Integer, Integer> withheld) throws SQLException {
        Interruption.check();
        List<Long> ids = new ArrayList<>();
        long bytes = 0;
        for (Map.Entry<Integer, Integer> row : withheld.entrySet()) {
            bytes += row.getValue();
            if (!ids.isEmpty() && (bytes > WITHHELD_BYTES || ids.size() == EventRepository.IDS_PER_STATEMENT)) {
                break;
            }
            ids.add(rows.get(row.getKey()).id());
        }
        // That of a row that is gone stays null, so that it is not asked for again.
        Map<Long, byte[]> payloads = new HashMap<>();
        ids.forEach(id -> payloads.put(id, null));
        BoundSql query = EventSql.selectPayloads(sql.tables(), ids);
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            query.bind(statement);
            try (ResultSet found = statement.executeQuery()) {
                while (found.next()) {
                    payloads.put(found.getLong(1), found.getBytes(2));
                }
            }
        }
        return payloads;
    }
}
