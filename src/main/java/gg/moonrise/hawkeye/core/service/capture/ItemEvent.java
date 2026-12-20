package gg.moonrise.hawkeye.core.service.capture;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedEvent;
import org.jetbrains.annotations.NotNull;

/**
 * An item event whose payload the writer encodes when it takes the event from the queue ({@link ItemCopy}).
 * Everything else, the capture stamp included, was fixed on the event's thread.
 *
 * @param stamp    the capture stamp
 * @param world    the world name
 * @param position the packed block position
 * @param actor    who or what moved the item
 * @param action   an item, container or virtual container action
 * @param subject  the item's material key
 * @param amount   how many moved
 * @param item     the copy whose payload is encoded later
 */
record ItemEvent(long stamp, @NotNull String world, long position, @NotNull Actor actor, @NotNull Action action,
        @NotNull String subject, int amount, @NotNull ItemCopy item) implements QueuedEvent {

    @Override
    public @NotNull PendingEvent resolve() {
        return new PendingEvent(stamp, world, position, actor, action, subject, null, amount, item.encoded());
    }
}
