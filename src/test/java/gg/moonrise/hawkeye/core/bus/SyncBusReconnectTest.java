package gg.moonrise.hawkeye.core.bus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.diagnostic.ConsoleLines;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import io.lettuce.core.RedisConnectionException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * Connecting to a Redis that refuses connections (port 1 on this host; no Redis is needed). Each attempt
 * creates a Lettuce client with Netty threads of its own; one that failed kept them running, two more every
 * 30 s for as long as Redis stayed down.
 */
public class SyncBusReconnectTest {

    private TestHawkeyePlugin plugin;

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        plugin = TestPlugins.load();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aFailedAttemptLeavesNoLettuceThreadsRunning() throws Exception {
        TestPlugins.writeConfig(plugin, "network:\n  bus: REDIS\n  redis-uri: redis://127.0.0.1:1\n");
        // Network settings belong to a fresh startup. Reload keeps the already running bus unchanged.
        HawkeyeConfigProvider config = new HawkeyeConfigProvider(plugin, name -> Optional.empty());
        config.load();
        long before = lettuceThreads();
        HawkeyeExecutors executors = new HawkeyeExecutors();
        SyncBus bus = new SyncBus(config, executors, name -> Optional.empty());
        try (ConsoleLines console = ConsoleLines.attach()) {
            bus.onEnable();
            awaitFailure(console);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (lettuceThreads() > before && System.nanoTime() < deadline) {
                Thread.sleep(50);
            }
            assertEquals(before, lettuceThreads(), "threads left by a failed attempt: " + lettuceThreadNames());
        } finally {
            bus.close();
            executors.shutdown();
        }
    }

    /** A handler can be added at any time, also between connecting and the first look at the handlers. */
    @Test
    public void everyHandlerHearsMessagesHoweverLateItCameAndAfterADrop() throws Exception {
        HawkeyeExecutors executors = new HawkeyeExecutors();
        try (FakeRedis redis = new FakeRedis()) {
            SyncBus bus = bus(redis.uri(), executors);
            BlockingQueue<String> heard = new LinkedBlockingQueue<>();
            bus.subscribe("early", message -> heard.add("early " + message));
            bus.tune((uri, messages) -> {
                RedisLink link = RedisLink.open(uri, messages);
                bus.subscribe("meanwhile", message -> heard.add("meanwhile " + message));
                return link;
            });
            try {
                bus.onEnable();
                await(() -> redis.listeners("hawkeye:meanwhile") == 1, "a handler added while connecting");
                bus.subscribe("late", message -> heard.add("late " + message));
                await(() -> redis.listeners("hawkeye:late") == 1, "a handler added later");
                for (String channel : List.of("early", "meanwhile", "late")) {
                    bus.publish(channel, "1");
                    assertEquals(channel + " 1", heard.poll(20, TimeUnit.SECONDS));
                }

                redis.drop();
                // Both are new at the server: the bus may not have noticed the drop of the one that publishes yet.
                await(() -> redis.connections() == 2 && bus.connected() && Stream.of("early", "meanwhile", "late")
                        .allMatch(channel -> redis.listeners("hawkeye:" + channel) == 1), "everything is back");
                bus.publish("early", "2");
                String next = heard.poll(20, TimeUnit.SECONDS);
                // Lettuce sends a message again when the connection dropped before it read the answer.
                assertEquals("early 2", "late 1".equals(next) ? heard.poll(20, TimeUnit.SECONDS) : next);
            } finally {
                bus.close();
            }
            await(() -> redis.connections() == 0, "both connections are closed");
        } finally {
            executors.shutdown();
        }
    }

    /** Trying again helps when Redis is down, not when a class is missing. */
    @Test
    public void aClientThatDoesNotFitTheServerIsReportedAndNotTriedAgain() throws Exception {
        NoClassDefFoundError missing = new NoClassDefFoundError("io/netty/channel/epoll/EpollIoHandler");
        assertEquals("Not using Redis at redis://***@localhost:1", failedAttempt(missing, 0));
        assertEquals("Not using Redis at redis://***@localhost:1",
                failedAttempt(new RedisConnectionException("Unable to connect", new NoSuchMethodError("read")), 0));
        assertEquals("Could not connect to Redis at redis://***@localhost:1",
                failedAttempt(new RedisConnectionException("Unable to connect"), 1));
    }

    /** Checks how many attempts follow one that failed, and returns how its line begins. */
    private @NotNull String failedAttempt(@NotNull Throwable failure, int retries) throws Exception {
        HawkeyeExecutors executors = new HawkeyeExecutors();
        SyncBus bus = bus("redis://alexander:hunter2@localhost:1", executors);
        AtomicReference<BiConsumer<String, String>> received = new AtomicReference<>();
        CountDownLatch over = new CountDownLatch(1);
        bus.subscribe("over", message -> over.countDown());
        bus.tune((uri, messages) -> {
            received.set(messages);
            if (failure instanceof Error error) {
                throw error;
            }
            throw (RuntimeException) failure;
        });
        try (ConsoleLines console = ConsoleLines.attach()) {
            bus.onEnable();
            await(() -> received.get() != null, "an attempt");
            // Heard on the bus's own thread, so after the attempt.
            received.get().accept("hawkeye:over", "");
            assertTrue(over.await(20, TimeUnit.SECONDS));
            assertEquals(retries, executors.maintenance().shutdownNow().size());
            List<LogEvent> lines = console.of(SyncBus.class.getName());
            assertEquals(1, lines.size());
            assertEquals(Level.WARN, lines.getFirst().getLevel());
            String text = lines.getFirst().getMessage().getFormattedMessage();
            assertFalse(text.contains("hunter2") || text.contains("alexander"), text);
            return text.substring(0, text.indexOf(":1") + 2);
        } finally {
            bus.close();
            executors.shutdown();
        }
    }

    @Test
    public void aBusThatIsClosedWhileItConnectsKeepsNothingOpen() throws Exception {
        HawkeyeExecutors executors = new HawkeyeExecutors();
        try (FakeRedis redis = new FakeRedis()) {
            long before = lettuceThreads();
            SyncBus bus = bus(redis.uri(), executors);
            CountDownLatch opened = new CountDownLatch(1);
            bus.tune((uri, messages) -> {
                RedisLink link = RedisLink.open(uri, messages);
                bus.close();
                opened.countDown();
                return link;
            });
            bus.onEnable();
            assertTrue(opened.await(20, TimeUnit.SECONDS));
            await(() -> redis.connections() == 0 && lettuceThreads() <= before, "the connection is closed again");
            assertFalse(bus.connected());
        } finally {
            executors.shutdown();
        }
    }

    private @NotNull SyncBus bus(@NotNull String uri, @NotNull HawkeyeExecutors executors) {
        TestPlugins.writeConfig(plugin, "network:\n  bus: REDIS\n  redis-uri: " + uri + "\n");
        HawkeyeConfigProvider config = new HawkeyeConfigProvider(plugin, name -> Optional.empty());
        config.load();
        return new SyncBus(config, executors, name -> Optional.empty());
    }

    private static void await(@NotNull BooleanSupplier condition, @NotNull String what) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, what);
            Thread.sleep(10);
        }
    }

    private static void awaitFailure(@NotNull ConsoleLines console) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            if (console.of(SyncBus.class.getName()).stream()
                    .anyMatch(event -> event.getMessage().getFormattedMessage().startsWith("Could not connect"))) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("no failed attempt was logged");
    }

    private static long lettuceThreads() {
        return lettuceThreadNames().size();
    }

    private static @NotNull List<String> lettuceThreadNames() {
        return Thread.getAllStackTraces().keySet().stream().filter(Thread::isAlive).map(Thread::getName)
                .filter(name -> name.startsWith("lettuce-")).toList();
    }
}
