package gg.moonrise.hawkeye.entity.event;

import org.jetbrains.annotations.NotNull;

/**
 * Two events that are true only together, as one entry of the event queue: the two ends of a transfer. Both are queued
 * or neither is, and no other event comes between them.
 *
 * @param first  the one that comes first (what left the source)
 * @param second the one right behind it (what reached the destination)
 */
public record QueuedPair(@NotNull QueuedEvent first, @NotNull QueuedEvent second) implements Queued {

    /** What a pair counts for in the queue. */
    public static final int EVENTS = 2;
}
