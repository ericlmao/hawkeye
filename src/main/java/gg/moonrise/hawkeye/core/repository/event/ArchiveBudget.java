package gg.moonrise.hawkeye.core.repository.event;

import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * The payload bytes one archiving pass may read ({@link EventRepository#oldestForArchive}). The first row always
 * fits, whatever its size: a pass that takes nothing would find the same row again for ever. Not thread-safe.
 */
@RequiredArgsConstructor
final class ArchiveBudget {

    private final long bytes;
    private long taken;
    private boolean started;
    private boolean exceeded;

    /**
     * Takes the next row, unless it goes past the budget.
     *
     * @param size the row's payload bytes
     * @return {@code false} when there is no room for it
     */
    boolean take(long size) {
        if (started && taken + size > bytes) {
            exceeded = true;
            return false;
        }
        started = true;
        taken += size;
        return true;
    }

    /**
     * Whether a row was refused.
     *
     * @return {@code true} once {@link #take} returned {@code false}
     */
    boolean exceeded() {
        return exceeded;
    }

    /**
     * Whether the rows taken are as much as one pass may read.
     *
     * @return {@code true} when a row was refused or no byte is left
     */
    boolean spent() {
        return exceeded || taken >= bytes;
    }

    /**
     * A budget with as much left, to try rows on.
     *
     * @return the copy
     */
    @NotNull ArchiveBudget copy() {
        ArchiveBudget copy = new ArchiveBudget(bytes);
        copy.taken = taken;
        copy.started = started;
        copy.exceeded = exceeded;
        return copy;
    }
}
