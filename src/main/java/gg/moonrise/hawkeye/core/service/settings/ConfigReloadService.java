package gg.moonrise.hawkeye.core.service.settings;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.config.provider.ReloadResult;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.moss.spring.SpringComponent;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Reloads the configuration files while the server runs, away from its threads: a slow disk holds up the reload and
 * nothing else. One thread of its own takes the requests in the order they came, and each reads the files after it was
 * asked for, so the last request sees every edit made before it. The thread ends when it had nothing to do for a while.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class ConfigReloadService {

    /** The most requests that wait behind a running one; more are refused at once. */
    static final int MAX_WAITING = 16;

    private static final Duration STOP_WAIT = Duration.ofSeconds(30);

    private final @NotNull HawkeyeConfigProvider configProvider;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(MAX_WAITING), HawkeyeExecutors.threads("Hawkeye-Config"));
    private volatile boolean stopping;

    /**
     * Asks for a reload and returns at once.
     *
     * @return the outcome, once the new values are active or the reload failed; never completed exceptionally. It
     *         completes on the reload's thread, or on the caller's when the request is refused
     */
    public @NotNull CompletableFuture<ReloadResult> reload() {
        try {
            return CompletableFuture.supplyAsync(this::read, worker).exceptionally(ConfigReloadService::crashed);
        } catch (RejectedExecutionException e) {
            return CompletableFuture.completedFuture(new ReloadResult.Failed(
                    stopping ? HawkeyeConfigProvider.STOPPING : "too many reloads are waiting; try again"));
        }
    }

    /**
     * Refuses new requests, lets the waiting ones end without reading, and waits for the running one, which publishes
     * nothing any more. It is not interrupted: that could leave half a file, because the files are written in place.
     */
    @PreDestroy
    public void shutdown() {
        stopping = true;
        worker.shutdown();
        try {
            if (!worker.awaitTermination(STOP_WAIT.toSeconds(), TimeUnit.SECONDS)) {
                log.warn("The configuration files are still being reloaded after {} s; stopping without waiting"
                        + " for them", STOP_WAIT.toSeconds());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private @NotNull ReloadResult read() {
        return stopping ? new ReloadResult.Failed(HawkeyeConfigProvider.STOPPING)
                : configProvider.reloadConfig(() -> stopping);
    }

    /** What the provider does not report itself is an {@link Error}: whoever asked still gets an answer. */
    private static @NotNull ReloadResult crashed(@NotNull Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        log.error("The configuration reload crashed", cause);
        return new ReloadResult.Failed(cause.getClass().getSimpleName() + ", see the server log");
    }
}
