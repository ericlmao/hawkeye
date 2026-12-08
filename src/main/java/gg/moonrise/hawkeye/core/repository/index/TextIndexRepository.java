package gg.moonrise.hawkeye.core.repository.index;

import gg.moonrise.hawkeye.core.repository.event.BoundSql;
import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.NotNull;

/**
 * The item text table of the segment index: {@code text_segment}, keyed by a trigram of item names or
 * lore ({@code util.text.SearchText#gram}), with the largest segment id the row mentions ({@code newest},
 * indexed for trimming) and the ids of the segments whose items hold the trigram as raw {@code IdRuns}
 * bytes (a trigram in every segment is one run, so rows stay a few bytes to a few hundred). Rows are read
 * and written in batches: one statement for many keys.
 */
@SpringComponent
public final class TextIndexRepository {

    /** Keys per {@code IN} list. */
    public static final int READ_BATCH = 500;

    /** Rows per multi-row upsert. */
    public static final int WRITE_BATCH = 200;

    /**
     * One row to write.
     *
     * @param gram   the trigram
     * @param newest the largest segment id the row mentions
     * @param body   the encoded ids
     */
    public record Row(long gram, long newest, byte @NotNull [] body) {
    }

    /**
     * The bodies of some trigrams' rows.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param grams      the trigrams
     * @return the bodies of the rows that exist, by trigram
     * @throws SQLException when a query fails
     */
    public @NotNull Map<Long, byte[]> read(@NotNull Connection connection, @NotNull Sql sql,
            @NotNull Collection<Long> grams) throws SQLException {
        Map<Long, byte[]> out = new HashMap<>();
        List<Long> all = List.copyOf(grams);
        for (int from = 0; from < all.size(); from += READ_BATCH) {
            BoundSql query = readQuery(sql, all.subList(from, Math.min(all.size(), from + READ_BATCH)));
            try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
                query.bind(statement);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        out.put(rows.getLong(1), rows.getBytes(2));
                    }
                }
            }
        }
        return out;
    }

    /**
     * The statement of one batch of {@link #read} (also read by the query-plan tests).
     *
     * @param sql   the shard's SQL context
     * @param grams the trigrams, at least one
     * @return the statement
     */
    public static @NotNull BoundSql readQuery(@NotNull Sql sql, @NotNull List<Long> grams) {
        return new BoundSql("SELECT gram, body FROM " + sql.tables().textSegment() + " WHERE gram IN ("
                + Dialect.placeholders(grams.size()) + ")", new ArrayList<>(grams));
    }

    /**
     * Inserts or replaces rows.
     *
     * @param connection a connection inside the transaction that holds the index lock
     * @param sql        the shard's SQL context
     * @param rows       the rows
     * @throws SQLException when a statement fails
     */
    public void write(@NotNull Connection connection, @NotNull Sql sql, @NotNull List<Row> rows) throws SQLException {
        for (int from = 0; from < rows.size(); from += WRITE_BATCH) {
            List<Row> batch = rows.subList(from, Math.min(rows.size(), from + WRITE_BATCH));
            String upsert = sql.dialect().upsert(sql.tables().textSegment(), List.of("gram", "newest", "body"),
                    "gram", List.of("newest", "body"), batch.size());
            try (PreparedStatement statement = connection.prepareStatement(upsert)) {
                int parameter = 1;
                for (Row row : batch) {
                    statement.setLong(parameter++, row.gram());
                    statement.setLong(parameter++, row.newest());
                    statement.setBytes(parameter++, row.body());
                }
                statement.executeUpdate();
            }
        }
    }

    /**
     * Deletes some trigrams' rows.
     *
     * @param connection a connection inside the transaction that holds the index lock
     * @param sql        the shard's SQL context
     * @param grams      the trigrams
     * @throws SQLException when a statement fails
     */
    public void delete(@NotNull Connection connection, @NotNull Sql sql, @NotNull Collection<Long> grams)
            throws SQLException {
        List<Long> all = List.copyOf(grams);
        for (int from = 0; from < all.size(); from += READ_BATCH) {
            List<Long> batch = all.subList(from, Math.min(all.size(), from + READ_BATCH));
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM "
                    + sql.tables().textSegment() + " WHERE gram IN (" + Dialect.placeholders(batch.size()) + ")")) {
                for (int i = 0; i < batch.size(); i++) {
                    statement.setLong(i + 1, batch.get(i));
                }
                statement.executeUpdate();
            }
        }
    }

    /**
     * Deletes the rows that mention no segment at or above a bound (an index range on {@code newest}).
     *
     * @param connection a connection inside the transaction that holds the index lock
     * @param sql        the shard's SQL context
     * @param oldest     the oldest stored segment id
     * @return the number of rows deleted
     * @throws SQLException when the statement fails
     */
    public int deleteOlderThan(@NotNull Connection connection, @NotNull Sql sql, long oldest) throws SQLException {
        BoundSql query = deleteOlderQuery(sql, oldest);
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            query.bind(statement);
            return statement.executeUpdate();
        }
    }

    /**
     * The statement of {@link #deleteOlderThan} (also read by the query-plan tests).
     *
     * @param sql    the shard's SQL context
     * @param oldest the oldest stored segment id
     * @return the statement
     */
    public static @NotNull BoundSql deleteOlderQuery(@NotNull Sql sql, long oldest) {
        return new BoundSql("DELETE FROM " + sql.tables().textSegment() + " WHERE newest < ?", List.of(oldest));
    }
}
