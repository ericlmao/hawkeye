package gg.moonrise.hawkeye.core.queue.event;

import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;

/**
 * Tells the console that the full queue drops events: once when it begins, and how many it were once none was dropped
 * for a while. A queue at its limit drops some and takes some many times a second, which is one line, not many.
 *
 * <p>Used by the writer thread only: the threads of the game just count what they drop.
 */
@Slf4j
final class DropNotice {

    /** How long nothing must have been dropped before it counts as over. */
    static final long QUIET_NANOS = TimeUnit.SECONDS.toNanos(30);

    /** How many were dropped before this time, or in all while none are. */
    private long before;
    private long last;
    private long lastNanos;

    /**
     * Looks at the count.
     *
     * @param dropped how many events were dropped since the start
     * @param now     the time, in {@link System#nanoTime()}
     */
    void look(long dropped, long now) {
        if (dropped != last) {
            if (last == before) {
                log.warn("The write queue is full (writer.queue-capacity). New events are not logged until the database"
                        + " catches up");
            }
            last = dropped;
            lastNanos = now;
        } else if (now - lastNanos >= QUIET_NANOS) {
            over();
        }
    }

    /** Says how many events were dropped, if some were since the last time. */
    void over() {
        if (last != before) {
            log.warn("{} event(s) were not logged because the write queue was full", last - before);
            before = last;
        }
    }
}
