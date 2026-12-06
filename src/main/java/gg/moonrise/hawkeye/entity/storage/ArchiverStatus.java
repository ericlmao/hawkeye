package gg.moonrise.hawkeye.entity.storage;

import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * How this server's archiver runs went since start (runs it held the lease for).
 *
 * @param lastRunMillis     when the last run ended, Unix milliseconds; 0 before the first
 * @param lastSuccessMillis when the last run that did not fail ended; 0 when none has
 * @param failedRuns        failed runs in a row up to the last one (0 when the last run succeeded)
 * @param lastFailure       the last failed run's error, or {@code null} when none failed since start
 */
public record ArchiverStatus(long lastRunMillis, long lastSuccessMillis, int failedRuns, @Nullable String lastFailure) {

    /** Before the first run. */
    public static final ArchiverStatus NONE = new ArchiverStatus(0, 0, 0, null);

    /**
     * The last failure's message.
     *
     * @return the message, empty when no run failed since start
     */
    public @NotNull Optional<String> failure() {
        return Optional.ofNullable(lastFailure);
    }

    /**
     * The status after a run.
     *
     * @param endMillis when it ended
     * @param failure   its error message, or {@code null} when it succeeded
     * @return the new status
     */
    public @NotNull ArchiverStatus after(long endMillis, @Nullable String failure) {
        return failure == null ? new ArchiverStatus(endMillis, endMillis, 0, lastFailure)
                : new ArchiverStatus(endMillis, lastSuccessMillis, failedRuns + 1, failure);
    }
}
