package gg.moonrise.hawkeye.core.service.rollback;

import org.jetbrains.annotations.NotNull;

/**
 * Hears how an operation goes while it runs; the final result is the returned
 * {@link RollbackOutcome}. The command implements it to tell the sender, a network job handler to
 * report to the issuing server. Calls arrive on Hawkeye's own or a region thread: hop to the right
 * thread before touching Bukkit state.
 */
public interface RollbackListener {

    /** Hears nothing. */
    RollbackListener NONE = new RollbackListener() {
    };

    /**
     * Another rollback or restore is running; this one starts once it is over.
     *
     * @param mode the mode
     */
    default void waiting(@NotNull RollbackMode mode) {
    }

    /**
     * Another operation dealt with part of what a preview showed, or of what an undo is about to reverse, so only
     * the rest is done.
     *
     * @param mode   the mode
     * @param events how many events are left out
     */
    default void outdated(@NotNull RollbackMode mode, int events) {
    }

    /**
     * The matching events were counted and the operation starts.
     *
     * @param mode   the mode
     * @param events how many events it reads
     */
    default void started(@NotNull RollbackMode mode, long events) {
    }

    /**
     * Some chunks are done; called at most every few seconds.
     *
     * @param mode  the mode
     * @param done  chunks done
     * @param total chunks in the plan
     */
    default void progress(@NotNull RollbackMode mode, int done, int total) {
    }

    /**
     * A preview was not applied in time and the real blocks were sent back.
     *
     * @param mode the previewed mode
     */
    default void previewExpired(@NotNull RollbackMode mode) {
    }
}
