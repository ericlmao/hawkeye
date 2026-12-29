package gg.moonrise.hawkeye.entity.storage;

import org.jetbrains.annotations.NotNull;

/**
 * Where the next batch of a purge goes on. A purge of some worlds walks the hot events by id, and every purge walks the
 * archive by first event id and segment id, so it does not look at what it keeps again in every batch. Events and
 * segments can come in behind it meanwhile (late events, a segment something else replaced), so it walks from the start
 * again until a whole walk found nothing to delete.
 *
 * @param hotId     the first hot event id not looked at yet
 * @param firstId   the first event id of the last segment looked at
 * @param segment   that segment's id, 0 at the start of a walk
 * @param deleted   whether this walk deleted something, or saw a full batch of hot events that is deleted by now
 * @param missed    whether something else changed a segment of this walk before its events could be deleted
 * @param fruitless how many whole walks in a row missed segments and deleted nothing
 * @param done      whether the purge is complete: a whole walk found nothing
 */
public record PurgeCursor(long hotId, long firstId, long segment, boolean deleted, boolean missed, int fruitless,
        boolean done) {

    /** The start of a purge. */
    public static final PurgeCursor START = new PurgeCursor(0, 0, 0, false, false, 0, false);

    /**
     * Whether this is the start of a walk.
     *
     * @return {@code true} before the first segment
     */
    public boolean atStart() {
        return segment == 0;
    }

    /**
     * This walk after some more hot events.
     *
     * @param hotId the first hot event id not looked at yet
     * @return the cursor
     */
    public @NotNull PurgeCursor fromHot(long hotId) {
        return new PurgeCursor(hotId, firstId, segment, deleted, missed, fruitless, done);
    }

    /**
     * This walk after one more segment.
     *
     * @param firstId the segment's first event id
     * @param segment its id
     * @return the cursor
     */
    public @NotNull PurgeCursor after(long firstId, long segment) {
        return new PurgeCursor(hotId, firstId, segment, deleted, missed, fruitless, done);
    }

    /**
     * This place in a walk that may have deleted or missed something.
     *
     * @param deleted whether something was deleted since
     * @param missed  whether a segment was missed since
     * @return the cursor
     */
    public @NotNull PurgeCursor found(boolean deleted, boolean missed) {
        return new PurgeCursor(hotId, firstId, segment, this.deleted || deleted, this.missed || missed, fruitless,
                done);
    }

    /**
     * What follows once no segment is left in this walk: the end of the purge, or another walk.
     *
     * @return the cursor
     */
    public @NotNull PurgeCursor end() {
        if (deleted) {
            return START;
        }
        return missed ? new PurgeCursor(0, 0, 0, false, false, fruitless + 1, false)
                : new PurgeCursor(hotId, firstId, segment, false, false, 0, true);
    }
}
