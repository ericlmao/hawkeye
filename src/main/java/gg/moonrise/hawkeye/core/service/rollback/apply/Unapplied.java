package gg.moonrise.hawkeye.core.service.rollback.apply;

import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * Events an operation left alone because the world no longer allowed the change. They keep their rolled-back
 * flag as it was, so the same operation picks them up again once the obstacle is gone.
 *
 * @param reason why
 * @param world  the world name
 * @param x      block x
 * @param y      block y
 * @param z      block z
 * @param what   the item, block or entity type meant
 * @param amount how many items did not move, 0 when it is not about items
 * @param events how many events were left
 */
public record Unapplied(@NotNull Reason reason, @NotNull String world, int x, int y, int z, @NotNull String what,
        int amount, int events) {

    /** Why a change was not made. */
    public enum Reason {
        /** The container has no room for the items. */
        NO_ROOM,
        /** The items to take out are no longer in the container. */
        ITEMS_GONE,
        /** The container, frame, stand or sign is not there any more. */
        BLOCK_GONE,
        /** The world is not loaded. */
        WORLD_NOT_LOADED,
        /** The entity to remove is in a region another thread owns. */
        OUT_OF_REACH,
        /** This server does not know the block, item or entity, or refused the change. */
        FAILED
    }

    /**
     * All events of a change.
     *
     * @param reason why
     * @param world  the world name
     * @param change the change
     * @return the events left alone
     */
    public static @NotNull Unapplied of(@NotNull Reason reason, @NotNull String world, @NotNull PlannedChange change) {
        String what = switch (change) {
            case PlannedChange.SetBlock set -> material(set.state());
            case PlannedChange.SetSignText text -> "minecraft:sign";
            case PlannedChange.AdjustItems items -> items.material();
            case PlannedChange.SpawnEntity spawn -> "entity";
            case PlannedChange.RemoveEntity remove -> "entity";
        };
        int amount = change instanceof PlannedChange.AdjustItems items ? Math.abs(items.delta()) : 0;
        return new Unapplied(reason, world, change.x(), change.y(), change.z(), what, amount, change.eventCount());
    }

    /**
     * The same obstacle for another number of events.
     *
     * @param count how many events were left
     * @return the events left alone
     */
    @NotNull Unapplied withEvents(int count) {
        return new Unapplied(reason, world, x, y, z, what, amount, count);
    }

    private static @NotNull String material(@NotNull String state) {
        int properties = state.indexOf('[');
        return properties < 0 ? state : state.substring(0, properties);
    }

    /**
     * What an operation left alone: how much, and the first places for a reply.
     *
     * @param events how many events in all
     * @param places how many changes in all
     * @param first  the first of them, at most {@link #SAMPLES}
     */
    public record Report(int events, int places, @NotNull List<Unapplied> first) {

        /** The most places a report lists. */
        public static final int SAMPLES = 5;

        /** Everything was applied. */
        public static final Report NONE = new Report(0, 0, List.of());

        /**
         * Copies the places.
         *
         * @param events how many events
         * @param places how many changes
         * @param first  the first of them
         */
        public Report {
            first = List.copyOf(first);
        }

        /**
         * Whether everything was applied.
         *
         * @return {@code true} when no event was left alone
         */
        public boolean isEmpty() {
            return places == 0;
        }
    }

    /** Counts what is left alone while an operation runs, from any thread. */
    static final class Collector {

        private final List<Unapplied> first = new ArrayList<>(Report.SAMPLES);
        private int events;
        private int places;

        /**
         * Adds one.
         *
         * @param unapplied what was left alone
         */
        synchronized void add(@NotNull Unapplied unapplied) {
            events += unapplied.events();
            places++;
            if (first.size() < Report.SAMPLES) {
                first.add(unapplied);
            }
        }

        /**
         * Adds changes that all met the same obstacle. Only the places the report still has room for are described:
         * there can be a million changes.
         *
         * @param reason  why
         * @param world   the world name
         * @param changes the changes, in the order they would have been made
         */
        void add(@NotNull Reason reason, @NotNull String world, @NotNull List<PlannedChange> changes) {
            int count = changes.stream().mapToInt(PlannedChange::eventCount).sum();
            synchronized (this) {
                events += count;
                places += changes.size();
                changes.stream().limit(Report.SAMPLES - first.size())
                        .forEach(change -> first.add(of(reason, world, change)));
            }
        }

        /**
         * What was added so far.
         *
         * @return the report
         */
        synchronized @NotNull Report report() {
            return new Report(events, places, first);
        }
    }
}
