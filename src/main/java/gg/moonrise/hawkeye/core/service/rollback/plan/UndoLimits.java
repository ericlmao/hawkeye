package gg.moonrise.hawkeye.core.service.rollback.plan;

import gg.moonrise.hawkeye.core.service.rollback.EventIdSet;
import gg.moonrise.hawkeye.entity.payload.Payload;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jetbrains.annotations.NotNull;

/**
 * What undoing an operation must do differently from what its events say. Where a container was replaced that no
 * longer held its recorded items, someone took them and still has them: the undo must not create them again. And
 * entity events are only ever reversed by a rollback. Filled by several region threads at once on Folia.
 */
public final class UndoLimits {

    private final Set<Long> skipped = ConcurrentHashMap.newKeySet();
    private final List<EventIdSet> superseded = new CopyOnWriteArrayList<>();
    private final Set<Place> supersededBlocks = ConcurrentHashMap.newKeySet();
    private final Map<Place, List<Payload.Slot>> contents = new ConcurrentHashMap<>();
    private final Map<Place, Displaced> containers = new ConcurrentHashMap<>();
    private final Map<Place, List<ContainerSwap.Dropped>> drops = new ConcurrentHashMap<>();

    /**
     * Leaves events out of an undo.
     *
     * @param events the event ids
     */
    public void skip(@NotNull Collection<Long> events) {
        skipped.addAll(events);
    }

    /**
     * Whether an undo leaves an event out.
     *
     * @param event the event id
     * @return {@code true} when it does
     */
    public boolean skips(long event) {
        return skipped.contains(event) || superseded.stream().anyMatch(events -> events.contains(event));
    }

    /**
     * Leaves events out of an undo because a later operation dealt with them: what it found and left in the world
     * is noted in its own limits, not in these. A block one of them changed is left out altogether, or the undo
     * would set it, and fill it, as if the later operation had not been.
     *
     * @param events those of the undone operation's events the later one flagged
     * @param plan   the later one's plan
     */
    public void supersede(@NotNull EventIdSet events, @NotNull RollbackPlan plan) {
        EventIdSet dealtWith = events.filter(event -> !skips(event));
        if (dealtWith.size() == 0) {
            return;
        }
        superseded.add(dealtWith);
        plan.chunks().forEach(chunk -> chunk.changes().stream()
                .filter(change -> change instanceof PlannedChange.SetBlock
                        && change.events().stream().anyMatch(dealtWith::contains))
                .forEach(change -> supersededBlocks.add(new Place(chunk.world(), change.position()))));
    }

    /**
     * Whether an undo leaves everything at a position alone.
     *
     * @param world    the world name
     * @param position the packed position
     * @return {@code true} when a later operation set the block there
     */
    public boolean superseded(@NotNull String world, long position) {
        return !supersededBlocks.isEmpty() && supersededBlocks.contains(new Place(world, position));
    }

    /**
     * Notes what a replaced container still held of its recorded contents.
     *
     * @param world    the world name
     * @param position the packed position
     * @param found    the slots, less than were recorded
     */
    public void contents(@NotNull String world, long position, @NotNull List<Payload.Slot> found) {
        contents.put(new Place(world, position), List.copyOf(found));
    }

    /**
     * What an undo puts into the container at a position instead of the recorded contents.
     *
     * @param world    the world name
     * @param position the packed position
     * @return the slots, or empty when the recorded contents were all there
     */
    public @NotNull Optional<List<Payload.Slot>> contents(@NotNull String world, long position) {
        return Optional.ofNullable(contents.get(new Place(world, position)));
    }

    /**
     * Notes recorded items that had no room and were dropped.
     *
     * @param world    the world name
     * @param position the packed position of the container they belong to
     * @param items    the item entities, all of one change together: the list is copied to add to it
     */
    public void dropped(@NotNull String world, long position, @NotNull List<ContainerSwap.Dropped> items) {
        if (!items.isEmpty()) {
            drops.computeIfAbsent(new Place(world, position), place -> new CopyOnWriteArrayList<>()).addAll(items);
        }
    }

    /**
     * What the operation dropped at a position; an undo takes it away again.
     *
     * @param world    the world name
     * @param position the packed position
     * @return the item entities
     */
    public @NotNull List<ContainerSwap.Dropped> dropped(@NotNull String world, long position) {
        return drops.getOrDefault(new Place(world, position), List.of());
    }

    /**
     * Notes a container that was replaced, as it was: the operation's events do not tell of one that someone set there
     * after what is rolled back, nor of a chest that someone joined to it since.
     *
     * @param world     the world name
     * @param position  the packed position
     * @param container the container
     */
    public void container(@NotNull String world, long position, @NotNull Displaced container) {
        containers.put(new Place(world, position), container);
    }

    /**
     * The container an undo puts at a position instead of what the events say.
     *
     * @param world    the world name
     * @param position the packed position
     * @return the container, or empty when none was replaced there
     */
    public @NotNull Optional<Displaced> container(@NotNull String world, long position) {
        return Optional.ofNullable(containers.get(new Place(world, position)));
    }

    /**
     * A container that was replaced.
     *
     * @param state its block state
     * @param data  its name, lock and plugin data as an item's NBT, empty for none
     */
    public record Displaced(@NotNull String state, byte @NotNull [] data) {
    }

    private record Place(@NotNull String world, long position) {
    }
}
