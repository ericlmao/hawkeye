package gg.moonrise.hawkeye.core.service.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.env.Environment;
import gg.moonrise.hawkeye.config.file.HawkeyeConfig;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.config.provider.ReloadResult;
import gg.moonrise.hawkeye.support.HeldEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

/** Reloads that overlap, are refused, crash or meet the end of the server, with one held up as on a slow disk. */
public final class ConfigReloadServiceTest {

    private static final int DEFAULT_PAGE_SIZE = new HawkeyeConfig().lookup().pageSize();

    private final HeldEnvironment disk = new HeldEnvironment();
    private JavaPlugin plugin;
    private HawkeyeConfigProvider config;
    private ConfigReloadService service;

    @BeforeEach
    public void setUp() throws IOException {
        MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin("Hawkeye");
        start(disk);
        disk.hold();
    }

    @AfterEach
    public void tearDown() {
        disk.close();
        service.shutdown();
        MockBukkit.unmock();
    }

    @Test
    public void aRequestDuringAReloadReadsTheFilesAgainAndOneTooManyIsRefusedAtOnce() throws Exception {
        writePageSize(20);
        CompletableFuture<ReloadResult> running = service.reload();
        disk.awaitHeld();
        writePageSize(30);
        List<CompletableFuture<ReloadResult>> waiting = new ArrayList<>();
        for (int i = 0; i < ConfigReloadService.MAX_WAITING; i++) {
            waiting.add(service.reload());
        }
        ReloadResult.Failed refused = assertInstanceOf(ReloadResult.Failed.class, service.reload().getNow(null));
        assertTrue(refused.reason().contains("too many"), refused.reason());
        assertFalse(running.isDone(), "answered before the values are active");
        assertEquals(DEFAULT_PAGE_SIZE, config.get().lookup().pageSize(), "active before all is read");

        disk.release();
        assertInstanceOf(ReloadResult.Reloaded.class, outcome(running));
        for (CompletableFuture<ReloadResult> request : waiting) {
            assertInstanceOf(ReloadResult.Reloaded.class, outcome(request));
        }
        assertEquals(30, config.get().lookup().pageSize(), "the edit made during the first reload is lost");
    }

    @Test
    public void stoppingWaitsForTheRunningReloadAndAnswersEveryOtherOne() throws Exception {
        writePageSize(20);
        CompletableFuture<ReloadResult> running = service.reload();
        disk.awaitHeld();
        CompletableFuture<ReloadResult> waiting = service.reload();
        Thread stop = Thread.ofPlatform().start(service::shutdown);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!(service.reload().getNow(null) instanceof ReloadResult.Failed failed
                && failed.reason().contains("shutting down"))) {
            assertTrue(System.nanoTime() < deadline, "requests are still taken");
            Thread.onSpinWait();
        }
        while (stop.isAlive() && stop.getState() != Thread.State.TIMED_WAITING) {
            assertTrue(System.nanoTime() < deadline, "neither waits nor ends");
            Thread.onSpinWait();
        }
        assertEquals(Thread.State.TIMED_WAITING, stop.getState(), "a file may be half written; not waited for forever");

        disk.release();
        stop.join(TimeUnit.SECONDS.toMillis(20));
        assertFalse(stop.isAlive());
        for (CompletableFuture<ReloadResult> request : List.of(running, waiting)) {
            ReloadResult.Failed dropped = assertInstanceOf(ReloadResult.Failed.class, outcome(request));
            assertTrue(dropped.reason().contains("shutting down"), dropped.reason());
        }
        assertEquals(DEFAULT_PAGE_SIZE, config.get().lookup().pageSize(), "published after the plugin stopped");
    }

    @Test
    public void aReloadThatCrashesIsAnsweredToo() throws Exception {
        start(name -> {
            throw new NoClassDefFoundError(name);
        });
        writePageSize(20);
        ReloadResult.Failed failed = assertInstanceOf(ReloadResult.Failed.class, outcome(service.reload()));
        assertTrue(failed.reason().contains("NoClassDefFoundError"), failed.reason());
        assertEquals(DEFAULT_PAGE_SIZE, config.get().lookup().pageSize());
    }

    private void start(@NotNull Environment environment) {
        config = new HawkeyeConfigProvider(plugin, environment);
        config.load();
        service = new ConfigReloadService(config);
    }

    private void writePageSize(int size) throws IOException {
        Files.writeString(plugin.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE),
                HeldEnvironment.CONFIG + "lookup:\n  page-size: " + size + "\n");
    }

    private static @NotNull ReloadResult outcome(@NotNull CompletableFuture<ReloadResult> request) throws Exception {
        return request.get(20, TimeUnit.SECONDS);
    }
}
