package gg.moonrise.hawkeye.core.repository.network;

import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.sql.Database;
import java.sql.SQLException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * One lease as this run of the server has it. {@link #stop} gives it back, and so does a {@link #take} that the
 * database answers only after that: nothing starts under a lease once the server stops.
 */
@Slf4j
@RequiredArgsConstructor
public final class HeldLease {

    private final @NotNull String name;
    private volatile @Nullable Taken taken;
    private volatile boolean stopped;

    /**
     * Takes or renews the lease.
     *
     * @param leases    the leases
     * @param database  the shard's database
     * @param holder    this server's name
     * @param now       the current time, Unix milliseconds
     * @param ttlMillis how long the lease lasts from now
     * @return whether this server has it and goes on running
     * @throws SQLException when a statement fails; the lease is as it was before, or expires when the statement went
     *                      through all the same
     */
    public boolean take(@NotNull LeaseRepository leases, @NotNull Database database, @NotNull String holder, long now,
            long ttlMillis) throws SQLException {
        if (stopped) {
            return false;
        }
        boolean acquired = leases.tryAcquire(database, name, holder, now, ttlMillis);
        Taken latest = acquired ? new Taken(database, holder, now + ttlMillis) : null;
        taken = latest;
        // Read after the write above, as stop() does it the other way round: one of the two sees the other.
        if (stopped && latest != null) {
            release(leases, latest);
            return false;
        }
        return acquired;
    }

    /**
     * Whether this server had the lease when it last asked for it, and runs.
     *
     * @return {@code true} when it has it
     */
    public boolean held() {
        return taken != null && !stopped;
    }

    /**
     * Gives the lease back, waiting {@link LeaseRepository#RELEASE_LIMIT} at most, and takes it no more.
     *
     * @param leases the leases
     */
    public void stop(@NotNull LeaseRepository leases) {
        stopped = true;
        Taken latest = taken;
        if (latest != null) {
            HawkeyeExecutors.within(LeaseRepository.RELEASE_LIMIT, "Hawkeye-Lease", () -> release(leases, latest));
        }
    }

    private void release(@NotNull LeaseRepository leases, @NotNull Taken lease) {
        try {
            leases.release(lease.database().housekeeping(LeaseRepository.RELEASE_LIMIT), name, lease.holder(),
                    lease.expires());
        } catch (SQLException | RuntimeException e) {
            log.debug("Could not give the lease {} back; it expires on its own", name, e);
        }
    }

    private record Taken(@NotNull Database database, @NotNull String holder, long expires) {
    }
}
