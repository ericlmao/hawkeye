package gg.moonrise.hawkeye.entity.storage;

import org.jetbrains.annotations.NotNull;

/**
 * Where the next batch of a purge goes on. A purge walks the archive by first event id and segment id, so it does not
 * look at the segments it keeps again in every batch. Segments can come in behind it meanwhile (late events, a segment
 * something else replaced), so it walks from the start again until a whole walk found nothing to delete.
 *
 * @param firstId the first event id of the last segment looked at
 * @param segment that segment's id, 0 at the start of a walk
 * @param changed whether this walk found something to delete
 * @param done    whether the purge is complete: a whole walk found nothing
 */
public record PurgeCursor(long firstId, long segment, boolean changed, boolean done) {

    /** The start of a walk. */
    public static final PurgeCursor START = new PurgeCursor(0, 0, false, false);

    /**
     * Whether this is the start of a walk.
     *
     * @return {@code true} before the first segment
     */
    public boolean atStart() {
        return segment == 0;
    }

    /**
     * This place in a walk that may have found something.
     *
     * @param found whether something was found since
     * @return the cursor
     */
    public @NotNull PurgeCursor found(boolean found) {
        return new PurgeCursor(firstId, segment, changed || found, done);
    }

    /**
     * What follows once no segment is left in this walk: the end of the purge, or another walk.
     *
     * @return the cursor
     */
    public @NotNull PurgeCursor end() {
        return changed ? START : new PurgeCursor(firstId, segment, false, true);
    }
}
