package gg.moonrise.hawkeye.core.repository.settings;

import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import org.jetbrains.annotations.NotNull;

/**
 * The {@code setting} table: the global settings, one row per shared configuration key with its value as one line
 * of YAML ({@code config.provider.GlobalSettingsCodec}), when it was last written and by whom.
 */
@SpringComponent
public final class SettingRepository {

    /** The longest key the table holds. */
    public static final int MAX_NAME_LENGTH = 191;

    /** The longest {@code updated_by} the table holds; longer names are cut. */
    public static final int MAX_EDITOR_LENGTH = 64;

    private static final List<String> COLUMNS = List.of("name", "value", "updated", "updated_by");

    /**
     * Every row.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @return key to value, by key
     * @throws SQLException when the query fails
     */
    public @NotNull SequencedMap<String, String> all(@NotNull Connection connection, @NotNull Sql sql)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT name, value FROM " + sql.tables().setting() + " ORDER BY name");
             ResultSet rows = statement.executeQuery()) {
            SequencedMap<String, String> values = new LinkedHashMap<>();
            while (rows.next()) {
                values.put(rows.getString(1), rows.getString(2));
            }
            return values;
        }
    }

    /**
     * Adds the keys the table does not hold yet; a key it holds keeps its value, so servers that start at once
     * never overwrite each other.
     *
     * @param connection a connection in auto-commit mode
     * @param sql        the shard's SQL context
     * @param values     key to value
     * @param now        the current time, Unix milliseconds
     * @param editor     who adds them (a server name)
     * @throws SQLException when a statement fails
     */
    public void addMissing(@NotNull Connection connection, @NotNull Sql sql, @NotNull Map<String, String> values,
            long now, @NotNull String editor) throws SQLException {
        write(connection, sql.dialect().insertIgnoringDuplicates(sql.tables().setting(), COLUMNS, 1), values, now,
                editor);
    }

    /**
     * Writes values, replacing those the table holds.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param values     key to value
     * @param now        the current time, Unix milliseconds
     * @param editor     who wrote them (a player or server name)
     * @throws SQLException when a statement fails
     */
    public void save(@NotNull Connection connection, @NotNull Sql sql, @NotNull Map<String, String> values, long now,
            @NotNull String editor) throws SQLException {
        write(connection, sql.dialect().upsert(sql.tables().setting(), COLUMNS, "name",
                List.of("value", "updated", "updated_by"), 1), values, now, editor);
    }

    private static void write(@NotNull Connection connection, @NotNull String statementSql,
            @NotNull Map<String, String> values, long now, @NotNull String editor) throws SQLException {
        if (values.isEmpty()) {
            return;
        }
        String by = editor.length() > MAX_EDITOR_LENGTH ? editor.substring(0, MAX_EDITOR_LENGTH) : editor;
        try (PreparedStatement statement = connection.prepareStatement(statementSql)) {
            for (Map.Entry<String, String> entry : values.entrySet()) {
                if (entry.getKey().length() > MAX_NAME_LENGTH) {
                    throw new SQLException("setting name longer than " + MAX_NAME_LENGTH + " characters");
                }
                statement.setString(1, entry.getKey());
                statement.setString(2, entry.getValue());
                statement.setLong(3, now);
                statement.setString(4, by);
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }
}
