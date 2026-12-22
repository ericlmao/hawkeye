package gg.moonrise.hawkeye.core.service.rollback.plan;

import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.util.List;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/**
 * What moves with the containers when a {@link PlannedChange.SetBlock} puts one block in the place of another.
 *
 * @param arriving what the containers held that come back, the one put there first
 * @param leaving  what the container that goes held when it was broken or placed: it leaves with it instead of moving
 *                 on into the one set here
 * @param present  when whatever else is in the container that goes was put there, as far as that is known
 * @param goes     whether a container goes for good, for something that holds no items
 * @param dropped  what the operation this one undoes dropped here because nothing could hold it: it goes, too
 */
public record ContainerSwap(@NotNull List<Returned> arriving, @NotNull List<Returned> leaving,
        @NotNull Span present, boolean goes, @NotNull List<Dropped> dropped) {

    /** No container on either side. */
    public static final ContainerSwap NONE = new ContainerSwap(List.of(), List.of(), Span.ALWAYS, false,
            List.of());

    /**
     * Copies the lists.
     *
     * @param arriving what comes back
     * @param leaving  what goes
     * @param present  when the rest was put in
     * @param goes     whether a container goes for good
     * @param dropped  what lies on the ground
     */
    public ContainerSwap {
        arriving = List.copyOf(arriving);
        leaving = List.copyOf(leaving);
        dropped = List.copyOf(dropped);
    }

    /**
     * Recorded items a rollback dropped.
     *
     * @param entity the item entity
     * @param amount how many of them: items of others can have merged with it since
     */
    public record Dropped(@NotNull UUID entity, int amount) {
    }

    /**
     * The recorded contents of a container that is not there any more.
     *
     * @param slots   the contents
     * @param span    when that container stood there: only what moved in that time can be among the contents
     * @param changes what moved in it, as a rollback reverses it: in these contents and nowhere else, for a restore
     *                takes out just what a rollback put in; empty when the container itself comes back or goes, in
     *                which the changes are made
     * @param brought what it was placed with, to be left out of the contents
     */
    public record Returned(@NotNull List<Payload.Slot> slots, @NotNull Span span,
            @NotNull List<PlannedChange.AdjustItems> changes, @NotNull List<Payload.Slot> brought) {

        /**
         * Copies the lists.
         *
         * @param slots   the contents
         * @param span    when the container stood there
         * @param changes what moved in it
         * @param brought what it was placed with
         */
        public Returned {
            slots = List.copyOf(slots);
            changes = List.copyOf(changes);
            brought = List.copyOf(brought);
        }
    }

    /**
     * The time between two events.
     *
     * @param after  the id of the event it starts with
     * @param before the id of the event it ends with
     */
    public record Span(long after, long before) {

        /** From the first event to the last. */
        public static final Span ALWAYS = new Span(Long.MIN_VALUE, Long.MAX_VALUE);

        /**
         * Whether an event lies in it.
         *
         * @param event the event id
         * @return {@code true} when it does
         */
        public boolean contains(long event) {
            return after < event && event < before;
        }

        /**
         * Whether an event at another position, the other half of a double chest, lies in it. Within one second the
         * ids of two positions follow their place instead of time, so an event of the same second as either end does
         * not count.
         *
         * @param event the event id
         * @return {@code true} when it does for sure
         */
        public boolean containsElsewhere(long event) {
            long second = EventIds.slot(event);
            return (after == ALWAYS.after || EventIds.slot(after) < second)
                    && (before == ALWAYS.before || second < EventIds.slot(before));
        }

        /**
         * Whether an event at another position lies outside it for sure.
         *
         * @param event the event id
         * @return {@code true} when it does, {@code false} also for the seconds nobody can tell
         */
        public boolean excludesElsewhere(long event) {
            long second = EventIds.slot(event);
            return after != ALWAYS.after && second < EventIds.slot(after)
                    || before != ALWAYS.before && EventIds.slot(before) < second;
        }
    }
}
