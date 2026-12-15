package gg.moonrise.hawkeye.core.repository.coreprotect.packed;

import gg.moonrise.hawkeye.core.repository.coreprotect.reader.SourceRowMapper;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Turns one row of a packed table, as its values in the table's present columns, into a
 * {@link SourceRow}: the same columns {@link SourceRowMapper} selects from an ordinary CoreProtect
 * table, found by name, with a missing column read as NULL. Item payloads the fork compressed on their
 * own are inflated ({@link PackedStore#unpack}).
 */
public final class PackedRows {

    private static final int ABSENT = -1;

    private final @NotNull SourceTable table;
    private final @NotNull PackedStore store;
    private final int time;
    private final int user;
    private final int world;
    private final int x;
    private final int y;
    private final int z;
    private final int type;
    private final int data;
    private final int amount;
    private final int action;
    private final int rolledBack;
    private final int blockData;
    private final int metadata;
    private final int face;
    private final int message;
    private final int[] lines = new int[SourceRow.Sign.LINES];

    /**
     * A mapper for one table.
     *
     * @param table the table
     * @param store the packed store, for the table's layout and compressed payloads
     * @throws SQLException when the layout cannot be read
     */
    public PackedRows(@NotNull SourceTable table, @NotNull PackedStore store) throws SQLException {
        PackedLayout layout = store.layout(table);
        this.table = table;
        this.store = store;
        this.time = layout.index("time");
        this.user = layout.index("user");
        this.world = layout.index("wid");
        this.x = layout.index("x");
        this.y = layout.index("y");
        this.z = layout.index("z");
        this.type = layout.index("type");
        this.data = layout.index("data");
        this.amount = layout.index("amount");
        this.action = layout.index("action");
        this.rolledBack = layout.index("rolled_back");
        this.blockData = layout.index("blockdata");
        this.metadata = layout.index("metadata");
        this.face = layout.index("face");
        this.message = layout.index("message");
        for (int line = 0; line < lines.length; line++) {
            lines[line] = layout.index("line_" + (line + 1));
        }
        if (time == ABSENT) {
            throw new SQLException("the CoreProtect table " + table.tableName() + " has no time column");
        }
    }

    /**
     * A row's time.
     *
     * @param values the row
     * @return Unix seconds, 0 for NULL
     */
    public long time(Object @NotNull [] values) {
        return number(values, time);
    }

    /**
     * The row as the import reads it.
     *
     * @param rowId  its rowid
     * @param values its values in the table's present columns
     * @param flag   the rollback state recorded beside a packed row, replacing the row's own; or
     *               {@code null}
     * @return the row
     * @throws SQLException when a compression dictionary cannot be read
     */
    public @NotNull SourceRow row(long rowId, Object @NotNull [] values, @Nullable Integer flag) throws SQLException {
        long when = number(values, time);
        int who = (int) number(values, user);
        int where = world == ABSENT || values[world] == null ? SourceRow.NO_WORLD : (int) number(values, world);
        int bx = (int) number(values, x);
        int by = (int) number(values, y);
        int bz = (int) number(values, z);
        int undone = flag != null ? flag : (int) number(values, rolledBack);
        return switch (table) {
            case BLOCK -> new SourceRow.Block(rowId, when, who, where, bx, by, bz, (int) number(values, type),
                    number(values, data), SourceRowMapper.blockData(bytes(values, blockData)),
                    (int) number(values, action), undone, null);
            case CONTAINER, ENTITY_CONTAINER -> new SourceRow.Container(table, rowId, when, who, where, bx, by, bz,
                    (int) number(values, type), (int) number(values, amount), store.unpack(bytes(values, metadata)),
                    (int) number(values, action), undone);
            case ITEM -> new SourceRow.Item(rowId, when, who, where, bx, by, bz, (int) number(values, type),
                    (int) number(values, amount), store.unpack(bytes(values, data)), (int) number(values, action));
            case SIGN -> new SourceRow.Sign(rowId, when, who, where, bx, by, bz, (int) number(values, action),
                    (int) number(values, face), signLines(values), undone);
            case CHAT, COMMAND -> new SourceRow.Message(table, rowId, when, who, where, bx, by, bz,
                    text(values, message));
            case SESSION -> new SourceRow.Session(rowId, when, who, where, bx, by, bz, (int) number(values, action));
            case ENTITY_INTERACTION -> new SourceRow.EntityInteraction(rowId, when, who, where, bx, by, bz,
                    (int) number(values, type), (int) number(values, action));
        };
    }

    private @NotNull List<String> signLines(Object @NotNull [] values) {
        List<String> text = new ArrayList<>(lines.length);
        for (int line : lines) {
            text.add(text(values, line));
        }
        return text;
    }

    /** An integer column; 0 for NULL, a missing column or a value that is not a number. */
    private static long number(Object @NotNull [] values, int column) {
        if (column == ABSENT) {
            return 0;
        }
        return switch (values[column]) {
            case Number number -> number.longValue();
            case String text -> parse(text);
            case null, default -> 0;
        };
    }

    private static long parse(@NotNull String text) {
        try {
            return Long.parseLong(text.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** A blob column; SQLite also lets a row hold text there. */
    private static byte @Nullable [] bytes(Object @NotNull [] values, int column) {
        if (column == ABSENT) {
            return null;
        }
        return switch (values[column]) {
            case byte[] blob -> blob;
            case String text -> text.getBytes(StandardCharsets.UTF_8);
            case null, default -> null;
        };
    }

    private static @NotNull String text(Object @NotNull [] values, int column) {
        if (column == ABSENT) {
            return "";
        }
        return switch (values[column]) {
            case String text -> text;
            case byte[] blob -> new String(blob, StandardCharsets.UTF_8);
            case null -> "";
            default -> values[column].toString();
        };
    }
}
