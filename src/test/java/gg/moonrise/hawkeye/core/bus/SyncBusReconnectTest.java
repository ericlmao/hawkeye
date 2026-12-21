package gg.moonrise.hawkeye.core.bus;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.diagnostic.ConsoleLines;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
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
