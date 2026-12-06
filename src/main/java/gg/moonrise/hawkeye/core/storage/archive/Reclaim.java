package gg.moonrise.hawkeye.core.storage.archive;

import java.time.Duration;
import org.jetbrains.annotations.NotNull;

/** What one {@link SpaceReclaimer#reclaim} call did. */
public sealed interface Reclaim {

    /** Nothing to do, not a SQLite database, turned off, busy, or stopped. */
    record Nothing() implements Reclaim {
    }

    /**
     * Free pages were released (incremental auto-vacuum).
     *
     * @param bytes the bytes released
     */
    record Released(long bytes) implements Reclaim {
    }

    /**
     * The database was rewritten with incremental auto-vacuum.
     *
     * @param fromBytes the database's size before
     * @param toBytes   its size after
     * @param took      how long it took
     */
    record Compacted(long fromBytes, long toBytes, @NotNull Duration took) implements Reclaim {
    }

    /**
     * A compaction is worth it but not affordable yet.
     *
     * @param why what is missing
     */
    record Waiting(@NotNull String why) implements Reclaim {
    }

    /**
     * The compaction failed (nothing was changed); it is not tried again for a while.
     *
     * @param reason the failure
     */
    record Failed(@NotNull String reason) implements Reclaim {
    }
}
