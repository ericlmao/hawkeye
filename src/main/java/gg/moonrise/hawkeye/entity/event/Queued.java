package gg.moonrise.hawkeye.entity.event;

/** What waits in the event queue: one event, two that belong together, or all an edit does to a piece of the world. */
public sealed interface Queued permits QueuedEvent, QueuedPair, QueuedEdit {
}
