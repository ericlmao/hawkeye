package gg.moonrise.hawkeye.core.repository.coreprotect.reader;

import gg.moonrise.hawkeye.core.repository.coreprotect.schema.SourceSchema;
import gg.moonrise.hawkeye.entity.importer.source.SourceHead;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.IntPredicate;
import org.jetbrains.annotations.NotNull;

/**
 * Fills in what {@code block} rows keep in other tables under the rowid in their {@code data}: the UUID of a spawned
 * entity ({@code entity_spawn}) and the owner of a head ({@code skull}). A page costs one {@code IN (...)} query per
 * table and 500 rows. A row alone does not tell that its block is a head, so every break and place with a data value
 * is looked up; who maps the row knows the block and ignores the rest. Without the table (an older CoreProtect) the
 * rows stay as they are.
 */
public final class BlockReferences {

    /** The block action of an entity spawn. */
    public static final int SPAWN_ACTION = 13;

    /** The last of the two block actions that log a block: a break is 0, a place 1. */
    private static final int PLACE_ACTION = 1;

    private static final String SPAWNS = "entity_spawn";
    private static final String HEADS = "skull";

    private final @NotNull SourceSchema schema;
    private final @NotNull RowLookup lookup;

    /**
     * A resolver.
     *
     * @param connection the source connection
     * @param schema     its schema
     */
    public BlockReferences(@NotNull Connection connection, @NotNull SourceSchema schema) {
        this.schema = schema;
        this.lookup = new RowLookup(connection, schema);
    }

    /**
     * The page with UUIDs and heads filled in where they are known.
     *
     * @param rows a page of {@code block} rows
     * @return the same rows, those that refer to another table replaced by copies carrying what it holds
     * @throws SQLException when reading fails
     */
    public @NotNull List<SourceRow> resolve(@NotNull List<SourceRow> rows) throws SQLException {
        List<Long> spawns = references(rows, action -> action == SPAWN_ACTION);
        List<Long> heads = references(rows, BlockReferences::logsABlock);
        Map<Long, UUID> uuids = spawns.isEmpty() || !schema.has(SPAWNS, "uuid") ? Map.of()
                : lookup.read(SPAWNS, List.of("uuid"), spawns, row -> SourceNamesReader.uuid(row.getString(2)));
        Map<Long, SourceHead> owners = heads.isEmpty() || !schema.has(HEADS, "owner") ? Map.of()
                : lookup.read(HEADS, List.of("owner", "skin"), heads, row -> Optional.of(
                        new SourceHead(row.getString(2), row.getString(3))).filter(head -> !head.isEmpty()));
        if (uuids.isEmpty() && owners.isEmpty()) {
            return rows;
        }
        List<SourceRow> out = new ArrayList<>(rows.size());
        for (SourceRow row : rows) {
            if (!(row instanceof SourceRow.Block block)) {
                out.add(row);
            } else if (block.action() == SPAWN_ACTION) {
                out.add(block.withEntity(uuids.get(block.data())));
            } else if (logsABlock(block.action())) {
                out.add(block.withHead(owners.get(block.data())));
            } else {
                out.add(row);
            }
        }
        return out;
    }

    private static boolean logsABlock(int action) {
        return action >= 0 && action <= PLACE_ACTION;
    }

    private static @NotNull List<Long> references(@NotNull List<SourceRow> rows, @NotNull IntPredicate action) {
        List<Long> ids = new ArrayList<>();
        for (SourceRow row : rows) {
            if (row instanceof SourceRow.Block block && block.data() > 0 && action.test(block.action())) {
                ids.add(block.data());
            }
        }
        return ids;
    }
}
