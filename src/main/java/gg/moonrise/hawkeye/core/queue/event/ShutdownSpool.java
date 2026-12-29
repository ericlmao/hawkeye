package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.core.queue.spool.SpoolBacklog;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Keeps what the writer could not store before the server stops, a spool file at a time. Whatever ends the server early
 * then costs what is not in a file yet, and an edit of millions of blocks is never in memory as events: it waits as the
 * few bytes a block that its {@code QueuedEdit}s hold.
 *
 * <p>The time is short. When what is left of it is needed for the events of players and hoppers, which may lie behind
 * an edit, the edits make way; what that costs is counted and logged. The writer's thread takes and numbers the events,
 * so they get the order and the ids they would have got; other threads turn them into bytes and wait for the disk.
 *
 * <p>Used by the writer thread only.
 */
@Slf4j
@RequiredArgsConstructor
final class ShutdownSpool {

    /** How many events are taken for one file. Each file is synced, and few large ones take less time than many. */
    private static final int FILE_EVENTS = 50_000;

    /** The most payload bytes in a file, or one event with more: the file is in memory while it is written. */
    private static final long FILE_BYTES = 16L * 1024 * 1024;

    /** How many files are written at once. */
    private static final int THREADS = 2;

    /** What it takes to keep an event, at least; several times what a fast machine needs. */
    private static final long EVENT_NANOS = 2_000;

    /** What the last files take on top of that. */
    private static final long LAST_NANOS = TimeUnit.MILLISECONDS.toNanos(250);

    /** How long the items of single events may still be serialized after the edits had to make way. */
    private static final long ITEMS_NANOS = TimeUnit.MILLISECONDS.toNanos(500);

    private final @NotNull EventQueue queue;
    private final @NotNull EventIntake intake;
    private final @NotNull SpoolBacklog backlog;
    private final @NotNull EventClock clock;
    /** Counts the events in files. */
    private final @NotNull AtomicLong spooled;
    /** Counts the events in files that are not known to be written yet. */
    private final @NotNull AtomicInteger writing;
    /** The files being written, oldest first. */
    private final Deque<Writing> files = new ArrayDeque<>();

    /**
     * How long it takes to keep some events, so how long before the end that has to begin.
     *
     * @param events how many
     * @return the nanoseconds, with some to spare
     */
    static long nanos(int events) {
        return nanos(events, EVENT_NANOS);
    }

    private static long nanos(int events, long each) {
        return LAST_NANOS + events * each;
    }

    /**
     * Spools everything that waits. An edit still going on is recorded until {@code closeAt} or until nothing waits.
     *
     * @param closeAt      when the queue takes no more edits, in {@link System#nanoTime()}
     * @param end          when all of it should be done, in {@link System#nanoTime()}
     * @param mergeSeconds how long what hoppers move is added up
     * @throws IOException when a file cannot be written; {@link #abandon} tells how much is lost
     */
    void keep(long closeAt, long end, int mergeSeconds) throws IOException {
        long began = System.nanoTime();
        long before = spooled.get();
        long taking = 0;
        int taken = 0;
        int withoutItems = 0;
        int editedLeft = 0;
        ExecutorService threads = Executors.newFixedThreadPool(THREADS, HawkeyeExecutors.threads("Hawkeye-Spool"));
        try {
            boolean closed = false;
            boolean more = true;
            while (more || !closed) {
                if (!closed && (!more || System.nanoTime() - closeAt >= 0)) {
                    // Nothing can come behind the look that follows.
                    queue.close();
                    closed = true;
                }
                // A disk slower than that needs more of the time for the single events. Serializing items does not
                // count: it is what stops in time.
                long start = System.nanoTime();
                long each = taken == 0 ? EVENT_NANOS : Math.max(EVENT_NANOS, (start - began - taking) / taken);
                long itemsBy = end - nanos(queue.single() + intake.size(), each);
                EventQueue.Remaining last = intake.takeLast(queue, clock.millis(), FILE_EVENTS, mergeSeconds, itemsBy,
                        itemsBy - ITEMS_NANOS);
                taking += System.nanoTime() - start;
                more = last.more();
                withoutItems += last.withoutItems();
                editedLeft += last.editedLeft();
                while (!intake.isEmpty()) {
                    // All of them: the last part of an edit goes a little over what was asked for.
                    List<PendingEvent> events = intake.head(Integer.MAX_VALUE, FILE_BYTES);
                    write(events, threads);
                    taken += events.size();
                }
                queue.progressed();
            }
            while (!files.isEmpty()) {
                await(files.getFirst());
            }
        } finally {
            threads.shutdown();
            report(spooled.get() - before, withoutItems, editedLeft);
        }
    }

    /**
     * Gives up what is not in a file: one could not be written.
     *
     * @return how many events that costs
     */
    int abandon() {
        queue.close();
        while (!files.isEmpty()) {
            try {
                await(files.getFirst());
            } catch (IOException | RuntimeException | Error e) {
                log.debug("Another spool file could not be written", e);
            }
        }
        int here = intake.size();
        intake.remove(intake.head(Integer.MAX_VALUE).size());
        return writing.getAndSet(0) + here + queue.abandon();
    }

    private void write(@NotNull List<PendingEvent> events, @NotNull ExecutorService threads) throws IOException {
        while (files.size() >= THREADS) {
            await(files.getFirst());
        }
        SpoolBacklog.Addition file = backlog.begin(events);
        FutureTask<Integer> size = new FutureTask<>(file::write);
        files.add(new Writing(file, size));
        writing.addAndGet(events.size());
        intake.remove(events.size());
        try {
            threads.execute(size);
        } catch (RuntimeException | Error e) {
            // The server may start no more threads. It takes longer, but nothing else may cost the events.
            log.debug("Could not start a thread for the spool", e);
            size.run();
        }
    }

    /** Waits for a file. An interrupted thread waits too: onDisable no longer does, but the events are still here. */
    private void await(@NotNull Writing file) throws IOException {
        files.remove(file);
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    backlog.added(file.addition(), file.size().get());
                    writing.addAndGet(-file.addition().size());
                    spooled.addAndGet(file.addition().size());
                    return;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException failure ? failure : new IOException(e.getCause());
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void report(long kept, int withoutItems, int editedLeft) {
        if (withoutItems > 0) {
            log.warn("Shutdown ran out of time to serialize items; {} event(s) are kept without them", withoutItems);
        }
        if (editedLeft > 0) {
            log.error("Shutdown ran out of time to record a large edit; {} changed block(s) are not logged",
                    editedLeft);
        }
        if (kept > 0) {
            log.warn("Spooled {} unwritten event(s); they are written on the next start", kept);
        }
    }

    /**
     * A file another thread writes.
     *
     * @param addition the file
     * @param size     its bytes once it is written
     */
    private record Writing(@NotNull SpoolBacklog.Addition addition, @NotNull Future<Integer> size) {
    }
}
