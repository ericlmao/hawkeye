package gg.moonrise.hawkeye.core.service.disk;

import gg.moonrise.hawkeye.config.file.DiskMonitorSettings;
import gg.moonrise.hawkeye.entity.disk.DiskAlert;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Decides what this server posts to the webhook. Every server on a database tells its own staff, but only the holder of a
 * lease posts. The lease is a write, which a full disk refuses: then what this server last knew counts, and one that
 * never knew posts, as two messages are better than none.
 *
 * <p>A holder that is gone is noticed only when its lease ends. So a server remembers the last alert it left to the
 * holder, and catches up on it when it takes the lease over. Used by one thread at a time.
 */
@Slf4j
final class DiskPosts {

    /** The lease of the database that is watched. */
    @FunctionalInterface
    interface Lease {

        /**
         * Takes or renews the lease.
         *
         * @param lastsMillis how long it lasts from now
         * @return whether this server holds it now
         * @throws SQLException when the database cannot be asked
         */
        boolean renew(long lastsMillis) throws SQLException;
    }

    /** Added to the lease of two looks: a look may be late. */
    private static final Duration LATE = Duration.ofSeconds(30);

    /** Whether this server holds the lease, as far as it knows. */
    private boolean holds = true;
    /** The last alert that was not posted here, and when it was told. */
    private @Nullable DiskAlert left;
    private long leftMillis;

    /**
     * Renews the lease and says what to post. Call at every look, or the lease is lost.
     *
     * @param told     what staff are told at this look, if anything
     * @param active   what is wrong with the disk now, if anything
     * @param settings the settings
     * @param now      the current time, Unix milliseconds
     * @param lease    the lease
     * @return the alert to post, empty for none
     */
    @NotNull Optional<DiskAlert> due(@NotNull Optional<DiskAlert> told, @NotNull Optional<DiskAlert> active,
            @NotNull DiskMonitorSettings settings, long now, @NotNull Lease lease) {
        if (told.isPresent()) {
            left = told.get();
            leftMillis = now;
        }
        try {
            holds = lease.renew(Duration.ofMinutes(settings.intervalMinutes()).multipliedBy(2).plus(LATE).toMillis());
        } catch (SQLException | RuntimeException e) {
            log.debug("Could not renew the lease for the disk webhook", e);
        }
        if (!holds || left == null) {
            return Optional.empty();
        }
        DiskAlert due = left;
        left = null;
        // The holder may have posted it. Within a reminder the worst is an early one; anything older it did post, or it
        // was reminded of since.
        if (now - leftMillis > Duration.ofHours(settings.reminderHours()).toMillis()) {
            return Optional.empty();
        }
        // As the disk is now, not as it was when the alert was told.
        return due.kind() == DiskAlert.Kind.RECOVERED ? Optional.of(due) : active;
    }
}
