package gg.moonrise.hawkeye.core.bus;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import io.lettuce.core.resource.ClientResources;
import io.netty.resolver.DefaultAddressResolverGroup;
import java.util.Collection;
import java.util.concurrent.TimeUnit;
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

    /** Netty threads that do not end sooner are left to themselves. */
    private static final long SHUTDOWN_SECONDS = 2;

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
        });
        publisher = client.connect();
    }

    boolean isOpen() {
        return publisher != null && publisher.isOpen();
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

    /** Closes the connections and ends the threads. Each step is tried whatever became of the one before. */
    void close() {
        if (publisher != null) {
            quietly(publisher::close);
        }
        if (subscriber != null) {
            quietly(subscriber::close);
        }
        if (client != null) {
            quietly(() -> client.shutdown(0, SHUTDOWN_SECONDS, TimeUnit.SECONDS));
        }
        if (resources != null) {
            quietly(() -> resources.shutdown(0, SHUTDOWN_SECONDS, TimeUnit.SECONDS)
                    .awaitUninterruptibly(SHUTDOWN_SECONDS, TimeUnit.SECONDS));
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
