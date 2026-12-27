package gg.moonrise.hawkeye.entity.event;

import org.jetbrains.annotations.NotNull;

/**
 * What capture hands to the event queue: a {@link PendingEvent} ready to write, or an event whose payload is
 * encoded only when the writer takes it, so that work (an item's NBT) leaves the game thread.
 */
public non-sealed interface QueuedEvent extends Queued {

    /**
     * The event to write. Called on the writer's thread when it takes the event from the queue; it never
     * throws: a payload that cannot be encoded is left out.
     *
     * @return the event
     */
    @NotNull PendingEvent resolve();

    /**
     * Does the payload work {@link #resolve} would do, ahead of it, on any thread: on events the writer cannot write
     * yet (the database is down), so they wait as bytes, not as item copies, and on those it takes next while it is
     * behind.
     *
     * @return how many bytes it encoded, 0 when nothing was left to do
     */
    default int prepare() {
        return 0;
    }

    /**
     * Whether {@link #resolve} has no item left to serialize.
     *
     * @return {@code true} for a ready event, a payload without items or one already encoded
     */
    default boolean encoded() {
        return true;
    }

    /**
     * The event as {@link #resolve} gives it, with the items of a payload not encoded yet left out instead of
     * serialized (as when they cannot be): the shutdown spool's last resort once its time is up. Never throws.
     *
     * @return the event
     */
    default @NotNull PendingEvent resolveWithoutItems() {
        return resolve();
    }
}
