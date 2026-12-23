package gg.moonrise.hawkeye.entity.storage;

import org.jetbrains.annotations.NotNull;

/**
 * Why captured events cannot be saved at the moment (a full disk, a locked database).
 *
 * @param reason      the last error, as the database gave it
 * @param sinceMillis when saving began to fail, Unix milliseconds
 */
public record SaveFailure(@NotNull String reason, long sinceMillis) {
}
