package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.spool.EventSpool;
import gg.moonrise.hawkeye.core.queue.spool.SpoolBacklog;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.DatabaseFactory;
import gg.moonrise.hawkeye.core.storage.benchmark.BenchResults;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.lang.management.ThreadMXBean;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * Opt-in ({@code HAWKEYE_BENCH_WRITER=<report file>}): what the writer costs while the database cannot take events, with a
 * full batch queued. Two cases: the database not ready yet, and every insert failing. Per case it reports the
 * writer thread's CPU milliseconds per second, its attempts per second (failing case) and the game thread's cost
 * of {@link EventQueue#offer} meanwhile, as medians of {@link #REPEATS} windows of {@link #WINDOW_MILLIS}.
 * Appends one parseable line starting with {@code writerOutage} to the report file.
 */
@Slf4j
@EnabledIfEnvironmentVariable(named = "HAWKEYE_BENCH_WRITER", matches = ".+")
public class WriterOutageBenchmark {

    private static final int REPEATS = 5;
    private static final long WINDOW_MILLIS = 2_000;
    private static final int OFFERS = 200_000;
    private static final String TRIGGER = "writer_bench_fail";

    @Test
    public void writerCostDuringAnOutage() throws Exception {
        MockBukkit.mock();
        try {
            TestHawkeyePlugin plugin = TestPlugins.load();
            StorageState.Ready ready = TestPlugins.awaitStorage();
            TestPlugins.flush();
            HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
            StorageManager connecting = new StorageManager(plugin, config, TestPlugins.bean(DatabaseFactory.class),
                    TestPlugins.bean(DictionaryRepository.class), TestPlugins.bean(ActorRepository.class),
                    TestPlugins.bean(ServerRepository.class), TestPlugins.bean(HawkeyeExecutors.class),
                    TestPlugins.bean(Clock.class));
            Window notReady = median(() -> window(connecting, config));

            Database database = ready.home().database();
            execute(database, "CREATE TRIGGER " + TRIGGER + " BEFORE INSERT ON " + database.sql().tables().event()
                    + " BEGIN SELECT RAISE(ABORT, 'writer bench'); END");
            Window failing;
            try {
                failing = median(() -> window(TestPlugins.bean(StorageManager.class), config));
            } finally {
                execute(database, "DROP TRIGGER IF EXISTS " + TRIGGER);
            }
            String line = "writerOutage notReadyCpuMsPerSec=" + fmt(notReady.cpuMsPerSec()) + " notReadyOfferNs="
                    + fmt(notReady.offerNs()) + " failingCpuMsPerSec=" + fmt(failing.cpuMsPerSec())
                    + " failingAttemptsPerSec=" + fmt(failing.attemptsPerSec()) + " failingOfferNs="
                    + fmt(failing.offerNs());
            log.info(line);
            Files.writeString(Path.of(System.getenv("HAWKEYE_BENCH_WRITER")), line + System.lineSeparator(),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } finally {
            MockBukkit.unmock();
        }
    }

    /** One window on a fresh writer and queue: a failed (or impossible) first attempt, then a full batch. */
    private static @NotNull Window window(@NotNull StorageManager storage, @NotNull HawkeyeConfigProvider config)
            throws Exception {
        EventQueue queue = new EventQueue(config);
        EventWriter writer = new EventWriter(queue, storage, TestPlugins.bean(EventStore.class),
                new SpoolBacklog(TestPlugins.bean(EventSpool.class)),
                TestPlugins.bean(EventClock.class), config);
        Set<Thread> before = writerThreads();
        writer.onEnable();
        Set<Thread> started = writerThreads();
        started.removeAll(before);
        Thread thread = started.iterator().next();
        try {
            queue.offer(placed(0));
            writer.flush().get(20, TimeUnit.SECONDS);
            for (int i = 0; i < config.get().writer().batchSize(); i++) {
                queue.offer(placed(i));
            }
            Thread.sleep(300);
            ThreadMXBean threads = ManagementFactory.getThreadMXBean();
            long cpu = threads.getThreadCpuTime(thread.threadId());
            long attempts = writer.stats().failures();
            long start = System.nanoTime();
            Thread.sleep(WINDOW_MILLIS);
            double seconds = (System.nanoTime() - start) / 1e9;
            double cpuMs = (threads.getThreadCpuTime(thread.threadId()) - cpu) / 1e6;
            double attemptsPerSec = (writer.stats().failures() - attempts) / seconds;
            PendingEvent event = placed(1);
            long offerStart = System.nanoTime();
            for (int i = 0; i < OFFERS; i++) {
                queue.offer(event);
            }
            double offerNs = (double) (System.nanoTime() - offerStart) / OFFERS;
            return new Window(cpuMs / seconds, attemptsPerSec, offerNs);
        } finally {
            writer.onDisable();
        }
    }

    private static @NotNull Window median(@NotNull WindowRun run) throws Exception {
        run.run();
        List<Window> windows = new ArrayList<>();
        for (int i = 0; i < BenchResults.rounds(REPEATS); i++) {
            windows.add(run.run());
        }
        return new Window(median(windows.stream().map(Window::cpuMsPerSec).toList()),
                median(windows.stream().map(Window::attemptsPerSec).toList()),
                median(windows.stream().map(Window::offerNs).toList()));
    }

    private static double median(@NotNull List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        return sorted.get(sorted.size() / 2);
    }

    private static @NotNull String fmt(double value) {
        return String.format("%.1f", value);
    }

    private static @NotNull Set<Thread> writerThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith("Hawkeye-Writer")).collect(Collectors.toSet());
    }

    private static @NotNull PendingEvent placed(int x) {
        return new PendingEvent(TestPlugins.bean(EventClock.class).next(), "world", BlockPositions.pack(x, 64, 0),
                Actors.NATURE, Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, null);
    }

    private static void execute(@NotNull Database database, @NotNull String statementSql) throws SQLException {
        database.transaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(statementSql);
            }
            return null;
        });
    }

    /** One measured window. */
    private record Window(double cpuMsPerSec, double attemptsPerSec, double offerNs) {
    }

    /** Runs one window. */
    @FunctionalInterface
    private interface WindowRun {
        @NotNull Window run() throws Exception;
    }
}
