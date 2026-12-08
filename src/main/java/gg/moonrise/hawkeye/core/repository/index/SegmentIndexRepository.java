package gg.moonrise.hawkeye.core.repository.index;

import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * The segment index's state: {@code segment_index}. Row 1's {@code indexed_from} says from which segment id
 * on every segment is in the place and actor index, row 2's the same for the item text index (schema
 * version 8; a missing row 2 reads as "nothing indexed"). Every change to an index table locks row 1 first,
 * so two writers never rewrite the same index row from the same old version.
 */
@SpringComponent
public final class SegmentIndexRepository {

    /** The state row of the place and actor index. */
    private static final int PLACES = 1;

    /** The state row of the item text index. */
    private static final int TEXTS = 2;

    /**
     * The segment id from which on every segment is indexed, without locking.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @return the value; empty when the state row is missing
     * @throws SQLException when the query fails
     */
    public @NotNull Optional<Long> indexedFrom(@NotNull Connection connection, @NotNull Sql sql) throws SQLException {
        return readState(connection, sql, PLACES, "");
    }

    /**
     * The segment id from which on every segment is in the item text index, without locking. Writers hold
     * row 1's lock ({@link #lockIndexedFrom}) when they read it to change it.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @return the value; empty when the state row is missing
     * @throws SQLException when the query fails
     */
    public @NotNull Optional<Long> textIndexedFrom(@NotNull Connection connection, @NotNull Sql sql)
            throws SQLException {
        return readState(connection, sql, TEXTS, "");
    }

    /**
     * Sets the item text index's {@code indexed_from}.
     *
     * @param connection a connection inside the transaction that holds the state lock
     * @param sql        the shard's SQL context
     * @param value      the new value
     * @throws SQLException when the statement fails
     */
    public void setTextIndexedFrom(@NotNull Connection connection, @NotNull Sql sql, long value) throws SQLException {
        write(connection, sql, TEXTS, value);
    }

    /**
     * The segment id from which on every segment is indexed, locking the state row until the transaction
     * ends (MySQL and PostgreSQL; on SQLite a plain read, since the transaction already holds the database's
     * write lock from its {@code BEGIN IMMEDIATE}, see {@code Database#transaction}).
     *
     * @param connection a connection inside a transaction
     * @param sql        the shard's SQL context
     * @return the value
     * @throws SQLException when the query fails or the state row is missing
     */
    public long lockIndexedFrom(@NotNull Connection connection, @NotNull Sql sql) throws SQLException {
        String lock = sql.dialect() == Dialect.SQLITE ? "" : " FOR UPDATE";
        return readState(connection, sql, PLACES, lock)
                .orElseThrow(() -> new SQLException("the segment index has no state row"));
    }

    /**
     * Sets {@code indexed_from}.
     *
     * @param connection a connection inside the transaction that holds the state lock
     * @param sql        the shard's SQL context
     * @param value      the new value
     * @throws SQLException when the statement fails
     */
    public void setIndexedFrom(@NotNull Connection connection, @NotNull Sql sql, long value) throws SQLException {
        write(connection, sql, PLACES, value);
    }

    private static void write(@NotNull Connection connection, @NotNull Sql sql, int row, long value)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("UPDATE " + sql.tables().segmentIndex()
                + " SET indexed_from = ? WHERE id = ?")) {
            statement.setLong(1, value);
            statement.setInt(2, row);
            statement.executeUpdate();
        }
    }

    /**
     * Empties every index table and marks every stored segment as not indexed, so catching up rebuilds
     * the index.
     *
     * @param connection a connection inside a transaction
     * @param sql        the shard's SQL context
     * @throws SQLException when a statement fails
     */
    public void reset(@NotNull Connection connection, @NotNull Sql sql) throws SQLException {
        lockIndexedFrom(connection, sql);
        for (String table : List.of(sql.tables().regionSegment(), sql.tables().blockSegment(),
                sql.tables().actorSegment(), sql.tables().textSegment())) {
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM " + table)) {
                statement.executeUpdate();
            }
        }
        try (PreparedStatement statement = connection.prepareStatement("UPDATE " + sql.tables().segmentIndex()
                + " SET indexed_from = (SELECT COALESCE(MAX(id), 0) + 1 FROM " + sql.tables().segment()
                + ") WHERE id IN (1, 2)")) {
            statement.executeUpdate();
        }
    }

    private static @NotNull Optional<Long> readState(@NotNull Connection connection, @NotNull Sql sql, int row,
            @NotNull String lock) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT indexed_from FROM "
                + sql.tables().segmentIndex() + " WHERE id = " + row + lock);
                ResultSet rows = statement.executeQuery()) {
            return rows.next() ? Optional.of(rows.getLong(1)) : Optional.empty();
        }
    }
}
