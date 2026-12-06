package gg.moonrise.hawkeye.core.storage.archive;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.SqliteSpace;
import gg.moonrise.hawkeye.core.sql.StatementCancel;
import gg.moonrise.hawkeye.entity.storage.SqliteUsage;
import gg.moonrise.hawkeye.util.text.ByteSizes;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.ToLongFunction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Gives the free pages of a SQLite home shard back to the file system at the end of an archiver run
 * (docs/architecture.md, "Space on SQLite"). Packing deletes hot rows, and SQLite keeps their pages in the
 * file. With incremental auto-vacuum the free pages above a reserve (what the hot table's normal churn
 * reuses) are released in short steps. A database without auto-vacuum (created by an older build) is
 * rewritten once ({@link SqliteSpace#compact}, with every other database use waiting) when that is worth
 * it and affordable; from then on it releases space by itself. A database with full auto-vacuum (set by an
 * operator) is left alone.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class SpaceReclaimer {

    private static final long MIB = 1024L * 1024;
    private static final long GIB = 1024 * MIB;

    /** The production thresholds. */
    public static final Limits DEFAULT_LIMITS = new Limits(64 * MIB, 256, 8_192, Duration.ofSeconds(10), GIB,
            256 * MIB, 4 * GIB, Duration.ofSeconds(30), Duration.ofHours(6));

    private final @NotNull Clock clock;
    private final AtomicBoolean toldWaiting = new AtomicBoolean();
    private final AtomicBoolean toldReleaseFailed = new AtomicBoolean();
    private volatile @NotNull Limits limits = DEFAULT_LIMITS;
    private volatile @NotNull ToLongFunction<Path> usableSpace = SpaceReclaimer::usableBytes;
    private volatile @Nullable StatementCancel running;
    private volatile boolean stopped;
    private volatile long noCompactionBefore;

    /**
     * Releases or compacts, by the database's auto-vacuum mode. Call it on the query pool, holding the
     * archive lease. Does nothing on a server engine, when {@code archive.reclaim-space} is off, or after
     * {@link #stop}.
     *
     * @param database the home shard's database
     * @param settings the archive settings
     * @return what happened
     * @throws SQLException when reading the database's usage fails
     */
    public @NotNull Reclaim reclaim(@NotNull Database database, @NotNull ArchiveSettings settings) throws SQLException {
        if (stopped || database.dialect() != Dialect.SQLITE || !settings.reclaimSpace()) {
            return new Reclaim.Nothing();
        }
        SqliteUsage usage = database.read(SqliteSpace::usage);
        return switch (usage.autoVacuum()) {
            case INCREMENTAL -> release(database, usage, reserve(settings));
            case NONE -> compactIfWorthIt(database, usage);
            case FULL -> new Reclaim.Nothing();
        };
    }

    /**
     * The database file's usage, for the status.
     *
     * @param database a database
     * @return the usage; empty on a server engine
     * @throws SQLException when the pragmas fail
     */
    public @NotNull Optional<SqliteUsage> usage(@NotNull Database database) throws SQLException {
        return database.dialect() == Dialect.SQLITE ? Optional.of(database.read(SqliteSpace::usage)) : Optional.empty();
    }

    /** Stops for good: cancels a running {@code VACUUM} (SQLite rolls it back) and starts nothing new. */
    public void stop() {
        stopped = true;
        StatementCancel cancel = running;
        if (cancel != null) {
            cancel.cancel();
        }
    }

    /**
     * The free bytes an incremental database keeps.
     *
     * @param settings the archive settings
     * @return {@code max(64 MiB, segment-events x 256 bytes)} with the production limits
     */
    public long reserve(@NotNull ArchiveSettings settings) {
        Limits current = limits;
        return Math.max(current.minReserve(), (long) settings.segmentEvents() * current.reservePerEvent());
    }

    /**
     * Replaces the thresholds and how the free disk space is found, for tests.
     *
     * @param limits      the thresholds
     * @param usableSpace the usable bytes of the file store holding a path
     */
    void tune(@NotNull Limits limits, @NotNull ToLongFunction<Path> usableSpace) {
        this.limits = limits;
        this.usableSpace = usableSpace;
    }

    private @NotNull Reclaim release(@NotNull Database database, @NotNull SqliteUsage start, long reserve) {
        Limits current = limits;
        long until = clock.millis() + current.releaseTime().toMillis();
        long pages = 0;
        long free = start.freeBytes();
        try {
            while (!stopped && free > reserve && clock.millis() < until) {
                int step = (int) Math.min(current.stepPages(), (free - reserve) / start.pageSize());
                if (step == 0) {
                    break;
                }
                long released = database.read(connection -> SqliteSpace.release(connection, step));
                if (released <= 0) {
                    break;
                }
                pages += released;
                free -= released * start.pageSize();
            }
            if (pages > 0) {
                database.read(connection -> {
                    SqliteSpace.checkpoint(connection);
                    return null;
                });
            }
        } catch (SQLException e) {
            if (toldReleaseFailed.compareAndSet(false, true)) {
                log.warn("Could not give free pages of the {} database back; this is retried on every archiving run: {}",
                        database.name(), e.getMessage());
            } else {
                log.debug("Could not give free pages of the {} database back", database.name(), e);
            }
        }
        long bytes = pages * start.pageSize();
        if (bytes >= current.logReleased()) {
            log.info("Gave {} of free database pages back to the file system ({} still free)", ByteSizes.format(bytes),
                    ByteSizes.format(free));
        } else if (bytes > 0) {
            log.debug("Gave {} of free database pages back ({} still free)", ByteSizes.format(bytes),
                    ByteSizes.format(free));
        }
        return pages > 0 ? new Reclaim.Released(bytes) : new Reclaim.Nothing();
    }

    private @NotNull Reclaim compactIfWorthIt(@NotNull Database database, @NotNull SqliteUsage usage)
            throws SQLException {
        Limits current = limits;
        long free = usage.freeBytes();
        long live = usage.liveBytes();
        boolean worthIt = free >= current.compactFree() && free * 4 >= usage.fileBytes()
                || live <= current.cheapLive();
        if (!worthIt || clock.millis() < noCompactionBefore) {
            return new Reclaim.Nothing();
        }
        Optional<Path> file = database.read(SqliteSpace::file);
        long needed = 2 * live + current.minReserve();
        long usable = file.map(path -> usableSpace.applyAsLong(path)).orElse(Long.MAX_VALUE);
        String fileName = file.map(Path::toString).orElse(database.name());
        if (live > current.maxLive()) {
            return waiting(fileName, usage, "the live data (" + ByteSizes.format(live) + ") is still above "
                    + ByteSizes.format(current.maxLive()) + "; it shrinks as the archiver packs the waiting events");
        }
        if (usable < needed) {
            return waiting(fileName, usage, "the disk has " + ByteSizes.format(Math.max(0, usable))
                    + " free and the rewrite needs " + ByteSizes.format(needed));
        }
        return compact(database, usage, fileName);
    }

    private @NotNull Reclaim compact(@NotNull Database database, @NotNull SqliteUsage before, @NotNull String file) {
        Limits current = limits;
        log.info("Compacting the {} database once ({}, {} of it free pages) so it gives space back from now on; "
                + "database work waits until it is done", file, ByteSizes.format(before.fileBytes()),
                ByteSizes.format(before.freeBytes()));
        StatementCancel cancel = new StatementCancel();
        running = cancel;
        if (stopped) {
            cancel.cancel();
        }
        long started = clock.millis();
        try {
            Optional<SqliteUsage> after = database.exclusive(current.compactWait(), connection -> {
                SqliteSpace.compact(connection, cancel);
                return SqliteSpace.usage(connection);
            });
            if (after.isEmpty()) {
                log.info("The {} database is busy; compacting it is tried on the next run", file);
                return new Reclaim.Nothing();
            }
            Duration took = Duration.ofMillis(clock.millis() - started);
            log.info("Compacted the {} database from {} to {} in {} s", file, ByteSizes.format(before.fileBytes()),
                    ByteSizes.format(after.get().fileBytes()), took.toMillis() / 1000.0);
            return new Reclaim.Compacted(before.fileBytes(), after.get().fileBytes(), took);
        } catch (SQLException | RuntimeException e) {
            if (cancel.cancelled()) {
                log.info("Compacting the {} database was stopped by the shutdown; nothing was changed", file);
                return new Reclaim.Nothing();
            }
            noCompactionBefore = clock.millis() + current.retryAfterFailure().toMillis();
            String reason = Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
            log.warn("Could not compact the {} database (nothing was changed); it is tried again in {} hours: {}", file,
                    current.retryAfterFailure().toHours(), reason);
            return new Reclaim.Failed(reason);
        } finally {
            running = null;
        }
    }

    private @NotNull Reclaim waiting(@NotNull String file, @NotNull SqliteUsage usage, @NotNull String why) {
        if (toldWaiting.compareAndSet(false, true)) {
            log.info("The {} database is {} with {} of free pages and is not compacted yet: {}. Hawkeye compacts it "
                    + "once that changes; or compact it with the server stopped: sqlite3 {} \"PRAGMA "
                    + "auto_vacuum=INCREMENTAL; VACUUM;\"", file, ByteSizes.format(usage.fileBytes()),
                    ByteSizes.format(usage.freeBytes()), why, file);
        }
        return new Reclaim.Waiting(why);
    }

    private static long usableBytes(@NotNull Path path) {
        try {
            return Files.getFileStore(path).getUsableSpace();
        } catch (IOException | RuntimeException e) {
            log.debug("Could not read the free disk space at {}", path, e);
            return 0;
        }
    }

    /**
     * The thresholds.
     *
     * @param minReserve        the least free bytes an incremental database keeps (64 MiB), also the margin a
     *                          compaction needs on disk beyond twice the live bytes
     * @param reservePerEvent   free bytes kept per {@code archive.segment-events} event (256)
     * @param stepPages         pages released per short write (8,192)
     * @param releaseTime       how long one run may spend releasing (10 s)
     * @param compactFree       free bytes from which a compaction is worth it when they are a quarter of the
     *                          file (1 GiB)
     * @param cheapLive         live bytes up to which a compaction is always worth it (256 MiB): a cheap
     *                          conversion to incremental auto-vacuum
     * @param maxLive           the most live bytes a compaction rewrites (4 GiB); more waits for a later run
     * @param compactWait       how long a compaction waits for the database work in flight (30 s)
     * @param retryAfterFailure how long after a failed compaction the next is tried (6 h)
     */
    public record Limits(long minReserve, long reservePerEvent, int stepPages, @NotNull Duration releaseTime,
            long compactFree, long cheapLive, long maxLive, @NotNull Duration compactWait,
            @NotNull Duration retryAfterFailure) {

        /**
         * The free bytes from which a release is logged at INFO (1 GiB).
         *
         * @return the bytes
         */
        public long logReleased() {
            return GIB;
        }
    }
}
