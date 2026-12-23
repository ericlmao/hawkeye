package gg.moonrise.hawkeye.core.repository.coreprotect.reader;

import gg.moonrise.hawkeye.core.repository.coreprotect.schema.SourceSchema;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/** Reads rows of a small CoreProtect table that a page of event rows refers to by rowid, with few queries. */
final class RowLookup {

    private static final int PER_STATEMENT = 500;

    private final @NotNull Connection connection;
    private final @NotNull SourceSchema schema;

    /**
     * A lookup.
     *
     * @param connection the source connection
     * @param schema     its schema
     */
    RowLookup(@NotNull Connection connection, @NotNull SourceSchema schema) {
        this.connection = connection;
        this.schema = schema;
    }

    /**
     * Reads rows by rowid.
     *
     * @param table   the table without prefix; it must exist
     * @param columns the columns to read; one the table lacks reads as NULL
     * @param ids     the rowids
     * @param reader  makes a value of a row whose columns start at 2, or nothing
     * @param <T>     the value
     * @return the values by rowid; a rowid without a row or a value is missing
     * @throws SQLException when reading fails
     */
    <T> @NotNull Map<Long, T> read(@NotNull String table, @NotNull List<String> columns,
            @NotNull Collection<Long> ids, @NotNull Reader<T> reader) throws SQLException {
        StringBuilder projection = new StringBuilder("rowid");
        for (String column : columns) {
            projection.append(", ").append(schema.column(table, column));
        }
        List<Long> wanted = ids.stream().distinct().toList();
        Map<Long, T> values = new HashMap<>();
        for (int from = 0; from < wanted.size(); from += PER_STATEMENT) {
            List<Long> chunk = wanted.subList(from, Math.min(wanted.size(), from + PER_STATEMENT));
            String sql = "SELECT " + projection + " FROM " + schema.table(table) + " WHERE rowid IN ("
                    + String.join(", ", Collections.nCopies(chunk.size(), "?")) + ")";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < chunk.size(); i++) {
                    statement.setLong(i + 1, chunk.get(i));
                }
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        long id = rows.getLong(1);
                        reader.read(rows).ifPresent(value -> values.put(id, value));
                    }
                }
            }
        }
        return values;
    }

    /**
     * Makes a value of a row.
     *
     * @param <T> the value
     */
    @FunctionalInterface
    interface Reader<T> {

        /**
         * Reads the row the result set is on.
         *
         * @param rows the result set; the asked columns start at 2
         * @return the value, or empty when the row holds none
         * @throws SQLException when a column cannot be read
         */
        @NotNull Optional<T> read(@NotNull ResultSet rows) throws SQLException;
    }
}
