package gg.moonrise.hawkeye.core.service.network;

import gg.moonrise.hawkeye.config.file.NetworkSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.bus.SyncBus;
import gg.moonrise.hawkeye.core.repository.network.JobRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.query.QueryTargets;
import gg.moonrise.hawkeye.core.service.query.ZoneQueries;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.entity.job.EndedJob;
import gg.moonrise.hawkeye.entity.job.JobKind;
import gg.moonrise.hawkeye.entity.job.JobResult;
import gg.moonrise.hawkeye.entity.job.JobStatus;
import gg.moonrise.hawkeye.entity.job.NetworkJob;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import gg.moonrise.hawkeye.util.codec.QueryCodec;
import gg.moonrise.moss.spring.Enableable;
import gg.moonrise.moss.spring.SpringComponent;
import jakarta.annotation.PreDestroy;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.BeanCreationNotAllowedException;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Rollbacks and restores across servers. A server can only change its own worlds, so the issuer
 * writes one {@code job} row per target server into the target's shard and publishes a wake-up on the
 * bus; each server applies the jobs addressed to it (claimed atomically, so a job runs once), writes
 * the result and publishes "done"; the issuer reads the result and tells the sender. Every server
 * also polls the database every {@code network.poll-interval-seconds}, so the bus is an accelerator,
 * never a requirement: with {@code bus: NONE}, or a lost message, jobs still run after one poll.
 *
 * <p>A database can take a write and lose the answer. A job whose claim may have gone through is started by the poll
 * that finds this run's claim on it, never on a guess, and a result is written again until the database has it: the
 * job counts as running, and its issuer is told nothing, until then. A server that stops before that reports the job as
 * failed at its next start.
 *
 * <p>The jobs of one issuer are written, and applied, one after another in the order they were asked for: a job is not
 * even claimed while an earlier one of its issuer is being applied. A server that stops claims no further
 * job, so whatever it has not begun is still pending at its next start.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class NetworkJobService implements Enableable {

    /** Finished jobs are deleted after this long. */
    public static final long PRUNE_MILLIS = TimeUnit.DAYS.toMillis(7);

    /** An issuer stops waiting for a job's result after this long. */
    public static final long WATCH_MILLIS = TimeUnit.HOURS.toMillis(6);

    /** The pause before a result that could not be written is tried again: it doubles from the first to the last. */
    private static final long FIRST_RETRY_MILLIS = 1_000;
    private static final long LAST_RETRY_MILLIS = 60_000;

    /** How many dispatches may wait for an earlier one of their issuer, or for a thread. */
    private static final int WAITING_DISPATCHES = 256;

    /**
     * How many of the four query threads dispatches take at most. A shard may keep each of them waiting, and lookups
     * and the marks of rollbacks need the others. With one, a slow shard would hold up every issuer.
     */
    private static final int DISPATCH_THREADS = 2;

    /** The longest silence of a shard while a job is written to it: the issuer's later ones wait for this one. */
    private static final Duration DISPATCH_ANSWER = Duration.ofSeconds(60);

    /** How long a stopping server waits for the results it has not written yet. */
    private static final Duration LAST_RESULTS_LIMIT = Duration.ofSeconds(3);

    /** Answers for a server that has nothing to apply jobs with. */
    private static final JobRunner NO_RUNNER = (kind, query, issuer) -> CompletableFuture.completedFuture(
            new JobResult.Failed("this server cannot apply rollbacks"));

    private final @NotNull StorageManager storage;
    private final @NotNull QueryTargets targets;
    private final @NotNull JobRepository jobRepository;
    private final @NotNull SyncBus bus;
    private final @NotNull HawkeyeExecutors executors;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull Clock clock;
    private final @NotNull ObjectProvider<JobRunner> runners;

    private final IssuerQueue dispatches = new IssuerQueue(WAITING_DISPATCHES, DISPATCH_THREADS);
    private final Map<WatchKey, Watched> watched = new ConcurrentHashMap<>();
    /** The jobs this server applies, and those it has applied until their result is written. */
    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    /** Whose jobs this server applies at the moment. */
    private final Set<String> applying = ConcurrentHashMap.newKeySet();
    /** The jobs of {@link #running} that are over. */
    private final Map<Long, Ended> unwritten = new ConcurrentHashMap<>();
    /** On every job this run claims, so that no other run and no other server is taken for it. */
    private final String claim = "claimed|" + UUID.randomUUID();
    private final AtomicBoolean polling = new AtomicBoolean();
    /** Whether a poll waits for the maintenance thread; it covers every wake-up until it begins. */
    private final AtomicBoolean pollWaiting = new AtomicBoolean();
    /** Whether the plugin stops ({@link #stopClaiming()}). */
    private volatile boolean stopping;
    /** Whether old jobs are still to be deleted, once per start. */
    private volatile boolean pruneDue;

    @Override
    public void onEnable() {
        String me = serverName();
        bus.subscribe("jobs:" + me, message -> pollSoon());
        bus.subscribe("done:" + me, message -> pollSoon());
        long interval = configProvider.get().network().pollIntervalSeconds();
        executors.maintenance().scheduleWithFixedDelay(this::poll, interval, interval, TimeUnit.SECONDS);
        pruneDue = true;
        storage.ready().thenRunAsync(this::poll, executors.maintenance());
    }

    /**
     * Leaves every job that is not claimed yet to the next start. The plugin calls this before it stops its first
     * bean: one that stops earlier than the rollbacks can take a while, and what they need may be gone meanwhile.
     * Results are still written.
     */
    public void stopClaiming() {
        stopping = true;
    }

    /** Writes the results that are left, while the database is still open. */
    @PreDestroy
    public void close() {
        List<Ended> left = List.copyOf(unwritten.values());
        if (!left.isEmpty()) {
            HawkeyeExecutors.within(LAST_RESULTS_LIMIT, "Hawkeye-Last-Results", () -> left.forEach(ended ->
                    write(ended, ended.home().database().housekeeping(LAST_RESULTS_LIMIT))));
        }
    }

    /**
     * Writes a job for every server of a scope and watches for the results. The jobs of one issuer are written in the
     * order of these calls, also when the first of two is still on its way; other issuers
     * wait only for a thread.
     *
     * @param kind    rollback or restore
     * @param query   the query; its server scope selects the targets, its other filters travel with the job
     * @param issuer  who asked (a player name or {@code #console})
     * @param watcher told about every target's result
     * @return what was dispatched
     */
    public @NotNull CompletableFuture<DispatchOutcome> dispatch(@NotNull JobKind kind, @NotNull LookupQuery query,
            @NotNull String issuer, @NotNull JobWatcher watcher) {
        try {
            return CompletableFuture.supplyAsync(() -> dispatchNow(kind, query, issuer, watcher),
                    work -> dispatches.execute(issuer, work, executors.query()));
        } catch (RejectedExecutionException e) {
            return CompletableFuture.completedFuture(new DispatchOutcome.Failed("busy", false));
        }
    }

    /**
     * Jobs this server is applying right now.
     *
     * @return the count
     */
    public int runningJobs() {
        return running.size();
    }

    /**
     * Jobs this server dispatched and still waits for.
     *
     * @return the count
     */
    public int watchedJobs() {
        return watched.size();
    }

    /**
     * Polls now, on the maintenance thread (the bus calls this on a wake-up). Wake-ups that arrive before the poll
     * begins share it: a poll reads everything that is due, so a burst of them costs one.
     */
    public void pollSoon() {
        if (!pollWaiting.compareAndSet(false, true)) {
            return;
        }
        try {
            executors.maintenance().execute(() -> {
                // Before reading: what is written after this wakes another poll.
                pollWaiting.set(false);
                poll();
            });
        } catch (RejectedExecutionException e) {
            log.debug("Not polling network jobs: shutting down");
        }
    }

    private @NotNull DispatchOutcome dispatchNow(@NotNull JobKind kind, @NotNull LookupQuery query,
            @NotNull String issuer, @NotNull JobWatcher watcher) {
        if (storage.readyNow().isEmpty()) {
            return new DispatchOutcome.NotReady();
        }
        List<String> dispatched = new ArrayList<>();
        try {
            for (Destination destination : destinations(query)) {
                Shard shard = destination.shard();
                String encoded = QueryCodec.encode(query,
                        ZoneQueries.ownership(configProvider.get().network(), destination.scope()));
                long now = clock.millis();
                long id = shard.database().read(connection -> jobRepository.insert(connection,
                        shard.database().sql(), destination.server(), kind, serverName(), issuer, encoded, now));
                watched.put(new WatchKey(shard.name(), id), new Watched(destination.server(), watcher, now));
                bus.publish("jobs:" + destination.server(), Long.toString(id));
                dispatched.add(destination.server());
            }
        } catch (SQLException | RuntimeException e) {
            return new DispatchOutcome.Failed(reason(e), !dispatched.isEmpty());
        }
        if (dispatched.contains(serverName())) {
            // A job for this server needs no bus round trip.
            pollSoon();
        }
        return dispatched.isEmpty() ? new DispatchOutcome.NoServers() : new DispatchOutcome.Dispatched(dispatched);
    }

    private @NotNull List<Destination> destinations(@NotNull LookupQuery query) throws SQLException {
        ServerScope scope = query.servers();
        NetworkSettings settings = configProvider.get().network();
        List<Destination> destinations = new ArrayList<>();
        for (Shard unlimited : storage.shards()) {
            Shard shard = unlimited.housekeeping(DISPATCH_ANSWER);
            Map<String, ServerNode> owners = new LinkedHashMap<>();
            for (ServerNode server : targets.refresh(shard)) {
                if (server.imported()) {
                    // An import node only numbers imported events: no server claims its jobs.
                    continue;
                }
                boolean selected = switch (scope) {
                    case ServerScope.Network network -> true;
                    case ServerScope.Named named -> named.names().contains(server.name());
                    case ServerScope.Local local -> server.name().equals(serverName()) && shard.home();
                };
                if (!selected) {
                    continue;
                }
                if (settings.zoned(server.scope())) {
                    if (!ZoneQueries.owned(settings, server.scope(), server.name(), query).isEmpty()) {
                        destinations.add(new Destination(shard, server.name(), server.scope()));
                    }
                } else {
                    // Replicas of the same files must never replay a container adjustment twice.
                    owners.merge(server.scope(), server, (first, next) ->
                            preferred(shard, first, next));
                }
            }
            owners.values().forEach(owner -> destinations.add(new Destination(shard, owner.name(), owner.scope())));
        }
        return destinations;
    }

    private @NotNull ServerNode preferred(@NotNull Shard shard, @NotNull ServerNode first, @NotNull ServerNode next) {
        if (shard.home() && first.name().equals(serverName())) {
            return first;
        }
        if (shard.home() && next.name().equals(serverName())) {
            return next;
        }
        return next.lastSeen() > first.lastSeen() ? next : first;
    }

    private void poll() {
        if (!polling.compareAndSet(false, true)) {
            return;
        }
        try {
            storage.readyNow().ifPresent(ready -> {
                runMine(ready);
                prune(ready.home());
            });
            checkWatched();
        } catch (RuntimeException e) {
            log.warn("Polling network jobs failed", e);
        } finally {
            polling.set(false);
        }
    }

    private void runMine(@NotNull StorageState.Ready ready) {
        Shard home = ready.home();
        List<NetworkJob> open;
        try {
            open = home.database().housekeeping().read(connection -> jobRepository.open(connection,
                    home.database().sql(), ready.node().name()));
        } catch (SQLException e) {
            log.debug("Could not read pending network jobs", e);
            return;
        }
        if (open.stream().anyMatch(this::leftBehind)) {
            abandon(ready);
        }
        Optional<JobRunner> runner = runner();
        // An issuer whose job has to wait has their later ones wait too, whatever ends while this goes on.
        Set<String> waiting = new HashSet<>();
        for (NetworkJob job : open) {
            if (running.contains(job.id()) || leftBehind(job)) {
                continue;
            }
            String issuer = issuer(job);
            if (waiting.contains(issuer) || applying.contains(issuer)) {
                waiting.add(issuer);
                continue;
            }
            // Asked for every job: the server can begin to stop, and end the job before, while this goes on.
            if (stopping || runner.isEmpty() || !runner.get().accepting()) {
                return;
            }
            // One that runs under this claim and is not known here was claimed, but the answer was lost.
            if (job.status() == JobStatus.PENDING) {
                try {
                    if (!claim(home, job)) {
                        continue;
                    }
                } catch (SQLException e) {
                    // It may be claimed all the same. The jobs after it wait until the next poll knows: a restore that
                    // overtakes the rollback before it leaves the world rolled back.
                    log.debug("Could not claim network job #{}; the next poll tells whether it was", job.id(), e);
                    return;
                }
            }
            running.add(job.id());
            applying.add(issuer);
            log.info("Applying network {} #{} from {} on {}", job.kind(), job.id(), job.issuer(), job.issuerServer());
            run(runner.get(), job).whenComplete((result, error) -> {
                Ended ended = new Ended(home, job, error == null ? result : new JobResult.Failed(reason(error)));
                unwritten.put(job.id(), ended);
                applying.remove(issuer);
                // The run completes on whichever thread ends it, a region thread included: record off it.
                record(ended, 0, FIRST_RETRY_MILLIS);
                // The issuer's next job waits for this, but not for the result to be written.
                pollSoon();
            });
        }
    }

    private boolean claim(@NotNull Shard home, @NotNull NetworkJob job) throws SQLException {
        return home.database().housekeeping().read(connection -> jobRepository.claim(connection,
                home.database().sql(), job.id(), claim, clock.millis()));
    }

    /**
     * Whether an earlier run of this server claimed a job and did not end it. No other server claims it: two never run
     * under one name.
     */
    private boolean leftBehind(@NotNull NetworkJob job) {
        return job.status() == JobStatus.RUNNING && !claim.equals(job.result());
    }

    /**
     * Tells the issuers of the jobs an earlier run was applying when it stopped. Its last claim can reach the database
     * after this run has started, so every poll looks for them.
     */
    private void abandon(@NotNull StorageState.Ready ready) {
        Database database = ready.home().database().housekeeping();
        try {
            int abandoned = database.read(connection -> jobRepository.abandon(connection, database.sql(),
                    ready.node().name(), claim,
                    new JobResult.Failed("the server stopped while applying it; run it again for the rest").encode(),
                    clock.millis()));
            log.info("Network jobs: {} abandoned job(s) marked failed", abandoned);
        } catch (SQLException e) {
            log.debug("Could not mark abandoned network jobs as failed; the next poll tries it again", e);
        }
    }

    /** Who applies jobs here, or empty when the server stops and the runner is gone already. */
    private @NotNull Optional<JobRunner> runner() {
        try {
            return Optional.of(runners.getIfAvailable(() -> NO_RUNNER));
        } catch (BeanCreationNotAllowedException | IllegalStateException e) {
            log.debug("Not claiming network jobs: shutting down", e);
            return Optional.empty();
        }
    }

    private @NotNull CompletableFuture<JobResult> run(@NotNull JobRunner runner, @NotNull NetworkJob job) {
        try {
            String ownership = ZoneQueries.ownership(configProvider.get().network(), storage.worldScope());
            return runner.run(job.kind(), QueryCodec.decode(job.query(), ownership), issuer(job));
        } catch (CodecException e) {
            return CompletableFuture.completedFuture(new JobResult.Failed("unreadable job: " + e.getMessage()));
        } catch (RuntimeException e) {
            // One that never ended would hold up every later job of its issuer.
            return CompletableFuture.failedFuture(e);
        }
    }

    private static @NotNull String issuer(@NotNull NetworkJob job) {
        return job.issuer() + "@" + job.issuerServer();
    }

    /** Writes a result on the maintenance thread, now or later, and again until the database has it. */
    private void record(@NotNull Ended ended, long delayMillis, long retryMillis) {
        try {
            executors.maintenance().schedule(() -> {
                if (!write(ended, ended.home().database().housekeeping())) {
                    log.warn("Trying to record the result of network job #{} again in {} s", ended.job().id(),
                            TimeUnit.MILLISECONDS.toSeconds(retryMillis));
                    record(ended, retryMillis, Math.min(LAST_RETRY_MILLIS, retryMillis * 2));
                }
            }, delayMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            log.debug("Not recording the result of network job #{} now: shutting down", ended.job().id());
        }
    }

    /** Writes a result, once, and tells the issuer. Returns whether the job has one now. */
    private boolean write(@NotNull Ended ended, @NotNull Database database) {
        NetworkJob job = ended.job();
        JobResult result = ended.result();
        JobStatus status = result instanceof JobResult.Applied ? JobStatus.DONE : JobStatus.FAILED;
        try {
            if (!database.read(connection -> jobRepository.finish(connection, database.sql(), job.id(), claim, status,
                    result.encode(), clock.millis()))) {
                log.debug("Network job #{} has a result already", job.id());
            }
        } catch (SQLException | RuntimeException e) {
            log.warn("Could not record the result of network job #{}", job.id(), e);
            return false;
        }
        unwritten.remove(job.id());
        running.remove(job.id());
        bus.publish("done:" + job.issuerServer(), Long.toString(job.id()));
        if (job.issuerServer().equals(serverName())) {
            pollSoon();
        }
        return true;
    }

    private void checkWatched() {
        if (watched.isEmpty()) {
            return;
        }
        long now = clock.millis();
        watched.entrySet().removeIf(entry -> now - entry.getValue().since() > WATCH_MILLIS);
        Map<String, List<Long>> byShard = watched.keySet().stream().collect(Collectors.groupingBy(WatchKey::shard,
                Collectors.mapping(WatchKey::id, Collectors.toList())));
        for (Shard shard : storage.shards()) {
            List<Long> ids = byShard.get(shard.name());
            if (ids == null) {
                continue;
            }
            List<EndedJob> jobs;
            try {
                jobs = shard.database().housekeeping().read(connection -> jobRepository.ended(connection,
                        shard.database().sql(), ids));
            } catch (SQLException e) {
                log.debug("Could not read network job results from shard {}", shard.name(), e);
                continue;
            }
            for (EndedJob job : jobs) {
                Watched watch = watched.remove(new WatchKey(shard.name(), job.id()));
                if (watch != null) {
                    JobResult result = Optional.ofNullable(job.result()).flatMap(JobResult::decode)
                            .orElse(new JobResult.Failed("no result recorded"));
                    notify(watch, result);
                }
            }
        }
    }

    private static void notify(@NotNull Watched watch, @NotNull JobResult result) {
        try {
            watch.watcher().finished(watch.server(), result);
        } catch (RuntimeException e) {
            log.warn("A network job watcher failed", e);
        }
    }

    /** Deletes old jobs, once per start: every poll tries it until it went through. */
    private void prune(@NotNull Shard home) {
        if (!pruneDue) {
            return;
        }
        Database database = home.database().housekeeping();
        try {
            int pruned = database.read(connection -> jobRepository.prune(connection, database.sql(),
                    clock.millis() - PRUNE_MILLIS));
            pruneDue = false;
            if (pruned > 0) {
                log.info("Network jobs: {} old job(s) deleted", pruned);
            }
        } catch (SQLException e) {
            log.debug("Could not delete old network jobs", e);
        }
    }

    private @NotNull String serverName() {
        return configProvider.get().server().name();
    }

    private static @NotNull String reason(@NotNull Throwable error) {
        Throwable cause = error.getCause() != null && error instanceof CompletionException
                ? error.getCause() : error;
        return Objects.requireNonNullElse(cause.getMessage(), cause.getClass().getSimpleName());
    }

    private record Destination(@NotNull Shard shard, @NotNull String server, @NotNull String scope) {
    }

    /** A job this server is done with, whose result is not written yet. */
    private record Ended(@NotNull Shard home, @NotNull NetworkJob job, @NotNull JobResult result) {
    }

    private record WatchKey(@NotNull String shard, long id) {
    }

    private record Watched(@NotNull String server, @NotNull JobWatcher watcher, long since) {
    }
}
