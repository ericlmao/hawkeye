package gg.moonrise.hawkeye.core.service.rollback;

import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Stores the rolled-back flags of an operation while it runs, so the database never lags far behind the world:
 * about a second, or five times as long as the last write took when that is more (flags of archived events are
 * written segment by segment). A write that fails is tried again until the database answers; the operation is not
 * over before every flag is stored. A shutdown stores what is left before the worlds are saved
 * ({@link #close}).
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class RollbackFlags {

    private static final long INTERVAL_MILLIS = 1_000;
    private static final long MAX_INTERVAL_MILLIS = 30_000;

    /** A write may take this many times less than the pause after it. */
    private static final int PAUSE_FACTOR = 5;

    private static final long CLOSE_SECONDS = 10;

    private final @NotNull EventStore store;
    private final @NotNull HawkeyeExecutors executors;
    private final Set<Operation> open = ConcurrentHashMap.newKeySet();

    /**
     * Starts an operation.
     *
     * @param home       the shard its events are in
     * @param rolledBack the flag it sets
     * @return the operation, to be ended with {@link Operation#finish}
     */
    public @NotNull Operation open(@NotNull Shard home, boolean rolledBack) {
        Operation operation = new Operation(home, rolledBack);
        open.add(operation);
        return operation;
    }

    /** Stores what every open operation still holds, on the calling thread. Call it once nothing changes the world. */
    public void close() {
        open.forEach(Operation::close);
    }

    /** The flags of one operation. */
    public final class Operation {

        private final @NotNull Shard home;
        private final boolean rolledBack;
        private final ConcurrentLinkedQueue<List<Long>> waiting = new ConcurrentLinkedQueue<>();
        private final AtomicBoolean scheduled = new AtomicBoolean();
        private final CompletableFuture<EventIdSet> done = new CompletableFuture<>();
        /** Held while writing; guards the two lists. */
        private final ReentrantLock writing = new ReentrantLock();
        private final List<Long> unsaved = new ArrayList<>();
        private final List<Long> saved = new ArrayList<>();
        private volatile long pauseMillis = INTERVAL_MILLIS;
        private volatile boolean finishing;

        private Operation(@NotNull Shard home, boolean rolledBack) {
            this.home = home;
            this.rolledBack = rolledBack;
        }

        /**
         * Adds events whose change was just made. Never blocks.
         *
         * @param events the event ids
         */
        public void add(@NotNull List<Long> events) {
            waiting.add(events);
            writeLater();
        }

        /**
         * Ends the operation: no event is added after this.
         *
         * @return completes with every flagged event once all are stored; fails only when the server stops while
         *         the database is unreachable
         */
        public @NotNull CompletableFuture<EventIdSet> finish() {
            finishing = true;
            writeNow();
            return done;
        }

        private void writeLater() {
            if (scheduled.get() || !scheduled.compareAndSet(false, true)) {
                return;
            }
            try {
                executors.maintenance().schedule(this::writeNow, pauseMillis, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException e) {
                log.debug("Not scheduling rollback flags: shutting down");
            }
        }

        private void writeNow() {
            try {
                executors.query().execute(this::write);
            } catch (RejectedExecutionException e) {
                // Every query thread is busy and more work waits.
                scheduled.set(false);
                writeLater();
            }
        }

        private void write() {
            writing.lock();
            boolean last;
            boolean stored;
            try {
                // Only now, so that no more than one write waits for a slow one instead of a query thread each second.
                scheduled.set(false);
                // Asked before the events are taken: a write that began earlier may have missed the last of them.
                last = finishing;
                stored = store();
            } finally {
                writing.unlock();
            }
            if (!stored) {
                writeLater();
            } else if (last) {
                end();
            }
        }

        /** Stores everything added so far, in one transaction. */
        private boolean store() {
            for (List<Long> events = waiting.poll(); events != null; events = waiting.poll()) {
                unsaved.addAll(events);
            }
            if (unsaved.isEmpty()) {
                return true;
            }
            long start = System.nanoTime();
            try {
                store.setRolledBack(home, unsaved, rolledBack);
            } catch (SQLException | RuntimeException e) {
                pauseMillis = Math.min(MAX_INTERVAL_MILLIS, pauseMillis * 2);
                log.warn("Could not store the rolled-back flags of {} event(s); trying again in {} s", unsaved.size(),
                        TimeUnit.MILLISECONDS.toSeconds(pauseMillis), e);
                return false;
            }
            pauseMillis = Math.clamp(PAUSE_FACTOR * TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                    INTERVAL_MILLIS, MAX_INTERVAL_MILLIS);
            saved.addAll(unsaved);
            unsaved.clear();
            return true;
        }

        private void end() {
            EventIdSet events;
            writing.lock();
            try {
                events = EventIdSet.of(saved);
            } finally {
                writing.unlock();
            }
            open.remove(this);
            done.complete(events);
        }

        private void close() {
            boolean stored = false;
            try {
                if (writing.tryLock(CLOSE_SECONDS, TimeUnit.SECONDS)) {
                    try {
                        stored = store();
                    } finally {
                        writing.unlock();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (stored) {
                end();
                return;
            }
            open.remove(this);
            log.error("The server stops before the rolled-back flags of the running operation could be stored: the "
                    + "same rollback or restore would change those places a second time");
            done.completeExceptionally(new IllegalStateException("the rolled-back flags could not be stored"));
        }
    }
}
