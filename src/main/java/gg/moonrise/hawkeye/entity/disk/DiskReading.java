package gg.moonrise.hawkeye.entity.disk;

import org.jetbrains.annotations.NotNull;

/** One look at the disk of the home database. */
public sealed interface DiskReading {

    /**
     * The disk was measured.
     *
     * @param space how full it is
     */
    record Measured(@NotNull DiskSpace space) implements DiskReading {
    }

    /**
     * The database does not tell how full its disk is until somebody changes something (a plugin, a privilege,
     * {@code storage.disk-query}).
     *
     * @param reason what is missing
     */
    record Unavailable(@NotNull String reason) implements DiskReading {
    }

    /**
     * This attempt failed (the database is down, say); the next may work.
     *
     * @param reason what went wrong
     */
    record Failed(@NotNull String reason) implements DiskReading {
    }
}
