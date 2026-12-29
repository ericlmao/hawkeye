package gg.moonrise.hawkeye.entity.job;

import org.jetbrains.annotations.Nullable;

/**
 * How a job on another server ended.
 *
 * @param id     the job
 * @param result its encoded {@link JobResult}, or {@code null} when none was stored
 */
public record EndedJob(long id, @Nullable String result) {
}
