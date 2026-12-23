package gg.moonrise.hawkeye.entity.storage;

import org.jetbrains.annotations.NotNull;

/** Whether the database holds every event captured before it was asked for. */
public sealed interface SaveResult {

    /** Every event is stored, and the database takes writes. */
    record Saved() implements SaveResult {
    }

    /**
     * Some events are not stored yet, or the database takes no writes.
     *
     * @param reason  what keeps them from being stored
     * @param waiting how many events wait, in memory and in the spool; 0 when only the test write failed
     */
    record Unsaved(@NotNull String reason, int waiting) implements SaveResult {
    }
}
