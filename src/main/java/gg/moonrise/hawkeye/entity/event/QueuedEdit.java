package gg.moonrise.hawkeye.entity.event;

import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * The events of many blocks an edit sets at once, as one entry of the event queue. The edit only copies what it
 * needs, on whatever thread it runs; the events are made on the writer's thread, a part at a time.
 */
public non-sealed interface QueuedEdit extends Queued {

    /**
     * How many blocks it changes: what it counts for in the queue.
     *
     * @return the number, always the same
     */
    int blocks();

    /**
     * How many of them are in the parts not taken yet.
     *
     * @return the number
     */
    int left();

    /**
     * Adds the events of its next part, some thousands at most, oldest first. Called on the writer's thread. It
     * never throws: a block that cannot be recorded is left out.
     *
     * @param events where to add them
     * @return {@code false} when that was the last part
     */
    boolean take(@NotNull List<PendingEvent> events);
}
