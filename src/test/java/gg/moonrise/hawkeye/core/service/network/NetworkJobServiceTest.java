package gg.moonrise.hawkeye.core.service.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.bus.SyncBus;
import gg.moonrise.hawkeye.core.repository.network.JobRepository;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.query.QueryTargets;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.entity.job.JobKind;
import gg.moonrise.hawkeye.entity.job.JobResult;
import gg.moonrise.hawkeye.entity.job.JobStatus;
import gg.moonrise.hawkeye.entity.job.NetworkJob;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** Dispatch, claim, apply and report across two servers sharing the plugin's SQLite database. */
public class NetworkJobServiceTest {

    private StorageState.Ready ready;
    private NetworkJobService service;
    private final Map<String, JobResult> results = new ConcurrentHashMap<>();

    @BeforeEach
    public void setUp() throws Exception {
        MockBukkit.mock();
        TestPlugins.load();
        ready = TestPlugins.awaitStorage();
        service = TestPlugins.bean(NetworkJobService.class);
        Shard home = ready.home();
        home.database().read(connection -> new ServerRepository().register(connection, home.database().sql(),
                "creative", "creative", System.currentTimeMillis()));
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void anotherServersJobIsWrittenAndItsResultReportedAndThisServerAppliesItsOwn() throws Exception {
        DispatchOutcome outcome = service.dispatch(JobKind.ROLLBACK, query(new ServerScope.Named(Set.of("creative"))),
                "Alex", (server, result) -> results.put(server, result)).get(10, TimeUnit.SECONDS);
        assertEquals(new DispatchOutcome.Dispatched(List.of("creative")), outcome);

        Shard home = ready.home();
        JobRepository jobs = TestPlugins.bean(JobRepository.class);
        List<NetworkJob> pending = home.database().read(connection -> jobs.open(connection, home.database().sql(),
                "creative"));
        assertEquals(1, pending.size());
        NetworkJob job = pending.getFirst();
        assertEquals("server", job.issuerServer());
        // "creative" applies it and records the result.
        home.database().read(connection -> {
            jobs.claim(connection, home.database().sql(), job.id(), "creative",
                    System.currentTimeMillis());
            jobs.finish(connection, home.database().sql(), job.id(), "creative", JobStatus.DONE,
                    new JobResult.Applied(7, 1, 0, 30, 0).encode(), System.currentTimeMillis());
            return null;
        });
        service.pollSoon();
        awaitResult("creative");
        assertEquals(new JobResult.Applied(7, 1, 0, 30, 0), results.get("creative"));
        assertEquals(0, service.watchedJobs());

        // This server applies its own jobs.
        DispatchOutcome own = service.dispatch(JobKind.RESTORE, query(new ServerScope.Named(Set.of("server"))),
                "Alex", (server, result) -> results.put(server, result)).get(10, TimeUnit.SECONDS);
        assertInstanceOf(DispatchOutcome.Dispatched.class, own);
        service.pollSoon();
        awaitResult("server");
        assertTrue(results.get("server") instanceof JobResult, results.toString());
    }

    @Test
    public void anImportNodeIsNeitherShownNorGivenJobs() throws Exception {
        Shard home = ready.home();
        home.database().read(connection -> new ServerRepository().registerImport(connection, home.database().sql(),
                "server-coreprotect", "server"));
        home.database().read(connection -> new ServerRepository().register(connection, home.database().sql(),
                "replica", "server", System.currentTimeMillis()));

        DispatchOutcome outcome = service.dispatch(JobKind.ROLLBACK, query(new ServerScope.Network()), "Alex",
                (server, result) -> { }).get(10, TimeUnit.SECONDS);
        assertEquals(new DispatchOutcome.Dispatched(List.of("server", "creative")), outcome);
        assertEquals(new DispatchOutcome.NoServers(), service.dispatch(JobKind.ROLLBACK,
                query(new ServerScope.Named(Set.of("server-coreprotect"))), "Alex", (server, result) -> { })
                .get(10, TimeUnit.SECONDS));

        NetworkService.NetworkView view = TestPlugins.bean(NetworkService.class).view().get(10, TimeUnit.SECONDS);
        assertEquals(new DispatchOutcome.Dispatched(List.of("replica")), service.dispatch(JobKind.RESTORE,
                query(new ServerScope.Named(Set.of("replica"))), "Alex", (server, result) -> { })
                .get(10, TimeUnit.SECONDS));
        assertEquals(List.of("server", "creative", "replica"), view.servers().stream()
                .map(NetworkService.NetworkServer::name).toList());
    }

    /** A restore that is stored before the rollback it was given after would be applied before it. */
    @Test
    public void theJobsOfOneIssuerAreStoredInTheOrderTheyWereAskedForAndOthersDoNotWait() throws Exception {
        // The list of servers takes its time before it is read: the first thing a dispatch does.
        AtomicReference<Runnable> registry = new AtomicReference<>(() -> { });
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
                registry.get().run();
                return Instant.now();
            }
        };
        HawkeyeExecutors executors = new HawkeyeExecutors();
        StorageManager storage = TestPlugins.bean(StorageManager.class);
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        NetworkJobService slow = new NetworkJobService(storage,
                new QueryTargets(storage, config, TestPlugins.bean(EventStore.class), clock),
                TestPlugins.bean(JobRepository.class), TestPlugins.bean(SyncBus.class), executors, config,
                TestPlugins.bean(Clock.class),
                new StaticListableBeanFactory(Map.of()).getBeanProvider(JobRunner.class));
        try {
            CountDownLatch reading = new CountDownLatch(1);
            CountDownLatch answer = new CountDownLatch(1);
            registry.set(() -> {
                registry.set(() -> { });
                reading.countDown();
                await(answer);
            });
            CompletableFuture<DispatchOutcome> rollback = dispatch(slow, JobKind.ROLLBACK, "Alex");
            assertTrue(reading.await(10, TimeUnit.SECONDS));
            CompletableFuture<DispatchOutcome> restore = dispatch(slow, JobKind.RESTORE, "Alex");
            dispatch(slow, JobKind.ROLLBACK, "Steve").get(10, TimeUnit.SECONDS);
            answer.countDown();
            rollback.get(10, TimeUnit.SECONDS);
            restore.get(10, TimeUnit.SECONDS);
            assertEquals(List.of("ROLLBACK Steve", "ROLLBACK Alex", "RESTORE Alex"), stored(0));

            // Only so many wait, and one that fails lets the next one go on.
            CountDownLatch failing = new CountDownLatch(1);
            CountDownLatch failure = new CountDownLatch(1);
            registry.set(() -> {
                registry.set(() -> { });
                failing.countDown();
                await(failure);
                throw new IllegalStateException("no list");
            });
            List<CompletableFuture<DispatchOutcome>> asked = new ArrayList<>();
            List<String> expected = new ArrayList<>();
            do {
                JobKind kind = asked.size() % 3 == 0 ? JobKind.ROLLBACK : JobKind.RESTORE;
                asked.add(dispatch(slow, kind, "Alex"));
                expected.add(kind + " Alex");
            } while (!asked.getLast().isDone() && asked.size() < 1_000);
            assertTrue(failing.await(10, TimeUnit.SECONDS));
            assertEquals(new DispatchOutcome.Failed("busy", false), asked.removeLast().get(10, TimeUnit.SECONDS));
            expected.removeLast();
            assertEquals(new DispatchOutcome.Dispatched(List.of("creative")),
                    dispatch(slow, JobKind.ROLLBACK, "Steve").get(10, TimeUnit.SECONDS));
            failure.countDown();
            assertEquals(new DispatchOutcome.Failed("no list", false), asked.removeFirst().get(10, TimeUnit.SECONDS));
            for (CompletableFuture<DispatchOutcome> one : asked) {
                assertInstanceOf(DispatchOutcome.Dispatched.class, one.get(30, TimeUnit.SECONDS));
            }
            expected.set(0, "ROLLBACK Steve");
            assertEquals(expected, stored(3));

            // A pool without room refuses one, and the issuer can ask again.
            CountDownLatch room = new CountDownLatch(1);
            int threads = ((ThreadPoolExecutor) executors.query()).getMaximumPoolSize();
            CountDownLatch held = new CountDownLatch(threads);
            List<Future<?>> busy = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                busy.add(executors.query().submit(() -> {
                    held.countDown();
                    await(room);
                }));
            }
            // A thread that still ends its last work would take one of those that wait, which makes room again.
            assertTrue(held.await(10, TimeUnit.SECONDS));
            try {
                while (true) {
                    busy.add(executors.query().submit(() -> await(room)));
                }
            } catch (RejectedExecutionException full) {
                assertEquals(new DispatchOutcome.Failed("busy", false),
                        dispatch(slow, JobKind.ROLLBACK, "Alex").get(10, TimeUnit.SECONDS));
            } finally {
                room.countDown();
            }
            for (Future<?> one : busy) {
                one.get(10, TimeUnit.SECONDS);
            }
            assertInstanceOf(DispatchOutcome.Dispatched.class,
                    dispatch(slow, JobKind.ROLLBACK, "Alex").get(10, TimeUnit.SECONDS));

            // As many issuers as the pool has threads, all of them slow, leave room for lookups and rollback marks.
            CountDownLatch lists = new CountDownLatch(1);
            registry.set(() -> await(lists));
            List<CompletableFuture<DispatchOutcome>> many = new ArrayList<>();
            for (JobKind kind : List.of(JobKind.ROLLBACK, JobKind.RESTORE)) {
                for (int i = 0; i < threads; i++) {
                    many.add(dispatch(slow, kind, "Player" + i));
                }
            }
            try {
                executors.query().submit(() -> { }).get(10, TimeUnit.SECONDS);
            } finally {
                lists.countDown();
            }
            for (CompletableFuture<DispatchOutcome> one : many) {
                assertInstanceOf(DispatchOutcome.Dispatched.class, one.get(10, TimeUnit.SECONDS));
            }
            for (int i = 0; i < threads; i++) {
                String issuer = " Player" + i;
                assertEquals(List.of("ROLLBACK" + issuer, "RESTORE" + issuer),
                        stored(0).stream().filter(job -> job.endsWith(issuer)).toList());
            }
        } finally {
            executors.shutdown();
        }
    }

    private static CompletableFuture<DispatchOutcome> dispatch(NetworkJobService service, JobKind kind,
            String issuer) {
        return service.dispatch(kind, query(new ServerScope.Named(Set.of("creative"))), issuer,
                (server, result) -> { });
    }

    /** The jobs for "creative" in the order of their ids, without the first ones. */
    private List<String> stored(int skipped) throws Exception {
        Shard home = ready.home();
        return home.database().read(connection -> TestPlugins.bean(JobRepository.class).open(connection,
                home.database().sql(), "creative")).stream().skip(skipped)
                .map(job -> job.kind() + " " + job.issuer()).toList();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void awaitResult(String server) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!results.containsKey(server) && System.nanoTime() < deadline) {
            service.pollSoon();
            Thread.sleep(10);
        }
        assertTrue(results.containsKey(server), "no result from " + server);
    }

    private static LookupQuery query(ServerScope scope) {
        return new LookupQuery(scope, new Area.Everywhere(), new TimeWindow(0, System.currentTimeMillis()),
                Set.of("alex"), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY);
    }
}
