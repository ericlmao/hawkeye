package gg.moonrise.hawkeye.core.repository.event;

import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.TextSearch;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.util.List;
import java.util.Set;
import org.jetbrains.annotations.NotNull;

/**
 * A query with every name resolved to dictionary ids, ready to become SQL. Empty sets mean "no
 * filter". When {@code positions} is not empty it replaces {@code worlds} as the area condition, and
 * {@code bounds} trims the chunk-aligned ranges to the exact block box.
 *
 * <p>The item and text searches ({@code items}, {@code text}) are the rules SQL cannot apply: they need the item
 * NBT or the text inside a row's payload. The SQL keeps only rows with a payload for them (unless a row without
 * one can pass, {@link #needsPayload()}), and a reader applies them to the rows the other rules kept
 * ({@link #payloadRule()}); {@link #matches} does not include them.
 *
 * @param minId          the smallest id (the time window's start)
 * @param maxId          the largest id (the time window's end)
 * @param worlds         world ids to read (area: whole worlds)
 * @param positions      packed-position ranges per world (area: a box or a block)
 * @param bounds         exact y and z bounds of a box, or {@link Bounds#NONE}
 * @param nodes          node ids of the servers to read
 * @param actors         actor ids to keep
 * @param excludedActors actor ids to drop
 * @param actions        action codes to keep
 * @param types          subject type ids to keep
 * @param excludedTypes  subject type ids to drop
 * @param rollbackState  the rolled-back flag filter
 * @param items          the item search, or {@link ItemSearch#NONE}
 * @param text           the chat and command text search, or {@link TextSearch#NONE}
 * @param containers     container type ids a row's secondary column must hold (container transactions record the
 *                       container block's type there); empty for no filter
 */
public record EventFilter(
        long minId,
        long maxId,
        @NotNull Set<Integer> worlds,
        @NotNull List<WorldRange> positions,
        @NotNull Bounds bounds,
        @NotNull Set<Integer> nodes,
        @NotNull Set<Integer> actors,
        @NotNull Set<Integer> excludedActors,
        @NotNull Set<Integer> actions,
        @NotNull Set<Integer> types,
        @NotNull Set<Integer> excludedTypes,
        @NotNull RollbackState rollbackState,
        @NotNull ItemSearch items,
        @NotNull TextSearch text,
        @NotNull Set<Integer> containers) {

    /**
     * Copies the collections.
     *
     * @param minId          the smallest id
     * @param maxId          the largest id
     * @param worlds         world ids
     * @param positions      position ranges
     * @param bounds         exact box bounds
     * @param nodes          node ids
     * @param actors         actor ids
     * @param excludedActors excluded actor ids
     * @param actions        action codes
     * @param types          type ids
     * @param excludedTypes  excluded type ids
     * @param rollbackState  the flag filter
     * @param items          the item search
     * @param text           the text search
     * @param containers     container type ids
     */
    public EventFilter {
        worlds = Set.copyOf(worlds);
        positions = List.copyOf(positions);
        nodes = Set.copyOf(nodes);
        actors = Set.copyOf(actors);
        excludedActors = Set.copyOf(excludedActors);
        actions = Set.copyOf(actions);
        types = Set.copyOf(types);
        excludedTypes = Set.copyOf(excludedTypes);
        containers = Set.copyOf(containers);
    }

    /**
     * A filter without a text search or container filter.
     *
     * @param minId          the smallest id
     * @param maxId          the largest id
     * @param worlds         world ids
     * @param positions      position ranges
     * @param bounds         exact box bounds
     * @param nodes          node ids
     * @param actors         actor ids
     * @param excludedActors excluded actor ids
     * @param actions        action codes
     * @param types          type ids
     * @param excludedTypes  excluded type ids
     * @param rollbackState  the flag filter
     * @param items          the item search
     */
    public EventFilter(long minId, long maxId, @NotNull Set<Integer> worlds, @NotNull List<WorldRange> positions,
            @NotNull Bounds bounds, @NotNull Set<Integer> nodes, @NotNull Set<Integer> actors,
            @NotNull Set<Integer> excludedActors, @NotNull Set<Integer> actions, @NotNull Set<Integer> types,
            @NotNull Set<Integer> excludedTypes, @NotNull RollbackState rollbackState, @NotNull ItemSearch items) {
        this(minId, maxId, worlds, positions, bounds, nodes, actors, excludedActors, actions, types, excludedTypes,
                rollbackState, items, TextSearch.NONE, Set.of());
    }

    /**
     * A filter without an item search.
     *
     * @param minId          the smallest id
     * @param maxId          the largest id
     * @param worlds         world ids
     * @param positions      position ranges
     * @param bounds         exact box bounds
     * @param nodes          node ids
     * @param actors         actor ids
     * @param excludedActors excluded actor ids
     * @param actions        action codes
     * @param types          type ids
     * @param excludedTypes  excluded type ids
     * @param rollbackState  the flag filter
     */
    public EventFilter(long minId, long maxId, @NotNull Set<Integer> worlds, @NotNull List<WorldRange> positions,
            @NotNull Bounds bounds, @NotNull Set<Integer> nodes, @NotNull Set<Integer> actors,
            @NotNull Set<Integer> excludedActors, @NotNull Set<Integer> actions, @NotNull Set<Integer> types,
            @NotNull Set<Integer> excludedTypes, @NotNull RollbackState rollbackState) {
        this(minId, maxId, worlds, positions, bounds, nodes, actors, excludedActors, actions, types, excludedTypes,
                rollbackState, ItemSearch.NONE);
    }

    /**
     * A filter that matches every event in an id range.
     *
     * @param minId the smallest id
     * @param maxId the largest id
     * @return the filter
     */
    public static @NotNull EventFilter everything(long minId, long maxId) {
        return new EventFilter(minId, maxId, Set.of(), List.of(), Bounds.NONE, Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of(), Set.of(), RollbackState.ANY);
    }

    /**
     * This filter for a part of its area.
     *
     * @param range one of {@link #positions()}, or a part of one
     * @param minId the smallest id
     * @param maxId the largest id
     * @return the narrower filter
     */
    public @NotNull EventFilter within(@NotNull WorldRange range, long minId, long maxId) {
        return new EventFilter(minId, maxId, worlds, List.of(range), bounds, nodes, actors, excludedActors, actions,
                types, excludedTypes, rollbackState, items, text, containers);
    }

    /**
     * This filter without the events after an id.
     *
     * @param newestId the largest id
     * @return the filter, narrower unless it ends before that id already
     */
    public @NotNull EventFilter until(long newestId) {
        return new EventFilter(minId, Math.min(maxId, newestId), worlds, positions, bounds, nodes, actors,
                excludedActors, actions, types, excludedTypes, rollbackState, items, text, containers);
    }

    /**
     * Whether a row passes this filter: the same predicate {@link EventSql} writes as SQL, for events
     * read from archive segments. {@code EventFilterTest} checks that both agree. It is
     * {@link #matchesId} and {@link #matchesColumns}; an archive read applies the two separately, the
     * column rules first.
     *
     * @param row the row
     * @return {@code true} when the row matches
     */
    public boolean matches(@NotNull EventRow row) {
        return matchesId(row.id()) && matchesColumns(row.world(), row.position(), row.actor(), row.action(),
                row.subject(), row.rolledBack()) && matchesContainer(row.secondary());
    }

    /**
     * The rules that need a row's id: the id range and the nodes.
     *
     * @param id the event id
     * @return {@code true} when the id passes
     */
    public boolean matchesId(long id) {
        return id >= minId && id <= maxId && (nodes.isEmpty() || nodes.contains(EventIds.node(id)));
    }

    /**
     * Every rule that a row's own columns decide but {@link #matchesId} and {@link #matchesContainer}.
     *
     * @param world      the world id
     * @param position   the packed position
     * @param actor      the actor id
     * @param action     the action code
     * @param subject    the subject type id, or 0
     * @param rolledBack whether the row is rolled back
     * @return {@code true} when the row passes
     */
    public boolean matchesColumns(int world, long position, int actor, int action, int subject, boolean rolledBack) {
        return matchesPlace(world, position) && matchesActor(actor) && matchesAction(action)
                && matchesType(subject) && matchesRollback(rolledBack);
    }

    /**
     * Whether a filter's place rules need the position, not just the world ({@link #matchesWorld}).
     *
     * @return {@code true} when there are position ranges
     */
    public boolean hasArea() {
        return !positions.isEmpty();
    }

    /**
     * Whether one index finds the events whatever the values are: those of single blocks, or of actors anywhere.
     *
     * @return {@code false} when the best way to read them depends on the area, the times or the actions
     */
    public boolean seeksOneIndex() {
        return hasArea() ? positions.stream().allMatch(range -> range.from() == range.to()) : !actors.isEmpty();
    }

    /**
     * The place rule: inside a position range when there are any ({@link #inPositions}), else in a
     * listed world.
     *
     * @param world    the world id
     * @param position the packed position
     * @return {@code true} when the place passes
     */
    public boolean matchesPlace(int world, long position) {
        return positions.isEmpty() ? matchesWorld(world) : inPositions(world, position);
    }

    /**
     * The whole-world rule, used when there are no position ranges.
     *
     * @param world the world id
     * @return {@code true} when no world is listed or the world is
     */
    public boolean matchesWorld(int world) {
        return worlds.isEmpty() || worlds.contains(world);
    }

    /**
     * Whether a place is inside one of the position ranges (with its local-x trim) and the bounds.
     *
     * @param world    the world id
     * @param position the packed position
     * @return {@code true} when inside
     */
    public boolean inPositions(int world, long position) {
        int localX = (int) ((position >>> 16) & 15);
        boolean inside = false;
        for (WorldRange range : positions) {
            if (range.world() == world && position >= range.from() && position <= range.to()
                    && localX >= range.minLocalX() && localX <= range.maxLocalX()) {
                inside = true;
                break;
            }
        }
        if (!inside || !bounds.active()) {
            return inside;
        }
        int y = BlockPositions.y(position);
        int z = BlockPositions.z(position);
        return y >= bounds.minY() && y <= bounds.maxY() && z >= bounds.minZ() && z <= bounds.maxZ();
    }

    /**
     * The actor rule: listed (when any are) and not excluded.
     *
     * @param actor the actor id
     * @return {@code true} when the actor passes
     */
    public boolean matchesActor(int actor) {
        return (actors.isEmpty() || actors.contains(actor)) && !excludedActors.contains(actor);
    }

    /**
     * Whether the actor rule can drop a row.
     *
     * @return {@code true} when actors are listed or excluded
     */
    public boolean filtersActors() {
        return !actors.isEmpty() || !excludedActors.isEmpty();
    }

    /**
     * The action rule.
     *
     * @param action the action code
     * @return {@code true} when no action is listed or the action is
     */
    public boolean matchesAction(int action) {
        return actions.isEmpty() || actions.contains(action);
    }

    /**
     * The subject type rule: listed (when any are) and not excluded.
     *
     * @param subject the subject type id, or 0
     * @return {@code true} when the subject passes
     */
    public boolean matchesType(int subject) {
        return (types.isEmpty() || types.contains(subject)) && !excludedTypes.contains(subject);
    }

    /**
     * Whether the type rule can drop a row.
     *
     * @return {@code true} when types are listed or excluded
     */
    public boolean filtersTypes() {
        return !types.isEmpty() || !excludedTypes.isEmpty();
    }

    /**
     * The container rule: the secondary column holds a listed container type (when any are).
     *
     * @param secondary the secondary type id, or 0
     * @return {@code true} when it passes
     */
    public boolean matchesContainer(int secondary) {
        return containers.isEmpty() || containers.contains(secondary);
    }

    /**
     * Whether the container rule can drop a row.
     *
     * @return {@code true} when container types are listed
     */
    public boolean filtersContainers() {
        return !containers.isEmpty();
    }

    /**
     * Whether the item or text search can drop a row: then each row needs {@link #payloadRule()}.
     *
     * @return {@code true} when there is an item or text search
     */
    public boolean filtersPayloads() {
        return !items.isEmpty() || !text.isEmpty();
    }

    /**
     * Whether only rows with a payload can match: every payload search but one for plain stacks
     * ({@link ItemSearch#matchesPlain()}), which has no payload.
     *
     * @return {@code true} when a row without a payload never passes
     */
    public boolean needsPayload() {
        return filtersPayloads() && !(text.isEmpty() && items.matchesPlain());
    }

    /**
     * The item and text searches as a rule over payloads, for one read (it remembers the answers for payloads it
     * has seen; not thread-safe).
     *
     * @return the rule
     */
    public @NotNull PayloadRule payloadRule() {
        return new PayloadRule(items, text);
    }

    /**
     * The rolled-back rule.
     *
     * @param rolledBack whether the row is rolled back
     * @return {@code true} when the flag passes
     */
    public boolean matchesRollback(boolean rolledBack) {
        return switch (rollbackState) {
            case ANY -> true;
            case ACTIVE -> !rolledBack;
            case ROLLED_BACK -> rolledBack;
        };
    }

    /**
     * An inclusive range of packed positions in one world: one chunk column of a box, or one block.
     *
     * @param world     the world id
     * @param from      the first packed position
     * @param to        the last packed position
     * @param minLocalX the smallest {@code x & 15} inside the box in this column (0 when unbounded)
     * @param maxLocalX the largest {@code x & 15} inside the box in this column (15 when unbounded)
     */
    public record WorldRange(int world, long from, long to, int minLocalX, int maxLocalX) {

        /**
         * A range with no local-x trimming.
         *
         * @param world the world id
         * @param from  the first packed position
         * @param to    the last packed position
         * @return the range
         */
        public static @NotNull WorldRange of(int world, long from, long to) {
            return new WorldRange(world, from, to, 0, 15);
        }

        /**
         * The same column between two other positions.
         *
         * @param first the first packed position
         * @param last  the last packed position
         * @return the range
         */
        public @NotNull WorldRange between(long first, long last) {
            return new WorldRange(world, first, last, minLocalX, maxLocalX);
        }

        /**
         * Whether the local-x bounds trim anything.
         *
         * @return {@code false} when every local x is inside
         */
        public boolean trimsX() {
            return minLocalX > 0 || maxLocalX < 15;
        }
    }

    /**
     * Exact y and z bounds of a box (x is trimmed per column by {@link WorldRange}).
     *
     * @param minY smallest y
     * @param maxY largest y
     * @param minZ smallest z
     * @param maxZ largest z
     */
    public record Bounds(int minY, int maxY, int minZ, int maxZ) {

        /** No trimming: the ranges are exact already (a single block, or no area). */
        public static final Bounds NONE = new Bounds(Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE,
                Integer.MAX_VALUE);

        /**
         * Whether these bounds trim anything.
         *
         * @return {@code false} for {@link #NONE}
         */
        public boolean active() {
            return !equals(NONE);
        }
    }
}
