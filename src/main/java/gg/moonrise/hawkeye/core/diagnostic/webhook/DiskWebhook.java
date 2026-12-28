package gg.moonrise.hawkeye.core.diagnostic.webhook;

import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.entity.disk.DiskAlert;
import gg.moonrise.hawkeye.util.log.LogMarkers;
import gg.moonrise.moss.spring.SpringComponent;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Sends {@link DiskAlert}s to a Discord webhook ({@code disk-monitor.webhook-url}) from its own thread. The next alert
 * may be hours away, so one that does not get through for a reason that may pass is tried {@link #ATTEMPTS} times. A
 * failure is logged once until an alert gets through again, without the URL (it holds the webhook's token).
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class DiskWebhook {

    private static final int QUEUE = 10;
    private static final int ATTEMPTS = 5;
    private static final Duration BETWEEN_ATTEMPTS = Duration.ofMinutes(1);
    private static final Duration CLOSE_WAIT = Duration.ofSeconds(5);

    private final @NotNull Clock clock;
    private final DiscordClient client = new DiscordClient();
    private final CountDownLatch closing = new CountDownLatch(1);
    private final AtomicBoolean failing = new AtomicBoolean();
    private final ExecutorService thread = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(QUEUE), HawkeyeExecutors.threads("Hawkeye-Disk-Webhook"));

    /**
     * Queues an alert.
     *
     * @param url        the webhook URL
     * @param alert      what happened
     * @param serverName this server's name
     * @param storage    the database's engine
     */
    public void submit(@NotNull String url, @NotNull DiskAlert alert, @NotNull String serverName,
            @NotNull String storage) {
        long now = clock.millis();
        try {
            thread.execute(() -> send(url, alert, serverName, storage, now));
        } catch (RejectedExecutionException e) {
            log.debug("Not sending a disk alert: {} wait already, or the plugin is shutting down", QUEUE);
        }
    }

    /** Sends what is queued, waiting a few seconds at most and trying nothing again, then stops the thread. */
    @PreDestroy
    public void close() {
        closing.countDown();
        thread.shutdown();
        try {
            if (!thread.awaitTermination(CLOSE_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                thread.shutdownNow();
            }
        } catch (InterruptedException e) {
            thread.shutdownNow();
            Thread.currentThread().interrupt();
        }
        client.close();
    }

    private void send(@NotNull String url, @NotNull DiskAlert alert, @NotNull String serverName,
            @NotNull String storage, long millis) {
        try {
            for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
                Optional<DiscordClient.Failure> failure = client.post(url, DiskPayload.json(alert, serverName, storage,
                        millis), "", null);
                if (failure.isEmpty()) {
                    if (failing.compareAndSet(true, false)) {
                        log.info(LogMarkers.REPORTED, "The Discord webhook (disk-monitor.webhook-url) works again");
                    }
                    return;
                }
                if (failing.compareAndSet(false, true)) {
                    log.warn(LogMarkers.REPORTED, "Could not send a disk alert to the Discord webhook "
                            + "(disk-monitor.webhook-url): {}; further failures are not logged until one gets through",
                            failure.get().reason());
                }
                if (!failure.get().temporary() || closing.await(BETWEEN_ATTEMPTS.toMillis(), TimeUnit.MILLISECONDS)) {
                    return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
