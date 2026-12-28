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
 * <p>Every server on a database measures and tells its own staff, but only the holder of the {@value #LEASE} lease
 * posts to the webhook ({@link DiskPosts}).
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class DiskMonitor implements Enableable, Disableable {

    /** The lease name in the {@code lease} table. */
    public static final String LEASE = "disk-webhook";

    /** The first look, once start-up and the database connection have settled. */
    private static final Duration FIRST_RUN = Duration.ofSeconds(30);

    /** How often the monitor checks whether it is time to look, so that a reload counts at once. */
    private static final Duration TICK = Duration.ofMinutes(1);

    /** So many looks in a row have to fail before the console is told: a restarting database is no news. */
    private static final int FAILURES_TOLD = 3;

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

    // One look at a time: the next tick is scheduled when the last is over. The lock is for onDisable.
    private final Object lock = new Object();
    private @Nullable String diskKey;
    private @NotNull DiskHistory history = new DiskHistory(List.of());
    private long writtenMillis;
    private boolean unwritten;
    /** When the last look began ({@link System#nanoTime}). */
    private long lookedNanos;
    /** The settings of the last look, {@code null} before the first and while the monitor is off. */
    private @Nullable DiskMonitorSettings lookedWith;
    private final DiskPosts posts = new DiskPosts();
    private int failures;
    /** The last reason logged for not knowing the disk, without its numbers, so it is logged once. */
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
        return enabled() ? Optional.ofNullable(status) : Optional.empty();
    }

    /**
     * What staff who join now should know.
     *
     * @return the alert that lasts, empty while nothing is wrong with the disk and while the monitor is off
     */
    public @NotNull Optional<DiskAlert> active() {
        return enabled() ? alerts.active() : Optional.empty();
    }

    private boolean enabled() {
        return configProvider.get().diskMonitor().enabled();
    }

    private void schedule(@NotNull Duration delay) {
        if (stopped) {
            return;
        }
        try {
            executors.maintenance().schedule(this::tick, delay.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            log.debug("Not watching the disk: the plugin is shutting down");
        }
    }

    /**
     * Looks when it is time to or the settings changed, on a query thread: a database that does not answer must not
     * hold up the heartbeat.
     */
    private void tick() {
        if (!enabled()) {
            status = null;
            alerts = new DiskAlerts();
            lookedWith = null;
            schedule(TICK);
            return;
        }
        long now = System.nanoTime();
        DiskMonitorSettings settings = configProvider.get().diskMonitor();
        if (settings.equals(lookedWith) && now - lookedNanos < TimeUnit.MINUTES.toNanos(settings.intervalMinutes())) {
            schedule(TICK);
            return;
        }
        try {
            executors.query().execute(this::look);
            lookedNanos = now;
            lookedWith = settings;
        } catch (RejectedExecutionException e) {
            log.debug("Not looking at the disk this time: too many queries wait");
            schedule(TICK);
        }
    }

    private void look() {
        try {
            StorageSettings settings = watched;
            if (settings != null) {
                take(probe.read(storage.home().database(), settings, plugin.getDataPath()));
            }
        } catch (RuntimeException e) {
            log.warn("Could not look at the database's disk", e);
        } finally {
            schedule(TICK);
        }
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
                alerts.unknown();
                failures = 0;
                // The numbers of a connection or of the disk differ at every look.
                String problem = unavailable.reason().replaceAll("[0-9]+", "#");
                if (!problem.equals(toldUnavailable)) {
                    toldUnavailable = problem;
                    // INFO, never WARN: the error log files every WARN as a problem waiting for review.
                    log.info("The disk monitor does not know how full the disk of the database is: {}. "
                            + "Turn it off with disk-monitor.enabled", unavailable.reason());
                }
            }
            case DiskReading.Failed failed -> {
                status = new DiskStatus(failed, null);
                failures++;
                if (failures == FAILURES_TOLD) {
                    log.info("The disk monitor could not measure the disk of the database {} times in a row: {}",
                            failures, failed.reason());
                }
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
        failures = 0;
        status = new DiskStatus(measured, trend.orElse(null));
        Optional<DiskAlert> alert = alerts.judge(space, trend, settings, now);
        alert.ifPresent(told -> {
            tellConsole(told);
            listener.onAlert(told);
            posts.told(told, now);
        });
        String url = settings.webhook(environment);
        if (!url.isEmpty()) {
            posts.due(alerts.active(), settings, now, lease(now)).ifPresent(due ->
                    webhook.submit(url, due, configProvider.get().server().name(), type().name()));
        }
    }

    /**
     * The lease of the webhook. An SQLite file has one server, and its lease would wait for a compaction, so there it
     * is always held.
     */
    private @NotNull DiskPosts.Lease lease(long now) {
        if (type() == StorageType.SQLITE) {
            return lasts -> true;
        }
        return lasts -> {
            StorageState.Ready ready = storage.readyNow().orElseThrow(() -> new SQLException("not connected"));
            return leases.tryAcquire(ready.home().database().answeringWithin(LEASE_ANSWER), LEASE,
                    configProvider.get().server().name(), now, lasts);
        };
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

    private void tellConsole(@NotNull DiskAlert alert) {
        DiskSpace space = alert.space();
        String rate = alert.trend().flatMap(DiskTrend::untilFull)
                .map(time -> "; full in about " + Durations.format(time) + " at the current rate").orElse("");
        String free = ByteSizes.format(space.freeBytes());
        String total = ByteSizes.format(space.totalBytes());
        switch (alert.kind()) {
            case HIGH, FILLING -> log.warn(LogMarkers.REPORTED, "The disk of the {} database ({}) is {}% full, {} of "
                    + "{} free{}", type(), space.place(), space.percentText(), free, total, rate);
            case RECOVERED -> log.info("The disk of the {} database ({}) has space again: {}% full, {} of {} free{}",
                    type(), space.place(), space.percentText(), free, total, rate);
        }
    }

    private @NotNull StorageType type() {
        StorageSettings settings = watched;
        return settings == null ? configProvider.get().storage().type() : settings.type();
    }
}
