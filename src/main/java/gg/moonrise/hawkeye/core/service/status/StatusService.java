package gg.moonrise.hawkeye.core.service.status;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.event.EventWriter;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.disk.DiskMonitor;
import gg.moonrise.hawkeye.core.service.disk.DiskStatus;
import gg.moonrise.hawkeye.core.service.network.NetworkJobService;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archiver;
import gg.moonrise.hawkeye.core.storage.archive.SpaceReclaimer;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.entity.storage.ArchiverStatus;
import gg.moonrise.hawkeye.entity.storage.SaveFailure;
import gg.moonrise.hawkeye.entity.storage.SaveResult;
import gg.moonrise.hawkeye.entity.storage.SegmentTotals;
import gg.moonrise.hawkeye.entity.storage.SqliteUsage;
import gg.moonrise.hawkeye.entity.storage.WriterStats;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.SQLException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Collects what {@code /hawkeye status} shows. */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class StatusService {

    /** How long the status waits for the database, a little longer than a write takes to count as unanswered. */
    private static final long WAIT_MILLIS = EventWriter.UNANSWERED_MILLIS + 500;

    /** How long a read that hangs is shared, before a new one finds out whether the database answers again. */
    private static final long SHARED_NANOS = TimeUnit.MINUTES.toNanos(1);

    private final @NotNull StorageManager storage;
    private final @NotNull EventWriter writer;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull Archive archive;
    private final @NotNull NetworkJobService networkJobs;
    private final @NotNull HawkeyeExecutors executors;
    private final @NotNull Archiver archiver;
    private final @NotNull SpaceReclaimer reclaimer;
    private final @NotNull DiskMonitor diskMonitor;

    /** The last read of the figures; one that hangs is shared, as more of them would use up the query threads. */
    private @Nullable CompletableFuture<Figures> reading;
    private long readingSinceNanos;

    /**
     * The status with the archive's size, read from the database on a query thread. When no event is about to be
     * written, so that nothing would show whether the database takes writes, the writer tries one meanwhile (and
     * writes what hoppers moved, which it may hold for a minute). A database that does not answer holds the status
     * up for a few seconds only.
     *
     * @return the full status; the figures from the database are -1 when they could not be read
     */
    public @NotNull CompletableFuture<Full> full() {
        CompletableFuture<Figures> read = figures().copy()
                .completeOnTimeout(Figures.UNKNOWN, WAIT_MILLIS, TimeUnit.MILLISECONDS);
        CompletableFuture<SaveResult> tested = storage.readyNow().isEmpty() || writer.storing()
                ? CompletableFuture.completedFuture(null)
                : writer.save().copy().completeOnTimeout(null, WAIT_MILLIS, TimeUnit.MILLISECONDS);
        // The status itself comes last, so it tells of a database that has just not answered.
        return read.thenCombine(tested, (figures, result) -> new Full(status(), figures.archive(),
                new Jobs(networkJobs.runningJobs(), networkJobs.watchedJobs()),
                new Backlog(figures.fileBytes(), figures.freeBytes(), figures.oldestHotId(), archiver.status()),
                diskMonitor.status()));
    }

    private synchronized @NotNull CompletableFuture<Figures> figures() {
        if (reading == null || reading.isDone() || System.nanoTime() - readingSinceNanos > SHARED_NANOS) {
            readingSinceNanos = System.nanoTime();
            reading = read();
        }
        return reading;
    }

    private @NotNull CompletableFuture<Figures> read() {
        try {
            return CompletableFuture.supplyAsync(() -> storage.readyNow().map(this::figures).orElse(Figures.UNKNOWN),
                    executors.query()).exceptionally(error -> {
                        log.warn("Could not read the archive's size for the status", error);
                        return Figures.UNKNOWN;
                    });
        } catch (RejectedExecutionException e) {
            return CompletableFuture.completedFuture(Figures.UNKNOWN);
        }
    }

    /**
     * The current status.
     *
     * @return a snapshot
     */
    public @NotNull Status status() {
        StorageState state = storage.state();
        Health health = switch (state) {
            case StorageState.Ready ready -> new Health.Ready(ready.node().node());
            case StorageState.Connecting connecting -> new Health.Connecting();
            case StorageState.Failed failed -> new Health.Failed(failed.reason());
            case StorageState.Incompatible incompatible -> new Health.Incompatible(incompatible.version());
        };
        WriterStats stats = writer.stats();
        return new Status(configProvider.get().server().name(), configProvider.get().storage().type().name(), health,
                new Counters(stats.queued(), stats.written(), stats.batches(), stats.dropped(), stats.spooled(),
                        stats.failures(), stats.lastFlushMillis(), stats.unsaved(), stats.onDisk(),
                        stats.saveFailure()));
    }

    private @NotNull Figures figures(@NotNull StorageState.Ready ready) {
        ArchiveTotals totals = archiveTotals(ready);
        long fileBytes = -1;
        long freeBytes = -1;
        long oldest = -1;
        // Header values and index seeks only.
        try {
            Optional<SqliteUsage> usage = reclaimer.usage(ready.home().database());
            if (usage.isPresent()) {
                fileBytes = usage.get().fileBytes();
                freeBytes = usage.get().freeBytes();
            }
            oldest = archive.oldestWaitingId(ready.home());
        } catch (SQLException | RuntimeException e) {
            log.debug("Could not read the database's usage for the status", e);
        }
        return new Figures(totals, fileBytes, freeBytes, oldest);
    }

    private @NotNull ArchiveTotals archiveTotals(@NotNull StorageState.Ready ready) {
        try {
            SegmentTotals totals = archive.totals(ready.home());
            return new ArchiveTotals(totals.events(), totals.segments(), totals.bytes());
        } catch (SQLException | RuntimeException e) {
            return ArchiveTotals.UNKNOWN;
        }
    }

    /**
     * What the status reads from the database, -1 for what could not be read.
     *
     * @param archive     the archive's size
     * @param fileBytes   the SQLite file's size
     * @param freeBytes   the bytes of its free pages
     * @param oldestHotId the oldest event waiting in the hot table, 0 when none
     */
    private record Figures(@NotNull ArchiveTotals archive, long fileBytes, long freeBytes, long oldestHotId) {

        private static final Figures UNKNOWN = new Figures(ArchiveTotals.UNKNOWN, -1, -1, -1);
    }

    /**
     * The status plus what needs a database read.
     *
     * @param status  the in-memory status
     * @param archive the archive's size
     * @param jobs    the network jobs in flight
     * @param backlog the database file and the archiving backlog
     * @param disk    the last look at the database's disk; empty before the first and while it is not watched
     */
    public record Full(@NotNull Status status, @NotNull ArchiveTotals archive, @NotNull Jobs jobs,
            @NotNull Backlog backlog, @NotNull Optional<DiskStatus> disk) {
    }

    /**
     * The database file and how archiving keeps up.
     *
     * @param fileBytes   the SQLite file's size; -1 on a server engine or when unknown
     * @param freeBytes   the bytes of its free pages; -1 likewise
     * @param oldestHotId the oldest event waiting in the hot table, 0 when none, -1 when unknown
     * @param archiver    this server's archiver runs
     */
    public record Backlog(long fileBytes, long freeBytes, long oldestHotId, @NotNull ArchiverStatus archiver) {
    }

    /**
     * The archive's size.
     *
     * @param events   archived events, -1 when unknown
     * @param segments archive segments, -1 when unknown
     * @param bytes    stored segment bytes, -1 when unknown
     */
    public record ArchiveTotals(long events, long segments, long bytes) {

        /** The totals when the database could not be read. */
        public static final ArchiveTotals UNKNOWN = new ArchiveTotals(-1, -1, -1);
    }

    /**
     * Network jobs in flight.
     *
     * @param running jobs this server is applying
     * @param waiting jobs this server dispatched and waits for
     */
    public record Jobs(int running, int waiting) {
    }

    /**
     * What {@code /hawkeye status} shows.
     *
     * @param server   this server's name
     * @param storage  the home storage type
     * @param health   the home database's state
     * @param counters the writer's counters
     */
    public record Status(@NotNull String server, @NotNull String storage, @NotNull Health health,
            @NotNull Counters counters) {
    }

    /** The home database's state. */
    public sealed interface Health {

        /**
         * Connected and registered.
         *
         * @param node this server's node id
         */
        record Ready(int node) implements Health {
        }

        /** Connecting, migrating or registering. */
        record Connecting() implements Health {
        }

        /**
         * The last attempt failed; another follows.
         *
         * @param reason what went wrong
         */
        record Failed(@NotNull String reason) implements Health {
        }

        /**
         * A newer Hawkeye upgraded the database.
         *
         * @param version its schema version
         */
        record Incompatible(int version) implements Health {
        }
    }

    /**
     * The writer's counters since start.
     *
     * @param queued          events waiting
     * @param written         events written
     * @param batches         batches written
     * @param dropped         events dropped on a full queue
     * @param spooled         events spooled to disk
     * @param failures        failed batch attempts
     * @param lastFlushMillis the last batch's duration
     * @param unsaved         events waiting, in memory and in the spool
     * @param onDisk          events waiting in the spool
     * @param saveFailure     why events cannot be saved now, or {@code null} while they can
     */
    public record Counters(int queued, long written, long batches, long dropped, long spooled, long failures,
            long lastFlushMillis, int unsaved, int onDisk, @Nullable SaveFailure saveFailure) {

        /**
         * Why events cannot be saved now.
         *
         * @return the failure, empty while saving works
         */
        public @NotNull Optional<SaveFailure> failure() {
            return Optional.ofNullable(saveFailure);
        }
    }
}
