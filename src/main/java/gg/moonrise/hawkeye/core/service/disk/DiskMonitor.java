package gg.moonrise.hawkeye.core.service.disk;

import gg.moonrise.hawkeye.config.env.Environment;
import gg.moonrise.hawkeye.config.file.DiskMonitorSettings;
import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.config.file.StorageType;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.diagnostic.webhook.DiskWebhook;
import gg.moonrise.hawkeye.core.repository.network.LeaseRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.storage.disk.DiskHistoryFile;
import gg.moonrise.hawkeye.core.storage.disk.DiskProbe;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.entity.disk.DiskAlert;
import gg.moonrise.hawkeye.entity.disk.DiskReading;
import gg.moonrise.hawkeye.entity.disk.DiskSample;
import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import gg.moonrise.hawkeye.entity.disk.DiskTrend;
import gg.moonrise.hawkeye.util.log.LogMarkers;
import gg.moonrise.hawkeye.util.text.ByteSizes;
import gg.moonrise.hawkeye.util.text.Durations;
import gg.moonrise.moss.spring.Disableable;
import gg.moonrise.moss.spring.Enableable;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Watches the disk of the home database ({@code disk-monitor}): measures it every {@code interval-minutes} on a query
 * thread, works out where it is heading, and tells staff on this server and a Discord webhook before it is full. Remote
 * shards are the home of other servers, which watch them.
 *
 * <p>Every server on a database measures and tells its own staff, but only the holder of the {@value #LEASE} lease posts
 * to the webhook. The lease is a write, which a full disk refuses: then what this server last knew counts, and one that
 * never knew posts, as two messages are better than none.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class DiskMonitor implements Enableable, Disableable {

    /** The lease name in the {@code lease} table. */
    public static final String LEASE = "disk-webhook";

    /** The first look, once start-up and the database connection have settled. */
    private static final Duration FIRST_RUN = Duration.ofSeconds(30);

    private static final Duration LEASE_ANSWER = Duration.ofSeconds(10);
    private static final long WRITE_EVERY_MILLIS = Duration.ofMinutes(15).toMillis();

    private final @NotNull JavaPlugin plugin;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull Environment environment;
    private final @NotNull StorageManager storage;
    private final @NotNull DiskProbe probe;
    private final @NotNull DiskHistoryFile historyFile;
    private final @NotNull LeaseRepository leases;
    private final @NotNull HawkeyeExecutors executors;
    private final @NotNull DiskAlertListener listener;
    private final @NotNull DiskWebhook webhook;
    private final @NotNull Clock clock;

    /** The settings the home database was opened with: a reload does not move it. */
    private volatile @Nullable StorageSettings watched;
    private volatile @NotNull DiskAlerts alerts = new DiskAlerts();
    private volatile @Nullable DiskStatus status;
    private volatile boolean stopped;

    // One look at a time: the next is scheduled when the last is over. The lock is for onDisable.
    private final Object lock = new Object();
    private @Nullable String diskKey;
    private @NotNull DiskHistory history = new DiskHistory(List.of());
    private long writtenMillis;
    private boolean unwritten;
    /** Whether this server posts to the webhook, as far as it knows. */
    private boolean posts = true;
    /** The last reason logged for not knowing the disk, so it is logged once. */
    private @Nullable String toldUnavailable;

    @Override
    public void onEnable() {
        watched = configProvider.get().storage();
        schedule(FIRST_RUN);
    }

    @Override
    public void onDisable() {
        stopped = true;
        synchronized (lock) {
            if (unwritten && diskKey != null) {
                historyFile.write(diskKey, history.samples());
                unwritten = false;
            }
        }
    }

    /**
     * The last look at the disk.
     *
     * @return the status; empty before the first look and while the monitor is off
     */
    public @NotNull Optional<DiskStatus> status() {
        return Optional.ofNullable(status);
    }

    /**
     * What staff who join now should know.
     *
     * @return the alert that lasts, empty while nothing is wrong with the disk
     */
    public @NotNull Optional<DiskAlert> active() {
        return alerts.active();
    }

    private void schedule(@NotNull Duration delay) {
        if (stopped) {
            return;
        }
        try {
            executors.maintenance().schedule(this::start, delay.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            log.debug("Not watching the disk: the plugin is shutting down");
        }
    }

    /** Looks on a query thread: a database that does not answer must not hold up the heartbeat. */
    private void start() {
        try {
            executors.query().execute(this::look);
        } catch (RejectedExecutionException e) {
            log.debug("Not looking at the disk this time: too many queries wait");
            schedule(interval());
        }
    }

    private void look() {
        try {
            StorageSettings settings = watched;
            if (settings != null && configProvider.get().diskMonitor().enabled()) {
                take(probe.read(storage.home().database(), settings, plugin.getDataPath()));
            } else {
                status = null;
                alerts = new DiskAlerts();
            }
        } catch (RuntimeException e) {
            log.warn("Could not look at the database's disk", e);
        } finally {
            schedule(interval());
        }
    }

    private @NotNull Duration interval() {
        return Duration.ofMinutes(configProvider.get().diskMonitor().intervalMinutes());
    }

    /**
     * Takes one look at the disk: keeps it for the status and tells whoever has to know.
     *
     * @param reading what was measured
     */
    void take(@NotNull DiskReading reading) {
        switch (reading) {
            case DiskReading.Measured measured -> measured(measured);
            case DiskReading.Unavailable unavailable -> {
                status = new DiskStatus(unavailable, null);
                if (!unavailable.reason().equals(toldUnavailable)) {
                    toldUnavailable = unavailable.reason();
                    // INFO, never WARN: the error log files every WARN as a problem waiting for review.
                    log.info("The disk monitor does not know how full the disk of the database is: {}. "
                            + "Turn it off with disk-monitor.enabled", unavailable.reason());
                }
            }
            case DiskReading.Failed failed -> {
                status = new DiskStatus(failed, null);
                log.debug("Could not measure the disk of the database: {}", failed.reason());
            }
        }
    }

    private void measured(@NotNull DiskReading.Measured measured) {
        DiskSpace space = measured.space();
        DiskMonitorSettings settings = configProvider.get().diskMonitor();
        long now = clock.millis();
        Optional<DiskTrend> trend;
        synchronized (lock) {
            trend = DiskTrends.of(remember(space, now).samples());
        }
        toldUnavailable = null;
        status = new DiskStatus(measured, trend.orElse(null));
        String url = settings.webhook(environment);
        boolean post = !url.isEmpty() && holdsWebhook(settings);
        alerts.judge(space, trend, settings, now).ifPresent(alert -> {
            tellConsole(alert);
            listener.onAlert(alert);
            if (post) {
                webhook.submit(url, alert, configProvider.get().server().name(), type().name());
            }
        });
    }

    private @NotNull DiskHistory remember(@NotNull DiskSpace space, long now) {
        String key = key(space);
        if (!key.equals(diskKey)) {
            diskKey = key;
            history = new DiskHistory(historyFile.read(key));
        }
        history.add(new DiskSample(now, space.freeBytes()));
        unwritten = true;
        if (Math.abs(now - writtenMillis) >= WRITE_EVERY_MILLIS) {
            writtenMillis = now;
            historyFile.write(key, history.samples());
            unwritten = false;
        }
        return history;
    }

    /** Names the disk in the history file without telling where the database is. */
    private @NotNull String key(@NotNull DiskSpace space) {
        StorageSettings settings = watched;
        String address = settings == null || type() == StorageType.SQLITE ? ""
                : settings.address(environment).authority();
        return Integer.toHexString((type() + "|" + address + "|" + space.place()).hashCode());
    }

    /** Whether this server is the one that posts for the database. Renews the lease, so it is asked at every look. */
    private boolean holdsWebhook(@NotNull DiskMonitorSettings settings) {
        if (type() == StorageType.SQLITE) {
            return true;
        }
        Optional<StorageState.Ready> ready = storage.readyNow();
        if (ready.isPresent()) {
            long lasts = Duration.ofMinutes(settings.intervalMinutes()).multipliedBy(2).plus(FIRST_RUN).toMillis();
            try {
                posts = leases.tryAcquire(ready.get().home().database().answeringWithin(LEASE_ANSWER), LEASE,
                        configProvider.get().server().name(), clock.millis(), lasts);
            } catch (SQLException | RuntimeException e) {
                log.debug("Could not renew the lease for the disk webhook", e);
            }
        }
        return posts;
    }

    private void tellConsole(@NotNull DiskAlert alert) {
        DiskSpace space = alert.space();
        String rate = alert.trend().flatMap(DiskTrend::untilFull)
                .map(time -> "; full in about " + Durations.format(time) + " at the current rate").orElse("");
        String free = ByteSizes.format(space.freeBytes());
        String total = ByteSizes.format(space.totalBytes());
        switch (alert.kind()) {
            case HIGH, FILLING -> log.warn(LogMarkers.REPORTED, "The disk of the {} database ({}) is {}% full, {} of {} "
                    + "free{}", type(), space.place(), space.percentText(), free, total, rate);
            case RECOVERED -> log.info("The disk of the {} database ({}) has space again: {}% full, {} of {} free{}",
                    type(), space.place(), space.percentText(), free, total, rate);
        }
    }

    private @NotNull StorageType type() {
        StorageSettings settings = watched;
        return settings == null ? configProvider.get().storage().type() : settings.type();
    }
}
