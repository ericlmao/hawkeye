package gg.moonrise.hawkeye.entity.disk;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jetbrains.annotations.NotNull;

/**
 * How full the disk (file system) that holds the home database is.
 *
 * @param place      what was measured, as staff read it: the SQLite file, the mount point or folder on the database
 *                   host, or {@code storage.disk-query}
 * @param totalBytes the size of the file system
 * @param usedBytes  the bytes in use
 * @param freeBytes  the bytes the database can still take; less than the rest when the system keeps a reserve
 */
public record DiskSpace(@NotNull String place, long totalBytes, long usedBytes, long freeBytes) {

    /**
     * The used share as {@code df} counts it: a reserve only the system may use is not free space.
     *
     * @return 0 to 100
     */
    public double percentUsed() {
        long reachable = usedBytes + freeBytes;
        return reachable <= 0 ? 100 : 100.0 * usedBytes / reachable;
    }

    /**
     * {@link #percentUsed()} with one decimal, rounded down, so it never shows a limit that is not reached yet.
     *
     * @return e.g. {@code 89.9}
     */
    public @NotNull String percentText() {
        return BigDecimal.valueOf(percentUsed()).setScale(1, RoundingMode.DOWN).toPlainString();
    }
}
