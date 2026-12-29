package gg.moonrise.hawkeye.core.service.rollback.plan;

import gg.moonrise.hawkeye.core.service.rollback.RollbackMode;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * <p>An item event at a time no container is known to stand there belongs to a new container whose placement the query
 * does not cover; only a withdrawal within a second of the last break belongs to the container that broke when that
 * one's contents are unknown (imported history writes the contents of a broken container as such withdrawals).
 *
 * @param current  item events of the container that stands there now and will be replaced
 * @param leaving  what that container held when it was placed (rollback) or broken (restore): it goes with it. A
 *                 restore also takes out what a rollback had put into it, see {@code arriving}
 * @param present  when what is in the container there now was put there: for a rollback after the last block change,
 *                 whoever placed it
 * @param between  item events of containers that came and went in between with what they were placed with, where no
 *                 container stood first that could take anything in: nothing of them is left to change
 * @param strays   item events of the other containers in between where none stood first, one list each: what was
 *                 stolen from them, or through them from the chest beside, still has to go back
 * @param result   item events of the container the operation puts there (or keeps there)
 * @param arriving what that container held when it was broken (rollback) or placed (restore), then what a rollback
 *                 also puts into it: what other people had in the containers broken there later
 */
record ContainerHistory(@NotNull List<StoredEvent> current, @NotNull List<Held> leaving,
        ContainerSwap.@NotNull Span present, @NotNull List<StoredEvent> between,
        @NotNull List<List<StoredEvent>> strays, @NotNull List<StoredEvent> result, @NotNull List<Held> arriving) {

    /**
     * What a container held.
     *
     * @param slots   the recorded contents
     * @param span    when it stood there
     * @param items   its item events, empty when they are among {@link #result} or {@link #current}
     * @param brought what it was placed with, which was never anyone else's
     */
    record Held(@NotNull List<Payload.Slot> slots, ContainerSwap.@NotNull Span span,
            @NotNull List<StoredEvent> items, @NotNull List<Payload.Slot> brought) {
    }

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
            return new ContainerHistory(List.of(), List.of(), ContainerSwap.Span.ALWAYS, List.of(), List.of(), items,
                    List.of());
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
        /** The type of block it was when it broke. */
        private String brokenAs = "";
        /** The block events it came and went with, as far as they are known. */
        private long since = Long.MIN_VALUE;
        private long until = Long.MAX_VALUE;

        private ContainerSwap.@NotNull Span span() {
            return new ContainerSwap.Span(since, until);
        }

        /** Whether someone else's container was broken with things in it. */
        private boolean robbed() {
            return !placedHere && !brokenWith.isEmpty();
        }

        /** Whether it is known what it held at some time, so that the others' part of it can be told. */
        private boolean recorded() {
            return !brokenWith.isEmpty() || !placedWith.isEmpty();
        }

        /** Whether what others had in it goes back: into the first container, or as it was someone else's. */
        private boolean returns(boolean intoContainer) {
            return intoContainer || recorded() && !placedHere;
        }
    }

    /** What a container was and held when it broke. */
    private record Broken(@NotNull String type, @NotNull List<Payload.Slot> contents) {
    }

    /** Walks the history oldest first and collects the containers. */
    private static final class Walk {

        private final List<Lifetime> all = new ArrayList<>();
        /** The first container that broke with these contents. */
        private final Map<Broken, Lifetime> byContents = new HashMap<>();
        private final @Nullable Lifetime first;
        private @Nullable Lifetime standing;
        private @Nullable Lifetime gone;
        private long last = Long.MIN_VALUE;

        private Walk(boolean containerFirst) {
            first = containerFirst ? start(List.of()) : null;
        }

        private @NotNull Lifetime start(@NotNull List<Payload.Slot> placedWith) {
            Lifetime lifetime = new Lifetime();
            lifetime.placedWith = placedWith;
            lifetime.since = last;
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
                gone.brokenAs = step.block.before().split("\\[", 2)[0];
                gone.until = step.block.id();
                standing = null;
                forgetTwin(gone);
            }
            last = step.block.id();
            if (step.holds) {
                start(step.block.placed()).placedHere = true;
            }
        }

        /**
         * A container that breaks with exactly what an earlier one of its type held, without having been placed, is
         * that one: a rollback had put it back, which leaves no event, and its contents exist once.
         */
        private void forgetTwin(@NotNull Lifetime broken) {
            if (broken.brokenWith.isEmpty()) {
                return;
            }
            // Looked up rather than searched for: the containers of one place can be very many.
            Lifetime earlier = byContents.putIfAbsent(new Broken(broken.brokenAs, broken.brokenWith), broken);
            if (earlier != null && broken.robbed()) {
                earlier.items.addAll(broken.items);
                earlier.until = broken.until;
                // The one that just broke is always the newest.
                all.removeLast();
            }
        }

        private void item(@NotNull StoredEvent item) {
            Lifetime owner = standing;
            if (owner == null) {
                owner = gone != null && spilled(gone, item) ? gone : start(List.of());
            }
            owner.items.add(item);
        }

        private static boolean spilled(@NotNull Lifetime broken, @NotNull StoredEvent item) {
            return item.action() == Action.CONTAINER_WITHDRAW && broken.brokenWith.isEmpty()
                    && EventIds.slot(item.id()) - EventIds.slot(broken.until) <= 1;
        }

        private @NotNull ContainerHistory divide(@NotNull RollbackMode mode) {
            boolean rollback = mode == RollbackMode.ROLLBACK;
            Lifetime from = rollback ? standing : first;
            Lifetime to = rollback ? first : standing;
            List<Lifetime> others = all.stream().filter(lifetime -> lifetime != from && lifetime != to).toList();
            // A container that stays where it is has neither come nor gone; what others lost goes into it all the same.
            List<StoredEvent> current = from == null || from == to ? List.of() : from.items;
            List<Held> leaving = new ArrayList<>();
            List<Held> arriving = new ArrayList<>();
            if (from != to) {
                hold(leaving, from, rollback);
                hold(arriving, to, !rollback);
            }
            // A restore finds what an earlier rollback put together from all of them.
            List<Held> together = rollback ? arriving : leaving;
            List<Lifetime> lost = new ArrayList<>();
            for (Lifetime lifetime : others) {
                if (!lifetime.returns(first != null)) {
                    lost.add(lifetime);
                } else if (lifetime.recorded() || !lifetime.items.isEmpty()) {
                    together.add(new Held(lifetime.brokenWith, lifetime.span(), lifetime.items, lifetime.placedWith));
                }
            }
            return new ContainerHistory(current, leaving,
                    rollback ? new ContainerSwap.Span(last, Long.MAX_VALUE) : ContainerSwap.Span.ALWAYS,
                    lost.stream().filter(lifetime -> !lifetime.placedWith.isEmpty())
                            .flatMap(lifetime -> lifetime.items.stream()).toList(),
                    lost.stream().filter(lifetime -> lifetime.placedWith.isEmpty() && !lifetime.items.isEmpty())
                            .map(lifetime -> lifetime.items).toList(),
                    to == null ? List.of() : to.items, arriving);
        }

        /** Adds the recorded contents of the container that goes or comes. */
        private static void hold(@NotNull List<Held> contents, @Nullable Lifetime lifetime, boolean placed) {
            if (lifetime != null && !(placed ? lifetime.placedWith : lifetime.brokenWith).isEmpty()) {
                contents.add(new Held(placed ? lifetime.placedWith : lifetime.brokenWith, lifetime.span(), List.of(),
                        List.of()));
            }
        }
    }
}
