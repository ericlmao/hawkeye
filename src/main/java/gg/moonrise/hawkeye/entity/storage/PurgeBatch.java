package gg.moonrise.hawkeye.entity.storage;

import org.jetbrains.annotations.NotNull;

/**
 * What one batch of a purge did.
 *
 * @param deleted the events it deleted; 0 does not mean that the purge is complete ({@link PurgeCursor#done})
 * @param next    where the next batch goes on
 */
public record PurgeBatch(int deleted, @NotNull PurgeCursor next) {
}
