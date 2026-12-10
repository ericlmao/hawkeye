package gg.moonrise.hawkeye.core.bus;

import gg.moonrise.hawkeye.config.env.Environment;
import gg.moonrise.hawkeye.config.file.NetworkSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.util.redact.Redactor;
import gg.moonrise.moss.spring.Enableable;
import gg.moonrise.moss.spring.SpringComponent;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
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
 * timeout, which must not stall the maintenance thread's heartbeats and job polls. A failed attempt shuts its
 * client down, with its Netty threads, before the next one 30 s later.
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
    private volatile RedisClient client;
    private volatile StatefulRedisConnection<String, String> publisher;
    private volatile StatefulRedisPubSubConnection<String, String> subscriber;
    private volatile boolean closed;

    @Override
    public void onEnable() {
        if (configProvider.get().network().bus() == NetworkSettings.BusType.REDIS) {
            connectLater();
        }
    }

    /**
     * Whether messages currently travel over Redis.
     *
     * @return {@code true} while connected
     */
    public boolean connected() {
        StatefulRedisConnection<String, String> connection = publisher;
        return connection != null && connection.isOpen();
    }

    /**
     * Publishes a message; does nothing without a connected bus.
     *
     * @param channel the channel name without the configured prefix
     * @param message the message
     */
    public void publish(@NotNull String channel, @NotNull String message) {
        StatefulRedisConnection<String, String> connection = publisher;
        if (connection != null && connection.isOpen()) {
            connection.async().publish(prefixed(channel), message).exceptionally(error -> {
                log.debug("Could not publish to {}", channel, error);
                return 0L;
            });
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
        StatefulRedisPubSubConnection<String, String> connection = subscriber;
        if (connection != null && connection.isOpen()) {
            connection.async().subscribe(prefixed(channel));
        }
    }

    /** Closes the Redis connections. */
    @PreDestroy
    public void close() {
        closed = true;
        dispatch.shutdownNow();
        closeQuietly();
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
        RedisClient redis = null;
        StatefulRedisPubSubConnection<String, String> pubSub = null;
        try {
            redis = RedisClient.create(uri);
            pubSub = redis.connectPubSub();
            pubSub.addListener(new RedisPubSubAdapter<>() {
                @Override
                public void message(String channel, String message) {
                    deliver(channel, message);
                }
            });
            if (!handlers.isEmpty()) {
                pubSub.sync().subscribe(handlers.keySet().toArray(String[]::new));
            }
            client = redis;
            subscriber = pubSub;
            publisher = redis.connect();
            log.info("Connected to the Redis bus at {}", redact(uri));
            if (closed) {
                // close() ran while this attempt connected and found nothing to close yet.
                closeQuietly();
            }
        } catch (RuntimeException e) {
            // Connecting can fail before the fields hold this attempt's client, which owns Netty threads.
            boolean held = redis == client;
            closeQuietly();
            if (!held) {
                close(null, pubSub, redis);
            }
            log.warn("Could not connect to Redis at {} (retrying in {} s; jobs still arrive by polling): {}",
                    redact(uri), RETRY_SECONDS, failure(uri, e));
            try {
                executors.maintenance().schedule(this::connectLater, RETRY_SECONDS, TimeUnit.SECONDS);
            } catch (RejectedExecutionException rejected) {
                log.debug("Not retrying Redis: shutting down");
            }
        }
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

    private void closeQuietly() {
        StatefulRedisConnection<String, String> pub = publisher;
        StatefulRedisPubSubConnection<String, String> sub = subscriber;
        RedisClient redis = client;
        publisher = null;
        subscriber = null;
        client = null;
        close(pub, sub, redis);
    }

    /** Closes connections and shuts a client down (Lettuce waits at most 2 s, with no quiet period). */
    private static void close(@Nullable StatefulRedisConnection<String, String> pub,
            @Nullable StatefulRedisPubSubConnection<String, String> sub, @Nullable RedisClient redis) {
        try {
            if (pub != null) {
                pub.close();
            }
            if (sub != null) {
                sub.close();
            }
        } catch (RuntimeException e) {
            log.debug("Closing the Redis bus failed", e);
        }
        try {
            if (redis != null) {
                redis.shutdown();
            }
        } catch (RuntimeException e) {
            log.debug("Shutting the Redis client down failed", e);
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
        return Redactor.of(secrets, List.of())
                .scrub(Objects.requireNonNullElse(error.getMessage(), error.getClass().getName()));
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
