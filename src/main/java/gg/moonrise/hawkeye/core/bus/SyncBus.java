package gg.moonrise.hawkeye.core.bus;

import gg.moonrise.hawkeye.config.env.Environment;
import gg.moonrise.hawkeye.config.file.NetworkSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.util.redact.RedactedErrors;
import gg.moonrise.hawkeye.util.redact.Redactor;
import gg.moonrise.moss.spring.Enableable;
import gg.moonrise.moss.spring.SpringComponent;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Best-effort notifications between servers: "a job is waiting for you", "your job finished". With
 * {@code network.bus: REDIS} they travel over Redis pub/sub; with {@code NONE} publishing does
 * nothing. Either way the database is the source of truth and every receiver also polls it, so a
 * lost message only costs latency (Lettuce can resubscribe silently after a short drop).
 *
 * <p>Handlers run one at a time on the bus's own dispatch thread and must only hand work off. Connecting runs
 * there too (no message can arrive before it): a Redis host that drops packets holds it for Lettuce's connect
 * timeout, which must not stall the maintenance thread's heartbeats and job polls. A failed attempt leaves no
 * thread or connection behind ({@link RedisLink}) and the next one follows 30 s later. There is no next one when the
 * client's classes do not fit the server's Netty: every attempt would end the same way, so the bus stays off and
 * says so.
 *
 * <p>The URI's {@code ${NAME}} references are resolved when connecting. It may carry a password, so it is
 * logged as scheme and host only, and a failure's message is scrubbed of the URI and its user info first.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class SyncBus implements Enableable {

    private static final long RETRY_SECONDS = 30;

    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull HawkeyeExecutors executors;
    private final @NotNull Environment environment;
    private final Map<String, List<Consumer<String>>> handlers = new ConcurrentHashMap<>();
    private final ExecutorService dispatch = Executors.newSingleThreadExecutor(HawkeyeExecutors.threads("Hawkeye-Bus"));
    private final AtomicReference<RedisLink> link = new AtomicReference<>();
    private volatile BiFunction<String, BiConsumer<String, String>, RedisLink> opener = RedisLink::open;
    private volatile boolean closed;

    @Override
    public void onEnable() {
        if (configProvider.get().network().bus() == NetworkSettings.BusType.REDIS) {
            connectLater();
        }
    }

    /**
     * Replaces how a connection is opened for tests.
     *
     * @param opening opens a link for a URI and a listener
     */
    void tune(@NotNull BiFunction<String, BiConsumer<String, String>, RedisLink> opening) {
        opener = opening;
    }

    /**
     * Whether messages currently travel over Redis, in both directions: on a connection that is open, but on which the
     * server has not confirmed the channel of every handler yet, the first messages would be lost.
     *
     * @return {@code true} while a message published now reaches every handler added so far
     */
    public boolean connected() {
        RedisLink current = link.get();
        return !closed && current != null && current.hears(handlers.keySet());
    }

    /**
     * Publishes a message; does nothing without a connected bus.
     *
     * @param channel the channel name without the configured prefix
     * @param message the message
     */
    public void publish(@NotNull String channel, @NotNull String message) {
        RedisLink current = link.get();
        if (current != null) {
            current.publish(prefixed(channel), message);
        }
    }

    /**
     * Calls a handler for every message on a channel (from now on, and again after a reconnect).
     *
     * @param channel the channel name without the configured prefix
     * @param handler the handler; it runs on the bus thread and must return quickly
     */
    public void subscribe(@NotNull String channel, @NotNull Consumer<String> handler) {
        handlers.computeIfAbsent(prefixed(channel), key -> new CopyOnWriteArrayList<>()).add(handler);
        RedisLink current = link.get();
        if (current != null) {
            current.subscribeLater(prefixed(channel));
        }
    }

    /** Closes the Redis connections. */
    @PreDestroy
    public void close() {
        closed = true;
        dispatch.shutdownNow();
        disconnect();
    }

    private void connect() {
        if (closed) {
            return;
        }
        String uri;
        try {
            uri = configProvider.get().network().redisUri(environment);
        } catch (IllegalStateException e) {
            log.warn("Not connecting to Redis: {}", e.getMessage());
            return;
        }
        try {
            RedisLink opened = opener.apply(uri, this::deliver);
            // Before it hears anything, see below: connected() asks the link, which knows what the server confirmed.
            link.set(opened);
            if (closed) {
                // close() ran while this attempt connected and found nothing to close yet.
                disconnect();
                return;
            }
            // Read only now: a handler that is added meanwhile finds the link, or is among these.
            opened.subscribe(handlers.keySet());
        } catch (RuntimeException | LinkageError e) {
            failed(uri, e);
            return;
        }
        log.info("Connected to the Redis bus at {}", redact(uri));
    }

    private void failed(@NotNull String uri, @NotNull Throwable error) {
        disconnect();
        if (closed) {
            log.debug("Not connecting to Redis, shutting down: {}", failure(uri, error));
            return;
        }
        LinkageError mismatch = mismatch(error);
        if (mismatch != null) {
            log.warn("Not using Redis at {}: Hawkeye's Redis client does not fit the libraries of this server. Jobs "
                    + "arrive by polling. Please report this with the server's version", redact(uri),
                    RedactedErrors.safe(mismatch, redactor(uri)));
            return;
        }
        log.warn("Could not connect to Redis at {} (retrying in {} s; jobs still arrive by polling): {}",
                redact(uri), RETRY_SECONDS, failure(uri, error));
        try {
            executors.maintenance().schedule(this::connectLater, RETRY_SECONDS, TimeUnit.SECONDS);
        } catch (RejectedExecutionException rejected) {
            log.debug("Not retrying Redis: shutting down");
        }
    }

    /** The missing or changed class or method behind a failure, which can come wrapped from a Netty thread. */
    private static @Nullable LinkageError mismatch(@NotNull Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof LinkageError linkage) {
                return linkage;
            }
        }
        return null;
    }

    /** Hands a connection attempt to the dispatch thread. */
    private void connectLater() {
        try {
            dispatch.execute(this::connect);
        } catch (RejectedExecutionException e) {
            log.debug("Not connecting to Redis: shutting down");
        }
    }

    private void deliver(@NotNull String channel, @NotNull String message) {
        List<Consumer<String>> listeners = handlers.get(channel);
        if (listeners == null) {
            return;
        }
        try {
            dispatch.execute(() -> listeners.forEach(listener -> {
                try {
                    listener.accept(message);
                } catch (RuntimeException e) {
                    log.warn("A bus handler for {} failed", channel, e);
                }
            }));
        } catch (RejectedExecutionException e) {
            log.debug("Dropped a bus message while shutting down");
        }
    }

    private void disconnect() {
        RedisLink current = link.getAndSet(null);
        if (current != null) {
            current.close();
        }
    }

    private @NotNull String prefixed(@NotNull String channel) {
        return configProvider.get().network().channel() + ":" + channel;
    }

    /**
     * Why connecting failed, without the URI's credentials: Lettuce reads the URI with {@code URI.create},
     * whose message for a malformed URI quotes all of it.
     *
     * @param uri   the resolved URI
     * @param error what connecting threw
     * @return the message, with the URI, its user info, user and password replaced by {@link Redactor#MASK}
     */
    public static @NotNull String failure(@NotNull String uri, @NotNull Throwable error) {
        return redactor(uri).scrub(Objects.requireNonNullElse(error.getMessage(), error.getClass().getName()));
    }

    private static @NotNull Redactor redactor(@NotNull String uri) {
        List<String> secrets = new ArrayList<>(List.of(uri));
        int at = uri.lastIndexOf('@');
        int scheme = uri.indexOf("://");
        if (at > 0) {
            String userInfo = uri.substring(scheme > 0 && scheme + 3 <= at ? scheme + 3 : 0, at);
            secrets.add(userInfo);
            int colon = userInfo.indexOf(':');
            if (colon >= 0) {
                secrets.add(userInfo.substring(0, colon));
                secrets.add(userInfo.substring(colon + 1));
            }
        }
        return Redactor.of(secrets, List.of());
    }

    /**
     * The URI for the log: the user info is replaced by {@code ***}.
     *
     * @param uri the resolved URI
     * @return e.g. {@code redis://***@cache.example:6379}
     */
    public static @NotNull String redact(@NotNull String uri) {
        int at = uri.lastIndexOf('@');
        int scheme = uri.indexOf("://");
        if (at < 0) {
            return uri;
        }
        return (scheme > 0 && scheme + 3 <= at ? uri.substring(0, scheme + 3) : "") + "***" + uri.substring(at);
    }
}
