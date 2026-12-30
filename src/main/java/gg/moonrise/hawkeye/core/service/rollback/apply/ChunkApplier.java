package gg.moonrise.hawkeye.core.service.rollback.apply;

import gg.moonrise.hawkeye.core.service.rollback.plan.ChunkPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.slf4j.event.Level;

/**
 * Applies a plan chunk by chunk on the region that owns each chunk. At most
 * {@code concurrentChunks} chunk tasks are in flight; each task makes at most {@code changesPerTask}
 * changes, or as many as its share of {@link #TICK_NANOS} allows but at least one, and schedules the rest of its chunk
 * as a new task, so a large rollback spreads over many ticks instead of stalling one. The time is shared by the tasks
 * that are left, so the last chunks do not wait for ones that are done. A chunk that is not loaded is
 * loaded without holding the server's thread up. Each task ends by reporting the events it settled, so an operation
 * that is cut short is known to the change.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class ChunkApplier {

    /** The tasks of one plan that run in the same tick spend about this long on it together (a tick is 50 ms). */
    public static final long TICK_NANOS = TimeUnit.MILLISECONDS.toNanos(20);

    /** A load that has not ended by then, as in a world that was unloaded meanwhile, is not waited for any longer. */
    private static final long LOAD_MILLIS = TimeUnit.SECONDS.toMillis(30);

    private static final CompletableFuture<?> LOADED = CompletableFuture.completedFuture(null);

    private final @NotNull JavaPlugin plugin;
    private final @NotNull ServerThreads threads;
    private final @NotNull WorldWriter writer;
    private final Set<Job> jobs = ConcurrentHashMap.newKeySet();
    private volatile boolean stopped;
    private volatile long loadMillis = LOAD_MILLIS;

    /** Hears what a running operation does, from several threads at once on Folia. It must not hold them up. */
    public interface Progress {

        /**
         * Events the world now reflects, reported by the task that changed it, before it ends: on the thread of the
         * chunk's region.
         *
         * @param events the event ids
         */
        void settled(@NotNull List<Long> events);

        /**
         * A chunk is done. Also called where its world turned out to be gone: on the thread that started the operation,
         * or on one of the JVM's own, never on one of the server's.
         *
         * @param done  chunks done so far
         * @param total chunks in the plan
         */
        void chunkDone(int done, int total);
    }

    /**
     * What applying a plan did.
     *
     * @param blocks    block states and sign texts written
     * @param items     container item changes made
     * @param entities  entities spawned or removed
     * @param unapplied what did not fit the world any more, or failed
     */
    public record Result(int blocks, int items, int entities, @NotNull Unapplied.Report unapplied) {
    }

    /**
     * Shortens the wait for a load without an answer for tests.
     *
     * @param load how long to wait, in milliseconds
     */
    void tune(long load) {
        loadMillis = load;
    }

    /**
     * Applies a plan.
     *
     * @param plan             the plan
     * @param changesPerTask   the most changes one chunk task makes
     * @param concurrentChunks the most chunk tasks in flight
     * @param progress         hears settled events and finished chunks
     * @param limits           notes where undoing the plan must differ from its events
     * @return completes with the counts once every chunk is done; fails when scheduling fails or the
     *         plugin shuts down
     */
    public @NotNull CompletableFuture<Result> apply(@NotNull RollbackPlan plan, int changesPerTask,
            int concurrentChunks, @NotNull Progress progress, @NotNull UndoLimits limits) {
        int workers = Math.min(Math.max(1, concurrentChunks), plan.chunks().size());
        if (workers == 0) {
            return CompletableFuture.completedFuture(new Result(0, 0, 0, Unapplied.Report.NONE));
        }
        Job job = new Job(plan.chunks(), workers, Math.max(1, changesPerTask), progress, RunState.of(plan, limits));
        jobs.add(job);
        // Checked after adding: a job that stop() did not see is one that sees it stopped.
        if (stopped) {
            job.fail(cutShort());
        } else {
            job.start();
        }
        return job.future;
    }

    /**
     * Fails every running job and every later one: the server cancels the plugin's tasks, so they would never
     * finish. What they changed was reported by then ({@link Progress#settled}).
     */
    public void stop() {
        stopped = true;
        jobs.forEach(job -> job.fail(cutShort()));
    }

    /**
     * The failure of an operation that the shutdown ended. Not a defect, so it is told apart from the others.
     *
     * @return the failure
     */
    public static @NotNull CancellationException cutShort() {
        return new CancellationException("the server stopped before it finished, run it again for the rest");
    }

    /** One plan being applied. Its counters are touched by several region threads at once on Folia. */
    private final class Job {

        private final List<ChunkPlan> chunks;
        private final AtomicInteger taken = new AtomicInteger();
        private final int workers;
        private final int changesPerTask;
        private final Progress progress;
        private final RunState run;
        private final CompletableFuture<Result> future = new CompletableFuture<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final AtomicInteger stepping = new AtomicInteger();
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger done = new AtomicInteger();
        private final AtomicInteger blocks = new AtomicInteger();
        private final AtomicInteger items = new AtomicInteger();
        private final AtomicInteger entities = new AtomicInteger();
        private final Unapplied.Collector unapplied = new Unapplied.Collector();
        private final AtomicBoolean warned = new AtomicBoolean();

        private Job(@NotNull List<ChunkPlan> chunks, int workers, int changesPerTask, @NotNull Progress progress,
                @NotNull RunState run) {
            this.chunks = chunks;
            this.workers = workers;
            this.changesPerTask = changesPerTask;
            this.progress = progress;
            this.run = run;
        }

        private void start() {
            active.set(workers);
            for (int worker = 0; worker < workers; worker++) {
                next(false);
            }
        }

        /**
         * Takes the next chunk for a worker, or retires the worker when none is left.
         *
         * @param stepped whether a task that has just finished a chunk calls this, on the thread of that chunk's
         *                region. The chunk to load ahead is then asked for at once instead of in the next task, a tick
         *                later. Any other caller can be on a thread that must not ask the server for chunks.
         */
        private void next(boolean stepped) {
            while (failure.get() == null) {
                int index = taken.getAndIncrement();
                if (index >= chunks.size()) {
                    if (active.decrementAndGet() == 0) {
                        finish();
                    }
                    return;
                }
                ChunkPlan chunk = chunks.get(index);
                World world = plugin.getServer().getWorld(chunk.world());
                if (world != null) {
                    // The chunk this worker takes when each has done one more is there by then.
                    if (stepped) {
                        loadAhead(index + workers);
                    }
                    schedule(world, chunk, 0, () -> {
                        if (!stepped) {
                            loadAhead(index + workers);
                        }
                        return load(world, chunk);
                    });
                    return;
                }
                if (stepped) {
                    passOver(chunk, 0);
                    return;
                }
                skip(chunk, 0);
            }
        }

        /**
         * Lists what is left of a chunk whose world is gone and takes the next one, on a thread of the JVM's own: there
         * can be a million changes in such chunks one after another, and a region would do nothing else in that tick.
         */
        private void passOver(@NotNull ChunkPlan chunk, int from) {
            CompletableFuture.runAsync(() -> guarded(() -> {
                if (failure.get() == null) {
                    skip(chunk, from);
                    next(false);
                }
            }));
        }

        /** Lists what is left of a chunk whose world is not there (any more). */
        private void skip(@NotNull ChunkPlan chunk, int from) {
            List<PlannedChange> left = chunk.changes().subList(from, chunk.changes().size());
            log.debug("World {} is not loaded; skipping {} change(s)", chunk.world(), left.size());
            unapplied.add(Unapplied.Reason.WORLD_NOT_LOADED, chunk.world(), left);
            chunkDone();
        }

        private boolean unloaded(@NotNull World world, @NotNull ChunkPlan chunk) {
            return plugin.getServer().getWorld(chunk.world()) != world;
        }

        /** Goes on with a chunk in a task of its own once {@code loading} has ended, well or not. */
        private void schedule(@NotNull World world, @NotNull ChunkPlan chunk, int from,
                @NotNull Supplier<CompletableFuture<?>> loading) {
            long nanos = share();
            runAtChunk(world, chunk, () -> {
                CompletableFuture<?> loaded = failure.get() == null ? loading.get() : LOADED;
                if (loaded.isDone()) {
                    step(world, chunk, from, nanos);
                } else {
                    loaded.whenComplete((ignored, error) -> guarded(() -> resume(world, chunk, from)));
                }
            });
        }

        /** Goes on after a load, unless the operation or the world ended meanwhile. */
        private void resume(@NotNull World world, @NotNull ChunkPlan chunk, int from) {
            if (failure.get() != null) {
                return;
            }
            if (unloaded(world, chunk)) {
                passOver(chunk, from);
                return;
            }
            // Not on the thread that ends the load: the server may be in the middle of something there.
            long nanos = share();
            runAtChunk(world, chunk, () -> step(world, chunk, from, nanos));
        }

        /**
         * The time for a task that is queued now, by a worker that is not retired: the fewer are left, the longer. It
         * must be asked here and not when the task runs. A worker with a task in the same tick has not retired yet when
         * this one is queued, so each of those tasks gets no more than its part of {@link #TICK_NANOS}. Asked in the
         * tick itself, every task would count only the workers that the tasks before it left, and take more than that.
         */
        private long share() {
            return TICK_NANOS / active.get();
        }

        private void runAtChunk(@NotNull World world, @NotNull ChunkPlan chunk, @NotNull Runnable task) {
            guarded(() -> threads.runAtChunk(world, chunk.chunkX(), chunk.chunkZ(), () -> guarded(task)));
        }

        /** An error that escaped would leave the operation, and everyone waiting for it, unfinished. */
        private void guarded(@NotNull Runnable task) {
            try {
                task.run();
            } catch (RuntimeException | Error e) {
                fail(e);
            }
        }

        private void loadAhead(int index) {
            if (index < chunks.size()) {
                ChunkPlan chunk = chunks.get(index);
                World world = plugin.getServer().getWorld(chunk.world());
                if (world != null) {
                    load(world, chunk);
                }
            }
        }

        /**
         * Has a chunk that is not loaded read (or generated) by the server's own threads: the first change in it would
         * make this thread wait for that. When it cannot be loaded this way, the change loads it, or says why not.
         * No more than two chunks per worker are on their way at once: its own and the one it takes next. On Folia any
         * region may ask this for any chunk: the server hands the load to the chunk's region itself.
         *
         * @return ends once the chunk is there, or cannot be loaded ahead
         */
        private @NotNull CompletableFuture<?> load(@NotNull World world, @NotNull ChunkPlan chunk) {
            try {
                if (world.isChunkLoaded(chunk.chunkX(), chunk.chunkZ())) {
                    return LOADED;
                }
                // The time limit ends a future of our own, not the one the server gave out.
                return world.getChunkAtAsync(chunk.chunkX(), chunk.chunkZ()).thenApply(loaded -> null)
                        .completeOnTimeout(null, loadMillis, TimeUnit.MILLISECONDS);
            } catch (RuntimeException e) {
                log.debug("Could not load chunk {} {} of {} ahead", chunk.chunkX(), chunk.chunkZ(), chunk.world(), e);
                return LOADED;
            }
        }

        private void step(@NotNull World world, @NotNull ChunkPlan chunk, int from, long nanos) {
            // Counted before looking at the failure, so fail() either waits for this task or stops it here.
            stepping.incrementAndGet();
            try {
                if (failure.get() != null) {
                    return;
                }
                if (unloaded(world, chunk)) {
                    passOver(chunk, from);
                    return;
                }
                List<PlannedChange> changes = chunk.changes();
                int most = Math.min(changes.size(), from + changesPerTask);
                int to = from;
                List<Long> settled = new ArrayList<>();
                long start = System.nanoTime();
                try {
                    while (to < most && (to == from || System.nanoTime() - start < nanos)) {
                        settled.addAll(applyOne(world, changes.get(to++)));
                    }
                } finally {
                    if (!settled.isEmpty()) {
                        progress.settled(settled);
                    }
                }
                if (to < changes.size()) {
                    int rest = to;
                    schedule(world, chunk, rest, () -> load(world, chunk));
                    return;
                }
                chunkDone();
                next(true);
            } finally {
                stepping.decrementAndGet();
                endFailed();
            }
        }

        private @NotNull List<Long> applyOne(@NotNull World world, @NotNull PlannedChange change) {
            WorldWriter.Outcome outcome;
            try {
                outcome = writer.apply(world, change, run);
            } catch (RuntimeException | LinkageError | StackOverflowError e) {
                // The first with its cause; the reply counts them all.
                log.atLevel(warned.compareAndSet(false, true) ? Level.WARN : Level.DEBUG).setCause(e)
                        .log("Could not apply a change at {} {} {} in {}", change.x(), change.y(), change.z(),
                                world.getName());
                unapplied.add(Unapplied.of(Unapplied.Reason.FAILED, world.getName(), change));
                return List.of();
            }
            switch (outcome.effect()) {
                case BLOCK -> blocks.incrementAndGet();
                case ITEMS -> items.incrementAndGet();
                case ENTITY -> entities.incrementAndGet();
                case NONE -> {
                    // Its events are settled without a change, or listed as unapplied.
                }
            }
            if (outcome.unapplied() != null) {
                unapplied.add(outcome.unapplied());
            }
            return outcome.settled();
        }

        private void chunkDone() {
            int finished = done.incrementAndGet();
            try {
                progress.chunkDone(finished, chunks.size());
            } catch (RuntimeException e) {
                log.warn("A rollback progress listener failed", e);
            }
        }

        private void finish() {
            jobs.remove(this);
            future.complete(new Result(blocks.get(), items.get(), entities.get(), unapplied.report()));
        }

        private void fail(@NotNull Throwable error) {
            failure.compareAndSet(null, error);
            endFailed();
        }

        /** Ends a failed job once no task is changing the world any more, so every settled event is reported. */
        private void endFailed() {
            Throwable error = failure.get();
            if (error != null && stepping.get() == 0) {
                jobs.remove(this);
                future.completeExceptionally(error);
            }
        }
    }
}
