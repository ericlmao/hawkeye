package gg.moonrise.hawkeye.core.service.rollback.apply;

import gg.moonrise.hawkeye.core.service.rollback.plan.ChunkPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.slf4j.event.Level;

/**
 * Applies a plan chunk by chunk on the region that owns each chunk. At most
 * {@code concurrentChunks} chunk tasks are in flight; each task makes at most {@code changesPerTask}
 * changes and schedules the rest of its chunk as a new task, so a large rollback spreads over many
 * ticks instead of stalling one. Each task ends by reporting the events it settled, so an operation that is
 * cut short is known to the change.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class ChunkApplier {

    private final @NotNull JavaPlugin plugin;
    private final @NotNull ServerThreads threads;
    private final @NotNull WorldWriter writer;
    private final Set<Job> jobs = ConcurrentHashMap.newKeySet();
    private volatile boolean stopped;

    /** Hears what a running operation does. Called on region threads, several at once on Folia. */
    public interface Progress {

        /**
         * Events the world now reflects, reported by the task that changed it, before it ends.
         *
         * @param events the event ids
         */
        void settled(@NotNull List<Long> events);

        /**
         * A chunk is done.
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
        Job job = new Job(plan.chunks(), Math.max(1, changesPerTask), progress, limits);
        int workers = Math.min(Math.max(1, concurrentChunks), plan.chunks().size());
        if (workers == 0) {
            return CompletableFuture.completedFuture(new Result(0, 0, 0, Unapplied.Report.NONE));
        }
        jobs.add(job);
        // Checked after adding: a job that stop() did not see is one that sees it stopped.
        if (stopped) {
            job.fail(cutShort());
        } else {
            job.start(workers);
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

        private final Queue<ChunkPlan> pending;
        private final int total;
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

        private Job(@NotNull List<ChunkPlan> chunks, int changesPerTask, @NotNull Progress progress,
                @NotNull UndoLimits limits) {
            this.pending = new ConcurrentLinkedQueue<>(chunks);
            this.total = chunks.size();
            this.changesPerTask = changesPerTask;
            this.progress = progress;
            this.run = new RunState(limits);
        }

        private void start(int workers) {
            active.set(workers);
            for (int worker = 0; worker < workers; worker++) {
                next();
            }
        }

        /** Takes the next chunk for a worker, or retires the worker when none is left. */
        private void next() {
            while (failure.get() == null) {
                ChunkPlan chunk = pending.poll();
                if (chunk == null) {
                    if (active.decrementAndGet() == 0) {
                        finish();
                    }
                    return;
                }
                World world = plugin.getServer().getWorld(chunk.world());
                if (world != null) {
                    schedule(world, chunk, 0);
                    return;
                }
                log.debug("World {} is not loaded; skipping {} change(s)", chunk.world(), chunk.changes().size());
                chunk.changes().forEach(change -> unapplied.add(Unapplied.of(Unapplied.Reason.WORLD_NOT_LOADED,
                        chunk.world(), change)));
                chunkDone();
            }
        }

        private void schedule(@NotNull World world, @NotNull ChunkPlan chunk, int from) {
            try {
                threads.runAtChunk(world, chunk.chunkX(), chunk.chunkZ(), () -> step(world, chunk, from));
            } catch (RuntimeException e) {
                fail(e);
            }
        }

        private void step(@NotNull World world, @NotNull ChunkPlan chunk, int from) {
            // Counted before looking at the failure, so fail() either waits for this task or stops it here.
            stepping.incrementAndGet();
            try {
                if (failure.get() != null) {
                    return;
                }
                List<PlannedChange> changes = chunk.changes();
                int to = Math.min(changes.size(), from + changesPerTask);
                List<Long> settled = new ArrayList<>();
                try {
                    for (int index = from; index < to; index++) {
                        settled.addAll(applyOne(world, changes.get(index)));
                    }
                } finally {
                    if (!settled.isEmpty()) {
                        progress.settled(settled);
                    }
                }
                if (to < changes.size()) {
                    schedule(world, chunk, to);
                    return;
                }
                chunkDone();
                next();
            } catch (RuntimeException | Error e) {
                // An error escaping here would leave the operation, and everyone waiting for it, unfinished.
                fail(e);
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
                progress.chunkDone(finished, total);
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
