package gg.moonrise.hawkeye.core.service.capture;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * An event whose payload the writer encodes when it takes the event from the queue ({@link DeferredPayload}).
 * Everything else, the capture stamp included, was fixed on the event's thread.
 *
 * @param stamp     the capture stamp
 * @param world     the world name
 * @param position  the packed block position
 * @param actor     who or what did it
 * @param action    what happened
 * @param subject   the subject value
 * @param secondary the other block state of a block change, or {@code null}
 * @param amount    the item count; items the payload left out are taken off it
 * @param payload   the payload's copies
 * @param items     the writer's item serializer
 */
record DeferredEvent(long stamp, @NotNull String world, long position, @NotNull Actor actor, @NotNull Action action,
        @NotNull String subject, @Nullable String secondary, int amount, @NotNull DeferredPayload payload,
        @NotNull ItemEncoder items) implements QueuedEvent {

    @Override
    public @NotNull PendingEvent resolve() {
        return with(payload.encoded(items));
    }

    @Override
    public int prepare() {
        if (payload.isEncoded()) {
            // By the other end of the transfer, which counted it.
            return 0;
        }
        byte[] data = payload.encoded(items);
        return data == null ? 0 : data.length;
    }

    @Override
    public boolean encoded() {
        return payload.isEncoded();
    }

    @Override
    public @NotNull PendingEvent resolveWithoutItems() {
        return with(payload.encodedWithoutItems());
    }

    private @NotNull PendingEvent with(byte @Nullable [] data) {
        return new PendingEvent(stamp, world, position, actor, action, subject, secondary,
                amount - payload.leftOut(), data);
    }
}
