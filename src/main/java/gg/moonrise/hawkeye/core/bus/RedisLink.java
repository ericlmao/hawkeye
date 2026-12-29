package gg.moonrise.hawkeye.core.bus;

import io.lettuce.core.RedisChannelHandler;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionStateListener;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import io.lettuce.core.resource.ClientResources;
import io.netty.resolver.DefaultAddressResolverGroup;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The two connections to a Redis server, one that publishes and one that listens, with the client and the Netty
 * threads they run on. Either all of it is there or none: {@link #open} takes down what it had when a step fails.
 *
 * <p>Netty comes from the server, whose classes win over the ones Lettuce asks for: 4.1.97 on Paper 1.21.1 up to 4.2 on
 * the newest. So this uses a Lettuce that runs on both. {@code netty-resolver-dns} alone is not the server's but
 * Lettuce's own, of another version than the Netty around it, so host names are looked up by the JVM instead.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class RedisLink {

    /** How long {@link #close} waits for the client, and then for the Netty threads. */
    private static final long SHUTDOWN_SECONDS = 2;

    /** The channels the server confirmed since the connection that listens was opened last. */
    private final Set<String> confirmed = ConcurrentHashMap.newKeySet();
    private @Nullable ClientResources resources;
    private @Nullable RedisClient client;
    private @Nullable StatefulRedisPubSubConnection<String, String> subscriber;
    private @Nullable StatefulRedisConnection<String, String> publisher;

    /**
     * Connects. A connection that drops later is opened again by Lettuce, with its subscriptions.
     *
     * @param uri      the Redis URI, with its credentials
     * @param messages hears every message as channel and text, on a Netty thread it must not hold up
     * @return the open link
     */
    static @NotNull RedisLink open(@NotNull String uri, @NotNull BiConsumer<String, String> messages) {
        RedisLink link = new RedisLink();
        try {
            link.connect(uri, messages);
            return link;
        } catch (Throwable e) {
            // An error too: the threads outlive it, and nobody else knows of them.
            link.close();
            throw e;
        }
    }

    private void connect(@NotNull String uri, @NotNull BiConsumer<String, String> messages) {
        resources = ClientResources.builder().addressResolverGroup(DefaultAddressResolverGroup.INSTANCE).build();
        client = RedisClient.create(resources, uri);
        subscriber = client.connectPubSub();
        subscriber.addListener(new RedisPubSubAdapter<>() {
            @Override
            public void message(String channel, String message) {
                messages.accept(channel, message);
            }

            @Override
            public void subscribed(String channel, long count) {
                confirmed.add(channel);
            }
        });
        subscriber.addListener(new RedisConnectionStateListener() {
            @Override
            public void onRedisDisconnected(RedisChannelHandler<?, ?> connection) {
                // Told before Lettuce connects again, and with that subscribes again.
                confirmed.clear();
            }
        });
        publisher = client.connect();
    }

    private boolean isOpen() {
        return publisher != null && publisher.isOpen();
    }

    /**
     * Whether both connections are open and the server has confirmed that it sends the messages of some channels, so
     * that one published from now on arrives.
     */
    boolean hears(@NotNull Collection<String> channels) {
        return isOpen() && subscriber != null && subscriber.isOpen() && confirmed.containsAll(channels);
    }

    /**
     * Sends a message without waiting for it. It is dropped while the connection is down, and can arrive twice when the
     * connection drops before the answer to it: Lettuce then sends it again.
     */
    void publish(@NotNull String channel, @NotNull String message) {
        if (isOpen()) {
            publisher.async().publish(channel, message).exceptionally(error -> {
                log.debug("Could not publish to {}", channel, error);
                return 0L;
            });
        }
    }

    /** Listens to channels, some of which may be known already, and waits for the server to confirm it. */
    void subscribe(@NotNull Collection<String> channels) {
        if (subscriber != null && !channels.isEmpty()) {
            subscriber.sync().subscribe(channels.toArray(String[]::new));
        }
    }

    /** Listens to one more channel without waiting. While the connection is down this is done once it is back. */
    void subscribeLater(@NotNull String channel) {
        if (subscriber != null) {
            subscriber.async().subscribe(channel);
        }
    }

    /**
     * Closes the connections for good and ends the threads. Each step is tried whatever became of the one before.
     *
     * <p>Returns after twice {@link #SHUTDOWN_SECONDS} at most, and at once on an interrupted thread, whose flag stays
     * set. Lettuce's own {@code close} and {@code shutdown} wait without a limit, and a Netty thread that looks a host
     * name up is busy for as long as the system's lookup takes. Such a thread closes its connection and ends as soon
     * as it is free, and does not keep the JVM alive until then.
     */
    void close() {
        if (client != null) {
            // Closes both connections first, and what is still connecting.
            quietly(() -> await(client.shutdownAsync(0, SHUTDOWN_SECONDS, TimeUnit.SECONDS)));
        }
        if (resources != null) {
            quietly(() -> await(resources.shutdown(0, SHUTDOWN_SECONDS, TimeUnit.SECONDS)));
        }
    }

    private static void await(@NotNull Future<?> end) {
        try {
            end.get(SHUTDOWN_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            log.debug("The Redis connection is not closed yet", e);
        }
    }

    private static void quietly(@NotNull Runnable step) {
        try {
            step.run();
        } catch (RuntimeException | LinkageError e) {
            log.debug("Closing the Redis connection failed", e);
        }
    }
}
