package gg.moonrise.hawkeye.core.queue.event;

/** How the attempt of the {@link EventWriter} to store a spool file ended. */
enum Replay {
    STORED,
    /** It was damaged, missing or had no event to store, and is no longer waited for. The database was not asked. */
    GONE,
    FAILED,
    /** No file is to be tried now. */
    NONE
}
