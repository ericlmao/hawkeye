package gg.moonrise.hawkeye.core.queue.event;

/** How one pass of the {@link EventWriter}'s loop ended. */
enum Pass {
    /** Everything ready was written. */
    DONE,
    /** The home database is not ready yet (connecting, failed, incompatible). */
    NOT_READY,
    /** Reading the floor or writing failed; back off. */
    FAILED,
    /** The database has not answered yet; nothing else can be asked. */
    UNANSWERED,
    /** The writer is being stopped. */
    STOPPED
}
