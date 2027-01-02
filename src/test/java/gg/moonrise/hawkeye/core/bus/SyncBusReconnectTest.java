package gg.moonrise.hawkeye.core.bus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.diagnostic.ConsoleLines;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import io.lettuce.core.RedisConnectionException;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.config.Configurator;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * Connecting to a Redis that refuses connections (port 1 on this host; no Redis is needed). Each attempt
 * creates a Lettuce client with Netty threads of its own; one that failed kept them running, two more every
 * 30 s for as long as Redis stayed down.
 */
public class SyncBusReconnectTest {

    private static final String CREDENTIALS = "redis://alexander:hunter2@localhost:1";

    private JavaPlugin plugin;

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        // The bus needs only its settings: no plugin context or database.
        plugin = MockBukkit.createMockPlugin("Hawkeye");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aFailedAttemptLeavesNoLettuceThreadsRunning() throws Exception {
        long before = lettuceThreads();
        HawkeyeExecutors executors = new HawkeyeExecutors();
        SyncBus bus = bus("redis://127.0.0.1:1", executors);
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

                redis.refuse("refused");
                bus.publish("early", "refused");
                bus.publish("early", "next");
                assertEquals("early next", heard.poll(20, TimeUnit.SECONDS), "the server refused the one before");
                assertEquals(2, redis.accepted(), "still the first two connections");

                redis.drop();
                // Both are new at the server: the bus may not have noticed the drop of the one that publishes yet.
                await(() -> redis.connections() == 2 && bus.connected() && Stream.of("early", "meanwhile", "late")
                        .allMatch(channel -> redis.listeners("hawkeye:" + channel) == 1), "everything is back");
                bus.publish("early", "2");
                String next = heard.poll(20, TimeUnit.SECONDS);
                // Lettuce sends a message again when the connection dropped before it read the answer.
                assertEquals("early 2", "early next".equals(next) ? heard.poll(20, TimeUnit.SECONDS) : next);
                // The error was read before the drop, so a second attempt would have come before this message.
                assertEquals(1, redis.refused(), "a refused message is not sent again");
            } finally {
                bus.close();
            }
            await(() -> redis.connections() == 0, "both connections are closed");
        } finally {
            executors.shutdown();
        }
    }

    /** Redis sends a message to who listens at that moment: one that is published too early is lost without a trace. */
    @Test
    public void aBusIsConnectedOnlyWhileTheServerSendsItTheMessagesOfEveryHandler() throws Exception {
        HawkeyeExecutors executors = new HawkeyeExecutors();
        try (FakeRedis redis = new FakeRedis()) {
            SyncBus bus = bus(redis.uri(), executors);
            BlockingQueue<String> heard = new LinkedBlockingQueue<>();
            bus.subscribe("early", message -> heard.add("early " + message));
            try {
                redis.holdSubscriptions();
                bus.onEnable();
                await(() -> redis.waiting() == 1, "the bus subscribes");
                assertFalse(bus.connected(), "both connections are open, but nothing would arrive");
                bus.subscribe("meanwhile", message -> heard.add("meanwhile " + message));
                redis.answerSubscriptions();
                await(bus::connected, "connected");
                bus.publish("meanwhile", "1");
                assertEquals("meanwhile 1", heard.poll(20, TimeUnit.SECONDS));
                bus.publish("early", "1");
                assertEquals("early 1", heard.poll(20, TimeUnit.SECONDS));

                redis.holdSubscriptions();
                bus.subscribe("late", message -> heard.add("late " + message));
                assertFalse(bus.connected(), "one more handler");
                redis.answerSubscriptions();
                await(bus::connected, "connected with the late handler");

                redis.holdSubscriptions();
                redis.drop();
                await(() -> redis.waiting() == 1, "Lettuce subscribes again");
                int published = redis.published();
                await(() -> {
                    bus.publish("nobody", "");
                    return redis.published() > published;
                }, "the connection that publishes is back as well");
                assertFalse(bus.connected(), "back, but not listening yet");
                redis.answerSubscriptions();
                await(bus::connected, "connected again");
                bus.publish("late", "2");
                assertEquals("late 2", heard.poll(20, TimeUnit.SECONDS));

                bus.close();
                assertFalse(bus.connected(), "closed");
            } finally {
                bus.close();
            }

            SyncBus stopped = bus(redis.uri(), executors);
            stopped.subscribe("early", message -> heard.add("stopped"));
            redis.holdSubscriptions();
            stopped.onEnable();
            await(() -> redis.waiting() == 1, "the other bus subscribes");
            stopped.close();
            redis.answerSubscriptions();
            await(() -> redis.connections() == 0, "closed while it waited for the answer");
            assertFalse(stopped.connected());
        } finally {
            executors.shutdown();
        }
    }

    /** Trying again helps when Redis is down, not when a class is missing. */
    @Test
    public void aClientThatDoesNotFitTheServerIsReportedAndNotTriedAgain() throws Exception {
        NoClassDefFoundError missing = new NoClassDefFoundError("io/netty/channel/epoll/EpollIoHandler");
        assertEquals("Not using Redis at redis://***@localhost:1", failedAttempt(missing, 0));
        // With the URI in it, which no such error is known to have.
        assertEquals("Not using Redis at redis://***@localhost:1",
                failedAttempt(new RedisConnectionException("Unable to connect", new NoSuchMethodError("read of "
                        + CREDENTIALS)), 0));
        assertEquals("Could not connect to Redis at redis://***@localhost:1",
                failedAttempt(new RedisConnectionException("Unable to connect"), 1));
    }

    /** The one line that the console does not show by default: of an attempt that fails because the server stops. */
    @Test
    public void anAttemptThatFailsWhileTheServerStopsShowsNoCredentialsEither() throws Exception {
        String logger = SyncBus.class.getName();
        Level before = LogManager.getLogger(logger).getLevel();
        HawkeyeExecutors executors = new HawkeyeExecutors();
        Configurator.setLevel(logger, Level.DEBUG);
        try (ConsoleLines console = ConsoleLines.attach()) {
            for (Throwable failure : List.of(new IllegalArgumentException("Malformed escape pair: " + CREDENTIALS),
                    new NoSuchMethodError("read of " + CREDENTIALS))) {
                int lines = console.of(logger).size();
                SyncBus bus = bus(CREDENTIALS, executors);
                bus.tune((uri, messages) -> {
                    bus.close();
                    return fail(failure);
                });
                bus.onEnable();
                await(() -> console.of(logger).size() > lines, "a line");
                assertEquals("Not connecting to Redis, shutting down", console.of(logger).getLast().getMessage()
                        .getFormattedMessage().split(":")[0]);
                assertNoCredentials(console.of(logger).getLast());
            }
        } finally {
            Configurator.setLevel(logger, before);
            executors.shutdown();
        }
    }

    private static @NotNull RedisLink fail(@NotNull Throwable failure) {
        if (failure instanceof Error error) {
            throw error;
        }
        throw (RuntimeException) failure;
    }

    private static void assertNoCredentials(@NotNull LogEvent line) {
        StringWriter text = new StringWriter();
        text.append(line.getMessage().getFormattedMessage());
        if (line.getThrown() != null) {
            line.getThrown().printStackTrace(new PrintWriter(text, true));
        }
        assertFalse(text.toString().contains("hunter2") || text.toString().contains("alexander"), text.toString());
    }

    /** Checks how many attempts follow one that failed, and returns how its line begins. */
    private @NotNull String failedAttempt(@NotNull Throwable failure, int retries) throws Exception {
        HawkeyeExecutors executors = new HawkeyeExecutors();
        SyncBus bus = bus(CREDENTIALS, executors);
        AtomicReference<BiConsumer<String, String>> received = new AtomicReference<>();
        CountDownLatch over = new CountDownLatch(1);
        bus.subscribe("over", message -> over.countDown());
        bus.tune((uri, messages) -> {
            received.set(messages);
            return fail(failure);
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
            assertNoCredentials(lines.getFirst());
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

    /**
     * Netty's threads look host names up and wait for the system's answer, which can take minutes. A server that stops
     * must not wait for that, and a thread that is told to stop while it closes must not forget it. A handler that does
     * not return holds such a thread up just the same.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void closingDoesNotWaitForANettyThreadThatIsHeldUp(boolean interrupted) throws Exception {
        long before = lettuceThreads();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch free = new CountDownLatch(1);
        try (FakeRedis redis = new FakeRedis()) {
            RedisLink link = RedisLink.open(redis.uri(), (channel, message) -> {
                held.countDown();
                try {
                    free.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            link.subscribe(List.of("jobs"));
            link.publish("jobs", "1");
            assertTrue(held.await(20, TimeUnit.SECONDS));

            AtomicBoolean flag = new AtomicBoolean();
            Thread stopping = Thread.ofPlatform().daemon().start(() -> {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
                link.close();
                flag.set(Thread.currentThread().isInterrupted());
            });
            assertTrue(stopping.join(Duration.ofSeconds(20)), "still closing");
            assertEquals(interrupted, flag.get(), "the interrupt is kept");
            assertTrue(Thread.getAllStackTraces().keySet().stream()
                    .filter(thread -> thread.getName().startsWith("lettuce-")).allMatch(Thread::isDaemon));

            free.countDown();
            await(() -> redis.connections() == 0 && lettuceThreads() <= before, "it ends once it is free");
            assertEquals(2, redis.accepted(), "a closed link does not connect again");
        } finally {
            free.countDown();
        }
    }

    private @NotNull SyncBus bus(@NotNull String uri, @NotNull HawkeyeExecutors executors) throws IOException {
        Files.createDirectories(plugin.getDataPath());
        Files.writeString(plugin.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE),
                "network:\n  bus: REDIS\n  redis-uri: " + uri + "\n");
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
