package gg.moonrise.hawkeye.entity.storage;

import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A snapshot of the writer's counters for {@code /hawkeye status}.
 *
 * @param queued          events waiting
 * @param unsaved         events waiting, with those in spool files
 * @param onDisk          events waiting in spool files
 * @param written         events written since start
 * @param batches         batches written since start
 * @param dropped         events dropped because the queue was full
 * @param spooled         events spooled to disk since start
 * @param failures        failed batch attempts since start
 * @param lastFlushMillis how long the last batch took
 * @param saveFailure     why events cannot be saved now, or {@code null} while they can
 */
public record WriterStats(
        int queued,
        int unsaved,
        int onDisk,
        long written,
        long batches,
        long dropped,
        long spooled,
        long failures,
        long lastFlushMillis,
        @Nullable SaveFailure saveFailure) {

    /**
     * Why events cannot be saved now.
     *
     * @return the failure, empty while saving works
     */
    public @NotNull Optional<SaveFailure> failure() {
        return Optional.ofNullable(saveFailure);
    }
}
