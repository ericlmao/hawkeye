package gg.moonrise.hawkeye.core.service.lookup;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.config.file.LookupSettings;
import gg.moonrise.hawkeye.core.queue.event.EventWriter;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.query.QueryTargets;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.EventCount;
import gg.moonrise.hawkeye.entity.query.LookupOrder;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.text.BoundedPattern;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Runs lookups against storage. Every lookup first flushes the write queue (bounded by
 * {@code lookup.flush-wait-millis}) so it sees what just happened, then reads every shard its server
 * scope covers in parallel on the query pool and merges the results ({@link LookupMerge}). A shard that
 * fails becomes a warning; a lookup that runs past {@code lookup.timeout-seconds} is cancelled and
 * reported as {@link LookupOutcome.TimedOut}. Nothing here blocks the calling thread.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class LookupService {

    /** The reason of a lookup refused because the query pool and its queue are full. */
    public static final String BUSY = "busy";

    private final @NotNull StorageManager storage;
    private final @NotNull EventStore store;
    private final @NotNull QueryTargets queryTargets;
    private final @NotNull EventWriter writer;
    private final @NotNull HawkeyeExecutors executors;
    private final @NotNull HawkeyeConfigProvider configProvider;

    /**
     * Reads one page of the events beyond a cursor, in the query's order: newest first (older than the cursor) or
     * oldest first ({@link LookupOrder#OLDEST_FIRST}, newer than the cursor).
     *
     * @param query    the query
     * @param cursor   the exclusive id bound (the previous page's last id), 0 for the first page
     * @param pageSize the page size
     * @return a {@link LookupOutcome.Page} or a {@link LookupOutcome.Problem}
     */
    public @NotNull CompletableFuture<LookupOutcome> page(@NotNull LookupQuery query, long cursor, int pageSize) {
        return page(query, new LookupCursor(cursor), pageSize);
    }

    /**
     * Continues a merged page in the query's order even when the next shard starts at the same id.
     *
     * @param query    the query
     * @param cursor   the exclusive (id, server) boundary; id 0 for the first page
     * @param pageSize the page size
     * @return a {@link LookupOutcome.Page} or a {@link LookupOutcome.Problem}
     */
    public @NotNull CompletableFuture<LookupOutcome> page(@NotNull LookupQuery query, @NotNull LookupCursor cursor,
            int pageSize) {
        boolean newestFirst = query.order().newestFirst();
        boolean ties = !cursor.server().isEmpty() && !(query.servers() instanceof ServerScope.Local)
                && storage.shards().size() > 1;
        // A shard has at most one row at the boundary. Read it too, allowing for its removal.
        long bound = ties ? cursor.id() + (newestFirst ? 1 : -1) : cursor.id();
        return run(shard -> {
            List<StoredEvent> events = new ArrayList<>();
            for (QueryTargets.Target target : queryTargets.targets(shard, query)) {
                List<StoredEvent> rows = store.find(shard, target.query(), target.scope(), bound,
                        pageSize + (ties ? 2 : 1), newestFirst);
                if (ties && !rows.isEmpty() && !cursor.includes(rows.getFirst(), newestFirst)) {
                    rows = rows.subList(1, rows.size());
                }
                events.addAll(rows);
            }
            return events;
        }, query, results -> LookupMerge.page(results, pageSize, newestFirst));
    }

    /** An item is keyed by its original recorder, even when zone boundaries have since moved. */
    public @NotNull CompletableFuture<LookupOutcome> recorded(@NotNull LookupQuery query, @NotNull String recorder,
            long id) {
        return run(shard -> {
            for (ServerNode node : queryTargets.refresh(shard)) {
                if (node.name().equals(recorder)) {
                    return store.find(shard, query, new ShardScope.Scopes(Set.of(node.scope())), id + 1, 1, true)
                            .stream().filter(row -> row.id() == id && row.server().equals(recorder)).toList();
                }
            }
            return List.<StoredEvent>of();
        }, query, results -> LookupMerge.page(results, 1, true));
    }

    /**
     * Counts the matching events exactly, however many archive segments that reads. Cancelling the returned
     * future cancels the reads still running, as a timeout does.
     *
     * @param query the query
     * @return an exact {@link LookupOutcome.Count} or a {@link LookupOutcome.Problem}
     */
    public @NotNull CompletableFuture<LookupOutcome> count(@NotNull LookupQuery query) {
        return count(query, Archive.ALL_SEGMENTS);
    }

    /**
     * Counts the matching events, reading the bodies of at most {@code maxSegments} archive segments per
     * shard, newest first; the hot tier is always counted exactly.
     *
     * @param query       the query
     * @param maxSegments the segment budget per shard; {@link Archive#ALL_SEGMENTS} for an exact count
     * @return a {@link LookupOutcome.Count} (a lower bound when a budget ran out) or a
     *         {@link LookupOutcome.Problem}
     */
    public @NotNull CompletableFuture<LookupOutcome> count(@NotNull LookupQuery query, int maxSegments) {
        return run(shard -> countShard(shard, query, maxSegments), query,
                LookupMerge::count, false);
    }

    /**
     * Counts the matching events exactly for work nobody waits on (the count behind an opened lookup's pages): a
     * timeout or a full query pool is logged at debug, not as a warning. Cancelling the returned future cancels
     * the reads still running.
     *
     * @param query the query
     * @return an exact {@link LookupOutcome.Count} or a {@link LookupOutcome.Problem}
     */
    public @NotNull CompletableFuture<LookupOutcome> countInBackground(@NotNull LookupQuery query) {
        return run(shard -> countShard(shard, query, Archive.ALL_SEGMENTS), query,
                LookupMerge::count, true);
    }

    private @NotNull EventCount countShard(@NotNull Shard shard, @NotNull LookupQuery query, int maxSegments)
            throws SQLException {
        EventCount count = EventCount.of(0);
        List<QueryTargets.Target> parts = queryTargets.targets(shard, query);
        for (int i = 0; i < parts.size(); i++) {
            QueryTargets.Target part = parts.get(i);
            int budget = maxSegments == Archive.ALL_SEGMENTS ? maxSegments
                    : maxSegments / parts.size() + (i < maxSegments % parts.size() ? 1 : 0);
            count = count.plus(store.count(shard, part.query(), part.scope(), budget));
        }
        return count;
    }

    private <T> @NotNull CompletableFuture<LookupOutcome> run(@NotNull ShardRead<T> read, @NotNull LookupQuery query,
            @NotNull Function<List<ShardResult<T>>, LookupOutcome> merge) {
        return run(read, query, merge, false);
    }

    private <T> @NotNull CompletableFuture<LookupOutcome> run(@NotNull ShardRead<T> read, @NotNull LookupQuery query,
            @NotNull Function<List<ShardResult<T>>, LookupOutcome> merge, boolean background) {
        if (storage.readyNow().isEmpty()) {
            return CompletableFuture.completedFuture(new LookupOutcome.NotReady());
        }
        LookupSettings settings = configProvider.get().lookup();
        Run<T> run = new Run<>(read, query, merge, background);
        run.result.completeOnTimeout(new LookupOutcome.TimedOut(), settings.timeoutSeconds(), TimeUnit.SECONDS);
        run.result.whenComplete((outcome, error) -> {
            if (outcome instanceof LookupOutcome.TimedOut) {
                if (background) {
                    log.debug("A background count ran past {} s and was cancelled", settings.timeoutSeconds());
                } else {
                    log.warn("A lookup ran past {} s and was cancelled", settings.timeoutSeconds());
                }
                run.cancel();
            } else if (error instanceof CancellationException) {
                // The caller gave up on it (a newer lookup replaced the one a background count was for).
                run.cancel();
            }
        });
        writer.flush().copy()
                .completeOnTimeout(null, settings.flushWaitMillis(), TimeUnit.MILLISECONDS)
                .whenComplete((flushed, error) -> run.submit(run::start));
        return run.result;
    }

    private static @NotNull String reason(@NotNull Throwable error) {
        return Objects.requireNonNullElse(error.getMessage(), error.getClass().getSimpleName());
    }

    /** Reads one target shard; blocking, on a query thread. */
    @FunctionalInterface
    private interface ShardRead<T> {

        @NotNull T read(@NotNull Shard shard) throws SQLException;
    }

    /** One lookup in flight: its result and every task it submitted, so a timeout can cancel them. */
    private final class Run<T> {

        private final CompletableFuture<LookupOutcome> result = new CompletableFuture<>();
        private final List<Future<?>> tasks = new CopyOnWriteArrayList<>();
        private final ShardRead<T> read;
        private final LookupQuery query;
        private final Function<List<ShardResult<T>>, LookupOutcome> merge;
        private final boolean background;
        /** Set by {@link #cancel()}; a task submitted after it is cancelled at once. */
        private volatile boolean cancelled;

        private Run(@NotNull ShardRead<T> read, @NotNull LookupQuery query,
                @NotNull Function<List<ShardResult<T>>, LookupOutcome> merge, boolean background) {
            this.read = read;
            this.query = query;
            this.merge = merge;
            this.background = background;
        }

        /** Resolves the targets; reads a single target here, more than one in parallel. */
        private void start() {
            List<Shard> targets;
            try {
                targets = queryTargets.shards(query.servers());
            } catch (RuntimeException e) {
                log.warn("A lookup could not resolve its servers: {}", reason(e));
                result.complete(new LookupOutcome.Failed(reason(e)));
                return;
            }
            if (targets.size() <= 1) {
                List<ShardResult<T>> results = targets.stream().map(this::readShard).toList();
                complete(results);
                return;
            }
            List<CompletableFuture<ShardResult<T>>> reads = new ArrayList<>(targets.size());
            for (Shard target : targets) {
                CompletableFuture<ShardResult<T>> shard = new CompletableFuture<>();
                reads.add(shard);
                if (!submit(() -> shard.complete(readShard(target)))) {
                    return;
                }
            }
            CompletableFuture.allOf(reads.toArray(new CompletableFuture<?>[0]))
                    .thenRun(() -> complete(reads.stream().map(CompletableFuture::join).toList()));
        }

        private @NotNull ShardResult<T> readShard(@NotNull Shard target) {
            String shard = target.name();
            try {
                return new ShardResult.Read<>(shard, read.read(target));
            } catch (BoundedPattern.TooCostly e) {
                // The issuer's pattern, not a fault: the lookup fails with the reason, nothing is logged.
                return new ShardResult.Unreadable<>(shard, reason(e));
            } catch (SQLException | RuntimeException e) {
                if (!result.isDone()) {
                    log.warn("A lookup could not read shard {}: {}", shard, reason(e));
                }
                return new ShardResult.Unreadable<>(shard, reason(e));
            }
        }

        private void complete(@NotNull List<ShardResult<T>> results) {
            try {
                result.complete(merge.apply(results));
            } catch (RuntimeException e) {
                log.error("A lookup could not merge its results", e);
                result.complete(new LookupOutcome.Failed(reason(e)));
            }
        }

        /**
         * Submits a task to the query pool, failing the lookup when the pool refuses it.
         *
         * @return whether the task was accepted
         */
        private boolean submit(@NotNull Runnable task) {
            if (result.isDone()) {
                return false;
            }
            try {
                Future<?> submitted = executors.query().submit(task);
                tasks.add(submitted);
                if (cancelled) {
                    // Cancelled between the check above and the add: cancel() missed this task.
                    submitted.cancel(true);
                }
                return true;
            } catch (RejectedExecutionException e) {
                if (background) {
                    log.debug("A background count was refused: the query pool is full");
                } else {
                    log.warn("A lookup was refused: the query pool is full");
                }
                result.complete(new LookupOutcome.Failed(BUSY));
                cancel();
                return false;
            }
        }

        private void cancel() {
            cancelled = true;
            tasks.forEach(task -> task.cancel(true));
        }
    }
}
