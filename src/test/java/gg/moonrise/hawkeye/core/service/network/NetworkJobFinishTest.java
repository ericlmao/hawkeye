package gg.moonrise.hawkeye.core.service.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.bus.SyncBus;
import gg.moonrise.hawkeye.core.repository.network.JobRepository;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.query.QueryTargets;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.entity.job.JobKind;
import gg.moonrise.hawkeye.entity.job.JobResult;
import gg.moonrise.hawkeye.entity.job.JobStatus;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.springframework.beans.factory.BeanCreationNotAllowedException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * A job's run ends on the thread that finishes applying it, a region thread on Folia. Recording the result is
 * a database write, so it must not run there: it used to, inside the {@code complete} call of that thread.
 */
public class NetworkJobFinishTest {

    private final CountDownLatch pluginMaintenance = new CountDownLatch(1);

    @BeforeEach
    public void setUp() throws Exception {
        MockBukkit.mock();
        TestPlugins.load();
        TestPlugins.awaitStorage();
        // The plugin's own service polls on its maintenance thread: keep it from claiming this test's job.
        CountDownLatch blocked = new CountDownLatch(1);
        TestPlugins.bean(HawkeyeExecutors.class).maintenance().execute(() -> {
            blocked.countDown();
            await(pluginMaintenance);
        });
        assertTrue(blocked.await(10, TimeUnit.SECONDS));
    }

    @AfterEach
    public void tearDown() {
        pluginMaintenance.countDown();
        MockBukkit.unmock();
    }

    @Test
    public void theResultIsRecordedOffTheThreadThatEndedTheRun() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        CompletableFuture<JobResult> applying = new CompletableFuture<>();
        CountDownLatch started = new CountDownLatch(1);
        JobRunner runner = (kind, query, issuer) -> {
            started.countDown();
            return applying;
        };
        HawkeyeExecutors executors = new HawkeyeExecutors();
        NetworkJobService service = new NetworkJobService(TestPlugins.bean(StorageManager.class),
                TestPlugins.bean(QueryTargets.class), TestPlugins.bean(JobRepository.class),
                TestPlugins.bean(SyncBus.class), executors, TestPlugins.bean(HawkeyeConfigProvider.class),
                TestPlugins.bean(Clock.class),
                new StaticListableBeanFactory(Map.of("runner", runner)).getBeanProvider(JobRunner.class));
        try {
            service.dispatch(JobKind.ROLLBACK, new LookupQuery(new ServerScope.Named(Set.of("server")),
                    new Area.Everywhere(), new TimeWindow(0, System.currentTimeMillis()), Set.of("alex"), Set.of(),
                    Set.of(), Set.of(), Set.of(), RollbackState.ANY), "Alex", (server, result) -> { })
                    .get(10, TimeUnit.SECONDS);
            assertTrue(started.await(10, TimeUnit.SECONDS), "the job was claimed and run");
            long job = newestJob(ready);
            CountDownLatch maintenance = new CountDownLatch(1);
            executors.maintenance().execute(() -> await(maintenance));

            AtomicReference<JobStatus> whenEnded = new AtomicReference<>();
            Thread region = new Thread(() -> {
                applying.complete(new JobResult.Applied(1, 0, 0, 5, 0));
                whenEnded.set(status(ready, job));
            }, "Region Scheduler Thread #0");
            region.start();
            region.join(10_000);
            maintenance.countDown();

            assertEquals(JobStatus.RUNNING, whenEnded.get(), "the region thread wrote the result itself");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (status(ready, job) != JobStatus.DONE && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(JobStatus.DONE, status(ready, job));

            // A job this server was applying when it stopped is reported at the next start, not an hour later. Its last
            // claim can come after that start, and its clock may have been ahead.
            Shard home = ready.home();
            JobRepository jobs = TestPlugins.bean(JobRepository.class);
            service.onEnable();
            for (long claimedMillis : List.of(1L, System.currentTimeMillis() + TimeUnit.DAYS.toMillis(1))) {
                // At once, or this run's first poll could take it in between.
                long cut = home.database().transaction(connection -> {
                    long id = jobs.insert(connection, home.database().sql(), "server", JobKind.ROLLBACK, "creative",
                            "Alex", "v=1", 1);
                    assertTrue(jobs.claim(connection, home.database().sql(), id, "before", claimedMillis));
                    return id;
                });
                service.pollSoon();
                polled(executors);
                assertEquals(JobStatus.FAILED, status(ready, cut));
            }
        } finally {
            executors.shutdown();
        }
    }

    /** A database can take a write and lose the answer. No change may be made twice for it, and no result be lost. */
    @Test
    public void aJobRunsOnceAndKeepsItsResultWhenTheDatabaseDoesNotAnswer() throws Exception {
        StorageState.Ready ready = TestPlugins.awaitStorage();
        List<CompletableFuture<JobResult>> runs = new CopyOnWriteArrayList<>();
        List<String> asked = new CopyOnWriteArrayList<>();
        JobRunner runner = (kind, query, issuer) -> {
            asked.add(kind + " " + issuer);
            CompletableFuture<JobResult> run = new CompletableFuture<>();
            runs.add(run);
            return run;
        };
        List<JobResult> told = new CopyOnWriteArrayList<>();
        AtomicBoolean closing = new AtomicBoolean();
        ObjectProvider<JobRunner> runners = new ObjectProvider<>() {
            @Override
            public JobRunner getIfAvailable() {
                if (closing.get()) {
                    throw new BeanCreationNotAllowedException("runner", "the context is closing");
                }
                return runner;
            }
        };
        HawkeyeExecutors executors = new HawkeyeExecutors();
        NetworkJobService service = new NetworkJobService(TestPlugins.bean(StorageManager.class),
                TestPlugins.bean(QueryTargets.class), TestPlugins.bean(JobRepository.class),
                TestPlugins.bean(SyncBus.class), executors, TestPlugins.bean(HawkeyeConfigProvider.class),
                TestPlugins.bean(Clock.class), runners);
        LookupQuery query = new LookupQuery(new ServerScope.Named(Set.of("server")), new Area.Everywhere(),
                new TimeWindow(0, System.currentTimeMillis()), Set.of("alex"), Set.of(), Set.of(), Set.of(), Set.of(),
                RollbackState.ANY);
        try {
            // The claim is stored and fails all the same. What was asked for after it must not overtake it.
            onJob(ready, "CREATE TRIGGER lost_claim AFTER UPDATE ON %s WHEN NEW.status = 1 AND NEW.kind = "
                    + JobKind.ROLLBACK.code() + " BEGIN SELECT RAISE(FAIL, 'no answer'); END");
            CountDownLatch both = new CountDownLatch(1);
            executors.maintenance().execute(() -> await(both));
            service.dispatch(JobKind.ROLLBACK, query, "Alex", (server, result) -> told.add(result))
                    .get(10, TimeUnit.SECONDS);
            long job = newestJob(ready);
            service.dispatch(JobKind.RESTORE, query, "Alex", (server, result) -> { }).get(10, TimeUnit.SECONDS);
            service.dispatch(JobKind.RESTORE, query, "Steve", (server, result) -> { }).get(10, TimeUnit.SECONDS);
            both.countDown();
            polled(executors);
            polled(executors);
            assertEquals(JobStatus.RUNNING, status(ready, job));
            assertEquals(List.of(), asked);
            onJob(ready, "DROP TRIGGER lost_claim");
            for (int i = 0; i < 3; i++) {
                service.pollSoon();
                polled(executors);
            }
            // An issuer has one operation at a time. The one after it waits, and nobody else does.
            assertEquals(List.of("ROLLBACK Alex@server", "RESTORE Steve@server"), asked);
            runs.getLast().complete(new JobResult.Applied(1, 0, 0, 5, 0));
            polled(executors);
            assertEquals(1, service.runningJobs());

            // The result cannot be stored for a while. Nothing is applied any more, so the issuer's next job begins.
            onJob(ready, "CREATE TRIGGER no_result BEFORE UPDATE ON %s WHEN NEW.status > 1 BEGIN "
                    + "SELECT RAISE(ABORT, 'no answer'); END");
            runs.getFirst().complete(new JobResult.Applied(1, 0, 0, 5, 0));
            polled(executors);
            polled(executors);
            assertEquals(2, service.runningJobs());
            assertEquals(List.of(), told);
            assertEquals(3, runs.size());
            assertEquals("RESTORE Alex@server", asked.getLast());
            runs.getLast().complete(new JobResult.Applied(1, 0, 0, 5, 0));
            onJob(ready, "DROP TRIGGER no_result");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (told.isEmpty() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(List.of(new JobResult.Applied(1, 0, 0, 5, 0)), told);
            while (service.runningJobs() > 0 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(0, service.runningJobs());

            // Nothing is claimed for a runner that is gone already.
            closing.set(true);
            service.dispatch(JobKind.ROLLBACK, query, "Alex", (server, result) -> { }).get(10, TimeUnit.SECONDS);
            polled(executors);
            assertEquals(JobStatus.PENDING, status(ready, newestJob(ready)));
            closing.set(false);

            // A run that ends while the server stops: the thread that ended it writes nothing, the last step does.
            service.pollSoon();
            polled(executors);
            assertEquals(4, runs.size());
            executors.shutdown();
            runs.getLast().complete(new JobResult.Applied(2, 0, 0, 5, 0));
            assertEquals(JobStatus.RUNNING, status(ready, newestJob(ready)));
            service.close();
            assertEquals(JobStatus.DONE, status(ready, newestJob(ready)));
        } finally {
            executors.shutdown();
        }
    }

    /** Waits for what the maintenance thread has to do now. */
    private static void polled(@NotNull HawkeyeExecutors executors) throws Exception {
        executors.maintenance().submit(() -> { }).get(10, TimeUnit.SECONDS);
    }

    private static void onJob(@NotNull StorageState.Ready ready, @NotNull String statementSql) throws SQLException {
        ready.home().database().read(connection -> {
            try (Statement statement = connection.createStatement()) {
                return statement.execute(statementSql.formatted(ready.home().database().sql().tables().job()));
            }
        });
    }

    @Test
    public void wakesShareThePollThatWaitsAndOneDuringAPollIsNotLost() throws Exception {
        Shard home = TestPlugins.awaitStorage().home();
        home.database().read(connection -> new ServerRepository().register(connection, home.database().sql(),
                "creative", "creative", System.currentTimeMillis()));
        HawkeyeExecutors executors = new HawkeyeExecutors();
        AtomicInteger polls = new AtomicInteger();
        AtomicReference<Runnable> duringPoll = new AtomicReference<>(() -> { });
        // A poll with a result to wait for asks the clock once.
        Clock clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                polls.incrementAndGet();
                duringPoll.get().run();
                return Instant.now();
            }
        };
        NetworkJobService service = new NetworkJobService(TestPlugins.bean(StorageManager.class),
                TestPlugins.bean(QueryTargets.class), TestPlugins.bean(JobRepository.class),
                TestPlugins.bean(SyncBus.class), executors, TestPlugins.bean(HawkeyeConfigProvider.class), clock,
                new StaticListableBeanFactory(Map.of()).getBeanProvider(JobRunner.class));
        CountDownLatch maintenance = new CountDownLatch(1);
        try {
            service.dispatch(JobKind.ROLLBACK, new LookupQuery(new ServerScope.Named(Set.of("creative")),
                    new Area.Everywhere(), new TimeWindow(0, System.currentTimeMillis()), Set.of("alex"), Set.of(),
                    Set.of(), Set.of(), Set.of(), RollbackState.ANY), "Alex", (server, result) -> { })
                    .get(10, TimeUnit.SECONDS);
            assertEquals(1, service.watchedJobs());
            executors.maintenance().execute(() -> await(maintenance));
            polls.set(0);
            for (int i = 0; i < 50; i++) {
                service.pollSoon();
            }
            maintenance.countDown();
            executors.maintenance().submit(() -> { }).get(10, TimeUnit.SECONDS);
            assertEquals(1, polls.get());

            duringPoll.set(() -> {
                if (polls.get() == 2) {
                    service.pollSoon();
                }
            });
            service.pollSoon();
            executors.maintenance().submit(() -> { }).get(10, TimeUnit.SECONDS);
            executors.maintenance().submit(() -> { }).get(10, TimeUnit.SECONDS);
            assertEquals(3, polls.get(), "a wake during a poll starts another");
        } finally {
            maintenance.countDown();
            executors.shutdown();
        }
    }

    private static long newestJob(@NotNull StorageState.Ready ready) throws SQLException {
        return ready.home().database().read(connection -> {
            try (PreparedStatement statement = connection.prepareStatement("SELECT MAX(id) FROM "
                    + ready.home().database().sql().tables().job());
                    ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getLong(1);
            }
        });
    }

    private static @NotNull JobStatus status(@NotNull StorageState.Ready ready, long job) {
        try {
            int code = ready.home().database().read(connection -> {
                try (PreparedStatement statement = connection.prepareStatement("SELECT status FROM "
                        + ready.home().database().sql().tables().job() + " WHERE id = ?")) {
                    statement.setLong(1, job);
                    try (ResultSet rows = statement.executeQuery()) {
                        rows.next();
                        return rows.getInt(1);
                    }
                }
            });
            return JobStatus.byCode(code).orElseThrow();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void await(@NotNull CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
