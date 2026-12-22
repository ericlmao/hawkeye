package gg.moonrise.hawkeye.core.service.rollback.plan;

import gg.moonrise.hawkeye.core.service.rollback.RollbackMode;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Which container each item event of a position belongs to. A barrel that was broken and replaced is two
 * containers: a rollback puts the first one back with the contents recorded when it broke, so what was put
 * into the second one must come out of the second one, not out of those contents.
 *
 * <p>A position's block events divide its history. A container goes when a block event replaces it by
 * something that holds no items, or records contents of its own; a new one starts when a block event leaves a
 * block that holds items. A change from one container to another without recorded contents (weathered copper)
 * keeps the container and what is in it.
 *
 * <p>An item event at a time no container is known to stand there belongs to the container that went last,
 * when that one's contents are unknown (imported history writes the contents of a broken container as
 * withdrawals next to the break), else to a new container whose placement the query does not cover.
 *
 * @param current  item events of the container that stands there now and will be replaced
 * @param leaving  what that container held when it was placed (rollback) or broken (restore): it goes with it
 * @param between  item events of containers that came and went in between, placed with contents by one of the block
 *                 events: nothing of them is left to change
 * @param strays   item events of the other containers in between, one list each: what was stolen from them, or through
 *                 them from the chest beside, still has to go back
 * @param result   item events of the container the operation puts there (or keeps there)
 * @param arriving what that container held when it was broken (rollback) or placed (restore)
 */
record ContainerHistory(@NotNull List<StoredEvent> current, @NotNull List<Payload.Slot> leaving,
        @NotNull List<StoredEvent> between, @NotNull List<List<StoredEvent>> strays,
        @NotNull List<StoredEvent> result,
        @NotNull List<Payload.Slot> arriving) {

    /**
     * Divides a position's item events.
     *
     * @param mode       rollback or restore
     * @param blocks     its block changes, oldest first, sign edits left out
     * @param items      its item events, oldest first
     * @param itemBlocks which states hold items
     * @return the parts
     */
    static @NotNull ContainerHistory of(@NotNull RollbackMode mode, @NotNull List<BlockStep> blocks,
            @NotNull List<StoredEvent> items, @NotNull ItemBlocks itemBlocks) {
        List<Step> steps = blocks.stream().map(block -> new Step(block, itemBlocks.holdsItems(block.before()),
                itemBlocks.holdsItems(block.after()))).toList();
        if (steps.stream().noneMatch(step -> step.held || step.holds)) {
            // No container block is involved: the items are an entity's (a frame, a stand, a chest minecart).
            return new ContainerHistory(List.of(), List.of(), List.of(), List.of(), items, List.of());
        }
        Walk walk = new Walk(steps.getFirst().held);
        int next = 0;
        for (StoredEvent item : items) {
            while (next < steps.size() && steps.get(next).block.id() < item.id()) {
                walk.block(steps.get(next++));
            }
            walk.item(item);
        }
        while (next < steps.size()) {
            walk.block(steps.get(next++));
        }
        return walk.divide(mode);
    }

    /**
     * One block change of a position.
     *
     * @param id       the event id
     * @param before   the state before it
     * @param after    the state after it
     * @param broken   the contents recorded for the block it removed, empty when none are known
     * @param placed   the contents recorded for the block it placed, empty when none are known
     */
    record BlockStep(long id, @NotNull String before, @NotNull String after, @NotNull List<Payload.Slot> broken,
            @NotNull List<Payload.Slot> placed) {
    }

    /** A block change, with whether its states hold items. */
    private record Step(@NotNull BlockStep block, boolean held, boolean holds) {

        /** Whether one container ends or starts here rather than changing its block. */
        private boolean divides() {
            return held != holds || (held && !(block.broken().isEmpty() && block.placed().isEmpty()));
        }
    }

    /** One container that stood at the position. */
    private static final class Lifetime {

        private final List<StoredEvent> items = new ArrayList<>();
        /** Whether its placement is among the block events. */
        private boolean placedHere;
        private List<Payload.Slot> placedWith = List.of();
        private List<Payload.Slot> brokenWith = List.of();

        /** Whether someone else's container was broken with things in it: they go back with the first one's. */
        private boolean robbed() {
            return !placedHere && !brokenWith.isEmpty();
        }
    }

    /** Walks the history oldest first and collects the containers. */
    private static final class Walk {

        private final List<Lifetime> all = new ArrayList<>();
        private final @Nullable Lifetime first;
        private @Nullable Lifetime standing;
        private @Nullable Lifetime gone;

        private Walk(boolean containerFirst) {
            first = containerFirst ? start(List.of()) : null;
        }

        private @NotNull Lifetime start(@NotNull List<Payload.Slot> placedWith) {
            Lifetime lifetime = new Lifetime();
            lifetime.placedWith = placedWith;
            all.add(lifetime);
            standing = lifetime;
            return lifetime;
        }

        private void block(@NotNull Step step) {
            if (!step.divides()) {
                return;
            }
            if (step.held) {
                gone = standing != null ? standing : start(List.of());
                gone.brokenWith = step.block.broken();
                standing = null;
            }
            if (step.holds) {
                start(step.block.placed()).placedHere = true;
            }
        }

        private void item(@NotNull StoredEvent item) {
            Lifetime owner = standing;
            if (owner == null) {
                owner = gone != null && gone.brokenWith.isEmpty() ? gone : start(List.of());
            }
            owner.items.add(item);
        }

        private @NotNull ContainerHistory divide(@NotNull RollbackMode mode) {
            boolean rollback = mode == RollbackMode.ROLLBACK;
            Lifetime from = rollback ? standing : first;
            Lifetime to = rollback ? first : standing;
            List<Lifetime> others = all.stream().filter(lifetime -> lifetime != from && lifetime != to).toList();
            List<Lifetime> robbed = others.stream().filter(Lifetime::robbed).toList();
            // A container that stays where it is has neither come nor gone; what others lost goes into it all the same.
            List<StoredEvent> current = from == null || from == to ? new ArrayList<>() : new ArrayList<>(from.items);
            List<Payload.Slot> leaving = from == null || from == to ? new ArrayList<>()
                    : new ArrayList<>(rollback ? from.placedWith : from.brokenWith);
            List<StoredEvent> result = to == null ? new ArrayList<>() : new ArrayList<>(to.items);
            List<Payload.Slot> arriving = to == null || from == to ? new ArrayList<>()
                    : new ArrayList<>(rollback ? to.brokenWith : to.placedWith);
            robbed.forEach(lifetime -> {
                (rollback ? result : current).addAll(lifetime.items);
                (rollback ? arriving : leaving).addAll(lifetime.brokenWith);
            });
            return new ContainerHistory(current, leaving,
                    others.stream().filter(lifetime -> !lifetime.placedWith.isEmpty())
                            .flatMap(lifetime -> lifetime.items.stream()).toList(),
                    others.stream().filter(lifetime -> lifetime.placedWith.isEmpty() && !lifetime.robbed())
                            .map(lifetime -> lifetime.items).filter(events -> !events.isEmpty()).toList(),
                    result, arriving);
        }
    }
}
