package gg.moonrise.hawkeye.core.repository.coreprotect.packed;

import gg.moonrise.hawkeye.core.repository.coreprotect.codec.ColdSegmentCodec;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The columns one event table of a packed database has now, in table order: what every row is read as,
 * whether it waits in the table or lies in a segment. A segment packed before a column was added shows
 * the column's default ({@link ColdSegmentCodec.Columns}), as the fork itself reads it.
 */
public final class PackedLayout {

    private final @NotNull List<String> names;
    private final @NotNull ColdSegmentCodec.Columns columns;

    private PackedLayout(@NotNull List<String> names, @NotNull ColdSegmentCodec.Columns columns) {
        this.names = names;
        this.columns = columns;
    }

    /**
     * Reads a table's columns from {@code PRAGMA table_info}.
     *
     * @param connection the source connection
     * @param table      the quoted, prefixed table name
     * @return the layout, or empty when the table has no columns (it does not exist)
     * @throws SQLException when reading fails
     */
    public static @NotNull Optional<PackedLayout> read(@NotNull Connection connection, @NotNull String table)
            throws SQLException {
        List<String> names = new ArrayList<>();
        List<Integer> types = new ArrayList<>();
        List<Object> defaults = new ArrayList<>();
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rows.next()) {
                int type = type(rows.getString("type"));
                names.add(rows.getString("name").toLowerCase(Locale.ROOT));
                types.add(type);
                defaults.add(defaultValue(rows.getString("dflt_value"), type));
            }
        }
        if (names.isEmpty()) {
            return Optional.empty();
        }
        int[] kinds = types.stream().mapToInt(Integer::intValue).toArray();
        return Optional.of(new PackedLayout(List.copyOf(names), new ColdSegmentCodec.Columns(kinds,
                defaults.toArray())));
    }

    /**
     * Where a column stands in a row.
     *
     * @param column the column name, lower case
     * @return its index, or -1 when the table lacks it
     */
    public int index(@NotNull String column) {
        return names.indexOf(column);
    }

    /**
     * How many columns a row has.
     *
     * @return the count
     */
    public int size() {
        return names.size();
    }

    /**
     * The columns as the segment codec takes them.
     *
     * @return the kinds and defaults
     */
    public @NotNull ColdSegmentCodec.Columns columns() {
        return columns;
    }

    /** The column kind of a declared type, by SQLite's affinity rules as the fork applies them. */
    private static int type(@Nullable String declared) {
        String type = declared == null ? "" : declared.toUpperCase(Locale.ROOT);
        if (type.contains("BLOB")) {
            return ColdSegmentCodec.TYPE_BLOB;
        }
        if (type.contains("CHAR") || type.contains("TEXT") || type.contains("CLOB")) {
            return ColdSegmentCodec.TYPE_TEXT;
        }
        if (type.contains("REAL") || type.contains("FLOA") || type.contains("DOUB")) {
            return ColdSegmentCodec.TYPE_REAL;
        }
        return ColdSegmentCodec.TYPE_INTEGER;
    }

    /** The value a row that predates a column holds in it, as {@code PRAGMA table_info} reports the default. */
    private static @Nullable Object defaultValue(@Nullable String declared, int type) {
        if (declared == null) {
            return null;
        }
        String value = declared.strip();
        while (value.length() >= 2 && value.startsWith("(") && value.endsWith(")")) {
            value = value.substring(1, value.length() - 1).strip();
        }
        if (value.equalsIgnoreCase("NULL")) {
            return null;
        }
        if (value.length() >= 2 && value.startsWith("'") && value.endsWith("'")) {
            value = value.substring(1, value.length() - 1).strip();
        }
        try {
            if (type == ColdSegmentCodec.TYPE_INTEGER) {
                return Long.valueOf(value);
            }
            if (type == ColdSegmentCodec.TYPE_REAL) {
                return Double.valueOf(value);
            }
        } catch (NumberFormatException e) {
            // Not a plain number: the codec cannot show it.
        }
        return ColdSegmentCodec.Columns.UNSUPPORTED_DEFAULT;
    }
}
