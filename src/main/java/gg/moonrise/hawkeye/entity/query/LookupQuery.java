package gg.moonrise.hawkeye.entity.query;

import gg.moonrise.hawkeye.entity.action.Action;
import java.util.EnumSet;
import java.util.Set;
import org.jetbrains.annotations.NotNull;

/**
 * What to read: the filter shared by lookups, the inspector, rollbacks, restores and purges. An empty
 * set means "no filter" for that dimension.
 *
 * @param servers        which servers' events
 * @param area           where
 * @param time           when
 * @param actors         who (player names or {@code #sources}, lower case)
 * @param excludedActors who not
 * @param actions        what happened
 * @param includedTypes  namespaced materials or entity types to keep ({@code minecraft:stone})
 * @param excludedTypes  namespaced materials or entity types to drop
 * @param rollbackState  which events by their rolled-back flag
 * @param items          the item search ({@code name:}, {@code lore:}, ...), or {@link ItemSearch#NONE}
 * @param text           the chat and command text search ({@code text:}), or {@link TextSearch#NONE}
 * @param containers     namespaced container block types a container transaction must have happened at
 *                       ({@code ct:}); empty for no filter
 * @param order          the order a lookup lists its events in (rollbacks and counts ignore it)
 */
public record LookupQuery(
        @NotNull ServerScope servers,
        @NotNull Area area,
        @NotNull TimeWindow time,
        @NotNull Set<String> actors,
        @NotNull Set<String> excludedActors,
        @NotNull Set<Action> actions,
        @NotNull Set<String> includedTypes,
        @NotNull Set<String> excludedTypes,
        @NotNull RollbackState rollbackState,
        @NotNull ItemSearch items,
        @NotNull TextSearch text,
        @NotNull Set<String> containers,
        @NotNull LookupOrder order) {

    /**
     * Copies the sets.
     *
     * @param servers        which servers' events
     * @param area           where
     * @param time           when
     * @param actors         who
     * @param excludedActors who not
     * @param actions        what happened
     * @param includedTypes  types to keep
     * @param excludedTypes  types to drop
     * @param rollbackState  which events by their flag
     * @param items          the item search
     * @param text           the text search
     * @param containers     container block types
     * @param order          the listing order
     */
    public LookupQuery {
        actors = Set.copyOf(actors);
        excludedActors = Set.copyOf(excludedActors);
        actions = actions.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(actions));
        includedTypes = Set.copyOf(includedTypes);
        excludedTypes = Set.copyOf(excludedTypes);
        containers = Set.copyOf(containers);
    }

    /**
     * A query without a text search or container filter, listed newest first.
     *
     * @param servers        which servers' events
     * @param area           where
     * @param time           when
     * @param actors         who
     * @param excludedActors who not
     * @param actions        what happened
     * @param includedTypes  types to keep
     * @param excludedTypes  types to drop
     * @param rollbackState  which events by their flag
     * @param items          the item search
     */
    public LookupQuery(@NotNull ServerScope servers, @NotNull Area area, @NotNull TimeWindow time,
            @NotNull Set<String> actors, @NotNull Set<String> excludedActors, @NotNull Set<Action> actions,
            @NotNull Set<String> includedTypes, @NotNull Set<String> excludedTypes,
            @NotNull RollbackState rollbackState, @NotNull ItemSearch items) {
        this(servers, area, time, actors, excludedActors, actions, includedTypes, excludedTypes, rollbackState, items,
                TextSearch.NONE, Set.of(), LookupOrder.NEWEST_FIRST);
    }

    /**
     * A query without an item search.
     *
     * @param servers        which servers' events
     * @param area           where
     * @param time           when
     * @param actors         who
     * @param excludedActors who not
     * @param actions        what happened
     * @param includedTypes  types to keep
     * @param excludedTypes  types to drop
     * @param rollbackState  which events by their flag
     */
    public LookupQuery(@NotNull ServerScope servers, @NotNull Area area, @NotNull TimeWindow time,
            @NotNull Set<String> actors, @NotNull Set<String> excludedActors, @NotNull Set<Action> actions,
            @NotNull Set<String> includedTypes, @NotNull Set<String> excludedTypes,
            @NotNull RollbackState rollbackState) {
        this(servers, area, time, actors, excludedActors, actions, includedTypes, excludedTypes, rollbackState,
                ItemSearch.NONE);
    }

    /**
     * A query with no filter but the area.
     *
     * @param area where
     * @return the query, on this server, over all time
     */
    public static @NotNull LookupQuery at(@NotNull Area area) {
        return new LookupQuery(new ServerScope.Local(), area, TimeWindow.ALL, Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of(), RollbackState.ANY);
    }

    /**
     * Whether a part of this query is decided by reading payloads (an item or text search), which costs about a
     * hundred times a column match.
     *
     * @return {@code true} with an item or text search
     */
    public boolean searchesPayloads() {
        return !items.isEmpty() || !text.isEmpty();
    }

    /**
     * This query with another rollback-state filter.
     *
     * @param state the filter
     * @return the copy
     */
    public @NotNull LookupQuery withRollbackState(@NotNull RollbackState state) {
        return new LookupQuery(servers, area, time, actors, excludedActors, actions, includedTypes, excludedTypes,
                state, items, text, containers, order);
    }

    /**
     * This query with another action filter.
     *
     * @param filter the actions
     * @return the copy
     */
    public @NotNull LookupQuery withActions(@NotNull Set<Action> filter) {
        return new LookupQuery(servers, area, time, actors, excludedActors, filter, includedTypes, excludedTypes,
                rollbackState, items, text, containers, order);
    }

    /**
     * This query in another area, every filter kept.
     *
     * @param where the area
     * @return the copy
     */
    public @NotNull LookupQuery withArea(@NotNull Area where) {
        return new LookupQuery(servers, where, time, actors, excludedActors, actions, includedTypes, excludedTypes,
                rollbackState, items, text, containers, order);
    }

    /**
     * This query with another time window.
     *
     * @param window the window
     * @return the copy
     */
    public @NotNull LookupQuery withTime(@NotNull TimeWindow window) {
        return new LookupQuery(servers, area, window, actors, excludedActors, actions, includedTypes, excludedTypes,
                rollbackState, items, text, containers, order);
    }
}
