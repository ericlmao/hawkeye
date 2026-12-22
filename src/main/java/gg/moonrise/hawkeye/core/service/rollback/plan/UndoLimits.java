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
    private final Map<Place, String> containers = new ConcurrentHashMap<>();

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
     * Notes a container that was replaced. The operation's events may not tell of it: someone can have set it there
     * after what is rolled back.
     *
     * @param world    the world name
     * @param position the packed position
     * @param state    its block state
     */
    public void container(@NotNull String world, long position, @NotNull String state) {
        containers.put(new Place(world, position), state);
    }

    /**
     * The container an undo leaves at a position where the events have none, with what is in it.
     *
     * @param world    the world name
     * @param position the packed position
     * @return its block state, or empty when there was none
     */
    public @NotNull Optional<String> container(@NotNull String world, long position) {
        return Optional.ofNullable(containers.get(new Place(world, position)));
    }

    private record Place(@NotNull String world, long position) {
    }
}
