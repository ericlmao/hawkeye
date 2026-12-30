package gg.moonrise.hawkeye.core.queue.event;

/** How the attempt of the {@link EventWriter} to store a spool file ended. */
enum Replay {
    STORED,
    /** It was damaged or missing and is no longer waited for. This says nothing about the database. */
    GONE,
    FAILED,
    /** No file is to be tried now. */
    NONE
}
