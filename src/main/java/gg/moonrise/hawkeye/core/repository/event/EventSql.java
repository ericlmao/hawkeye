package gg.moonrise.hawkeye.core.repository.event;

import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.Tables;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.StringJoiner;
import org.jetbrains.annotations.NotNull;

/**
 * Builds the {@code event} queries from an {@link EventFilter}. One builder serves every engine; the
 * plans it aims for are in docs/architecture.md ("Indexes and query shapes"):
 * <ul>
 *   <li>an area becomes one {@code (world = ? AND pos BETWEEN ? AND ?)} term per chunk column, OR-ed,
 *       which every engine answers with index range scans on {@code (world, pos)}; residual
 *       predicates trim the chunk-aligned ranges to the exact box. They only extract low bits
 *       ({@code (pos >> n) & mask}), which gives the same answer whether an engine shifts
 *       arithmetically (SQLite, PostgreSQL) or logically (MySQL);</li>
 *   <li>a whole-world filter is written as {@code (world + 0) IN (...)} so no engine uses the
 *       position index for it and the newest-first primary-key scan stays the plan;</li>
 *   <li>a server filter reads the node bits of the id;</li>
 *   <li>an item search keeps rows with a payload ({@code data IS NOT NULL}); the reader applies the search
 *       itself ({@link EventFilter#payloadRule()}).</li>
 * </ul>
 */
public final class EventSql {

    /** The columns of every select and insert, in order. */
    public static final List<String> COLUMNS = List.of("id", "world", "pos", "actor", "action", "subject",
            "secondary", "amount", "flags", "data");

    private static final String SELECT = String.join(", ", COLUMNS);
    private static final long Z_OFFSET = 1L << 25;

    private EventSql() {
    }

    /**
     * A page of events.
     *
     * @param tables      the table names
     * @param filter      the filter
     * @param cursor      exclusive keyset bound: rows with ids beyond it in the reading direction are
     *                    skipped ({@code 0} for the first page newest-first or oldest-first)
     * @param limit       the most rows
     * @param newestFirst the order
     * @return the statement
     */
    public static @NotNull BoundSql select(@NotNull Tables tables, @NotNull EventFilter filter, long cursor, int limit,
            boolean newestFirst) {
        List<Object> parameters = new ArrayList<>();
        String where = where(filter, cursor, newestFirst, parameters);
        parameters.add(limit);
        return new BoundSql("SELECT " + SELECT + " FROM " + tables.event() + " WHERE " + where + " ORDER BY id "
                + (newestFirst ? "DESC" : "ASC") + " LIMIT ?", parameters);
    }

    /**
     * A page of events for a read that looks at every payload: {@link #select}, but a payload above
     * {@link HotPage#share} stays behind, and its length follows the columns.
     *
     * @param tables      the table names
     * @param columns     what to select
     * @param filter      the filter
     * @param cursor      exclusive keyset bound ({@link #select})
     * @param limit       the most rows
     * @param newestFirst the order
     * @return the statement
     */
    public static @NotNull BoundSql selectPage(@NotNull Tables tables, @NotNull HotPage.Columns columns,
            @NotNull EventFilter filter, long cursor, int limit, boolean newestFirst) {
        return page(tables, columns, filter, cursor, limit, newestFirst, newestFirst ? "id DESC" : "id ASC");
    }

    /**
     * The first events of one position range by position, then id: the order of the index on {@code (world, pos)}, so
     * nothing is sorted. {@link #selectPage} orders by id and has to read and sort the whole area for every page.
     *
     * @param tables  the table names
     * @param columns what to select
     * @param filter  a filter with a single position range
     * @param limit   the most rows
     * @return the statement, with the columns of {@link #selectPage}
     */
    public static @NotNull BoundSql selectByPosition(@NotNull Tables tables, @NotNull HotPage.Columns columns,
            @NotNull EventFilter filter, int limit) {
        return page(tables, columns, filter, 0, limit, false, "pos, id");
    }

    private static @NotNull BoundSql page(@NotNull Tables tables, @NotNull HotPage.Columns columns,
            @NotNull EventFilter filter, long cursor, int limit, boolean newestFirst, @NotNull String order) {
        List<Object> parameters = new ArrayList<>();
        parameters.add(HotPage.share(limit));
        String where = where(filter, cursor, newestFirst, parameters);
        parameters.add(limit);
        return new BoundSql("SELECT " + columns.select() + " FROM " + tables.event() + " WHERE " + where
                + " ORDER BY " + order + " LIMIT ?", parameters);
    }

    /**
     * Some events by id.
     *
     * @param tables the table names
     * @param ids    the event ids
     * @return the statement, oldest first
     */
    public static @NotNull BoundSql selectIds(@NotNull Tables tables, @NotNull Collection<Long> ids) {
        List<Object> parameters = new ArrayList<>();
        return new BoundSql("SELECT " + SELECT + " FROM " + tables.event() + " WHERE id IN (" + list(ids, parameters)
                + ") ORDER BY id", parameters);
    }

    /**
     * A page of the kills of players and of all deaths, oldest first, without their payloads. The payload may not even
     * be in a condition: MySQL and MariaDB would then read that of every event they pass, and large ones lie apart.
     *
     * @param tables  the table names
     * @param kill    the action code of a kill
     * @param victim  the type id of a player
     * @param death   the action code of a death
     * @param afterId the exclusive lower id bound
     * @param limit   the most rows
     * @return the statement, with every column but the last of {@link #COLUMNS}
     */
    public static @NotNull BoundSql selectPlayerKills(@NotNull Tables tables, int kill, int victim, int death,
            long afterId, int limit) {
        return new BoundSql("SELECT " + String.join(", ", COLUMNS.subList(0, COLUMNS.size() - 1)) + " FROM "
                + tables.event() + " WHERE id > ? AND (action = ? OR action = ? AND subject = ?)"
                + " ORDER BY id LIMIT ?", List.of(afterId, death, kill, victim, limit));
    }

    /**
     * The ids and payloads of some events.
     *
     * @param tables the table names
     * @param ids    the event ids
     * @return the statement
     */
    static @NotNull BoundSql selectPayloads(@NotNull Tables tables, @NotNull Collection<Long> ids) {
        List<Object> parameters = new ArrayList<>();
        return new BoundSql("SELECT id, data FROM " + tables.event() + " WHERE id IN (" + list(ids, parameters) + ")",
                parameters);
    }

    /**
     * The ids of those of some events that have no payload.
     *
     * @param tables the table names
     * @param ids    the event ids
     * @return the statement
     */
    static @NotNull BoundSql selectWithoutPayload(@NotNull Tables tables, @NotNull Collection<Long> ids) {
        List<Object> parameters = new ArrayList<>();
        return new BoundSql("SELECT id FROM " + tables.event() + " WHERE id IN (" + list(ids, parameters)
                + ") AND data IS NULL", parameters);
    }

    /**
     * The ids of those of some events that are rolled back. A database server locks them until the transaction ends.
     *
     * @param sql the shard's SQL context
     * @param ids the event ids
     * @return the statement
     */
    static @NotNull BoundSql selectRolledBack(@NotNull Sql sql, @NotNull Collection<Long> ids) {
        List<Object> parameters = new ArrayList<>();
        return new BoundSql("SELECT id FROM " + sql.tables().event() + " WHERE id IN (" + list(ids, parameters)
                + ") AND (flags & 1) = 1" + (sql.dialect() == Dialect.SQLITE ? "" : " FOR UPDATE"), parameters);
    }

    /**
     * The number of matching events.
     *
     * @param tables the table names
     * @param filter the filter
     * @return the statement
     */
    public static @NotNull BoundSql count(@NotNull Tables tables, @NotNull EventFilter filter) {
        List<Object> parameters = new ArrayList<>();
        String where = where(filter, 0, true, parameters);
        return new BoundSql("SELECT COUNT(*) FROM " + tables.event() + " WHERE " + where, parameters);
    }

    /**
     * Deletes up to {@code limit} of the oldest events between two ids, optionally only in some worlds.
     *
     * @param dialect the engine
     * @param tables  the table names
     * @param fromId  the inclusive lower id bound, 0 for none
     * @param belowId the exclusive upper id bound
     * @param worlds  world ids to purge, or empty for all
     * @param limit   the most rows
     * @return the statement
     */
    public static @NotNull BoundSql deleteBatch(@NotNull Dialect dialect, @NotNull Tables tables, long fromId,
            long belowId, @NotNull Collection<Integer> worlds, int limit) {
        List<Object> parameters = new ArrayList<>();
        if (fromId > 0) {
            parameters.add(fromId);
        }
        parameters.add(belowId);
        String condition = (fromId > 0 ? "id >= ? AND " : "") + "id < ?"
                + (worlds.isEmpty() ? "" : " AND world IN (" + list(worlds, parameters) + ")");
        parameters.add(limit);
        String sql = switch (dialect) {
            case MYSQL -> "DELETE FROM " + tables.event() + " WHERE " + condition + " ORDER BY id LIMIT ?";
            case SQLITE -> "DELETE FROM " + tables.event() + " WHERE id IN (SELECT id FROM " + tables.event()
                    + " WHERE " + condition + " ORDER BY id LIMIT ?)";
            // Locked, the limit counts only rows that are still there. Otherwise a batch that another server deletes
            // meanwhile is waited for and then found gone, and the purge takes that for the end. As an array the ids
            // are looked up in the primary key; joined with them, the whole table is read for every batch.
            case POSTGRESQL -> "DELETE FROM " + tables.event() + " WHERE id = ANY(ARRAY(SELECT id FROM "
                    + tables.event() + " WHERE " + condition + " ORDER BY id LIMIT ? FOR UPDATE))";
        };
        return new BoundSql(sql, parameters);
    }

    /**
     * The last of the next {@code limit} events that a purge of some worlds deletes; no row when fewer are left.
     *
     * @param tables  the table names
     * @param fromId  the inclusive lower id bound
     * @param belowId the exclusive upper id bound
     * @param worlds  world ids to purge, at least one
     * @param limit   the most rows
     * @return the query of one id
     */
    public static @NotNull BoundSql lastOfBatch(@NotNull Tables tables, long fromId, long belowId,
            @NotNull Collection<Integer> worlds, int limit) {
        List<Object> parameters = new ArrayList<>(List.of(fromId, belowId));
        String sql = "SELECT id FROM " + tables.event() + " WHERE id >= ? AND id < ? AND world IN ("
                + list(worlds, parameters) + ") ORDER BY id LIMIT 1 OFFSET ?";
        parameters.add(limit - 1);
        return new BoundSql(sql, parameters);
    }

    /**
     * The ids of the oldest events of some worlds between two ids. SQLite answers it from the index by world and place,
     * and so sorts everything these worlds have. With a window it reads the table by id instead and ends there: that
     * is quick where many events are of these worlds, and may find fewer than there are.
     *
     * @param tables  the table names
     * @param fromId  the inclusive lower id bound
     * @param belowId the exclusive upper id bound
     * @param worlds  world ids, at least one
     * @param window  the most events of any world to look at, 0 for no such bound
     * @param limit   the most ids
     * @return the query of ids, the oldest first
     */
    public static @NotNull BoundSql oldestOfWorlds(@NotNull Tables tables, long fromId, long belowId,
            @NotNull Collection<Integer> worlds, long window, int limit) {
        List<Object> parameters = new ArrayList<>(List.of(fromId, belowId));
        String sql;
        if (window > 0) {
            parameters.add(window);
            sql = "SELECT id FROM (SELECT id, world FROM " + tables.event()
                    + " WHERE id >= ? AND id < ? ORDER BY id LIMIT ?) looked WHERE world IN (";
        } else {
            sql = "SELECT id FROM " + tables.event() + " WHERE id >= ? AND id < ? AND world IN (";
        }
        sql += list(worlds, parameters) + ") ORDER BY id LIMIT ?";
        parameters.add(limit);
        return new BoundSql(sql, parameters);
    }

    /**
     * Sets or clears the rolled-back flag of some events.
     *
     * @param tables     the table names
     * @param ids        the event ids
     * @param rolledBack the new flag value
     * @return the statement
     */
    public static @NotNull BoundSql setRolledBack(@NotNull Tables tables, @NotNull Collection<Long> ids,
            boolean rolledBack) {
        List<Object> parameters = new ArrayList<>();
        String flag = rolledBack ? "flags - (flags & 1) + 1" : "flags - (flags & 1)";
        return new BoundSql("UPDATE " + tables.event() + " SET flags = " + flag + " WHERE id IN ("
                + list(ids, parameters) + ")", parameters);
    }

    private static @NotNull String where(@NotNull EventFilter filter, long cursor, boolean newestFirst,
            @NotNull List<Object> parameters) {
        long min = filter.minId();
        long max = filter.maxId();
        if (cursor != 0) {
            if (newestFirst) {
                max = Math.min(max, cursor - 1);
            } else {
                min = Math.max(min, cursor + 1);
            }
        }
        List<String> conditions = new ArrayList<>();
        conditions.add("id BETWEEN ? AND ?");
        parameters.add(min);
        parameters.add(max);
        if (!filter.positions().isEmpty()) {
            StringJoiner area = new StringJoiner(" OR ", "(", ")");
            for (EventFilter.WorldRange range : filter.positions()) {
                parameters.add(range.world());
                parameters.add(range.from());
                if (range.from() == range.to()) {
                    area.add("(world = ? AND pos = ?)");
                    continue;
                }
                parameters.add(range.to());
                if (range.trimsX()) {
                    area.add("(world = ? AND pos BETWEEN ? AND ? AND ((pos >> 16) & 15) BETWEEN ? AND ?)");
                    parameters.add(range.minLocalX());
                    parameters.add(range.maxLocalX());
                } else {
                    area.add("(world = ? AND pos BETWEEN ? AND ?)");
                }
            }
            conditions.add(area.toString());
            EventFilter.Bounds bounds = filter.bounds();
            if (bounds.active()) {
                conditions.add("(pos & 4095) BETWEEN ? AND ?");
                parameters.add(bounds.minY() - BlockPositions.MIN_Y);
                parameters.add(bounds.maxY() - BlockPositions.MIN_Y);
                // (chunk z + 2^21) * 16 + (z & 15) = z + 2^25: non-negative and monotonic in z.
                conditions.add("(((pos >> 20) & 4194303) * 16 + ((pos >> 12) & 15)) BETWEEN ? AND ?");
                parameters.add((long) bounds.minZ() + Z_OFFSET);
                parameters.add((long) bounds.maxZ() + Z_OFFSET);
            }
        } else if (!filter.worlds().isEmpty()) {
            conditions.add("(world + 0) IN (" + list(filter.worlds(), parameters) + ")");
        }
        if (!filter.nodes().isEmpty()) {
            conditions.add("((id >> " + EventIds.SEQUENCE_BITS + ") & " + EventIds.MAX_NODE + ") IN ("
                    + list(filter.nodes(), parameters) + ")");
        }
        in(conditions, "actor", false, filter.actors(), parameters);
        in(conditions, "actor", true, filter.excludedActors(), parameters);
        in(conditions, "action", false, filter.actions(), parameters);
        in(conditions, "subject", false, filter.types(), parameters);
        in(conditions, "subject", true, filter.excludedTypes(), parameters);
        in(conditions, "secondary", false, filter.containers(), parameters);
        if (filter.needsPayload()) {
            // The item or text search itself needs the payload and is applied to the rows read.
            conditions.add("data IS NOT NULL");
        }
        switch (filter.rollbackState()) {
            case ANY -> {
                // No flag condition.
            }
            case ACTIVE -> conditions.add("(flags & 1) = 0");
            case ROLLED_BACK -> conditions.add("(flags & 1) = 1");
        }
        return String.join(" AND ", conditions);
    }

    private static void in(@NotNull List<String> conditions, @NotNull String column, boolean negated,
            @NotNull Collection<Integer> values, @NotNull List<Object> parameters) {
        if (!values.isEmpty()) {
            conditions.add(column + (negated ? " NOT IN (" : " IN (") + list(values, parameters) + ")");
        }
    }

    private static @NotNull String list(@NotNull Collection<? extends Number> values,
            @NotNull List<Object> parameters) {
        parameters.addAll(values);
        return Dialect.placeholders(values.size());
    }
}
