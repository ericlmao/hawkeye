package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.core.queue.spool.SpoolBacklog;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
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

    /** The most events in a file: the last part of an edit goes over the above, and more may be numbered before. */
    private static final int MOST_FILE_EVENTS = 65_536;

    /** The most payload bytes in a file, or one event with more: the file is in memory while it is written. */
    private static final long FILE_BYTES = 16L * 1024 * 1024;

    /** How many files are written at once. */
    private static final int THREADS = 2;

    /** What it takes to keep an event, at least; several times what a fast machine needs. */
    private static final long EVENT_NANOS = 2_000;

    /** What is kept of the time on top of that. */
    private static final long LAST_NANOS = TimeUnit.MILLISECONDS.toNanos(250);

    /** How long the items of single events may still be serialized after the edits had to make way, at most. */
    private static final long ITEMS_NANOS = TimeUnit.MILLISECONDS.toNanos(500);

    /** The same for each such event. */
    private static final long ITEM_NANOS = TimeUnit.MILLISECONDS.toNanos(10);

    private final @NotNull EventQueue queue;
    private final @NotNull EventIntake intake;
    private final @NotNull SpoolBacklog backlog;
    private final @NotNull EventClock clock;
    /** Counts the events in files. */
    private final @NotNull AtomicLong spooled;
    /** Counts the events in files that are not known to be written yet. */
    private final @NotNull AtomicInteger writing;
    private final @NotNull FileWriter writer;
    /** The files being written, oldest first. */
    private final Deque<Writing> files = new ArrayDeque<>();
    /** Files that could not be written, oldest first, until their events are back in the {@link EventIntake}. */
    private final List<SpoolBacklog.Addition> failed = new ArrayList<>();
    /** How long a file takes: the slowest of the last few. */
    private long fileNanos;
    /** How long the writer's thread has waited for files. */
    private long waitedNanos;
    private int kept;
    private int withoutItems;
    private int editedLeft;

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
     * <p>When that fails, every other file that was begun is finished first, and what is in none is back in the
     * {@link EventIntake}, with the stamps it got and in its order: it can go to the database, or be tried again.
     *
     * @param closeAt      when the queue takes no more edits, in {@link System#nanoTime()}
     * @param end          when all of it should be done, in {@link System#nanoTime()}
     * @param mergeSeconds how long what hoppers move is added up
     * @throws IOException when a file cannot be written
     */
    void keep(long closeAt, long end, int mergeSeconds) throws IOException {
        long began = System.nanoTime();
        long waitedBefore = waitedNanos;
        long taking = 0;
        int taken = 0;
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
                long start = System.nanoTime();
                // Serializing items does not count: it is what stops in time. The disk counts by the file.
                long working = start - began - taking - (waitedNanos - waitedBefore);
                long each = taken == 0 ? EVENT_NANOS : Math.max(EVENT_NANOS, working / taken);
                int single = queue.single() + intake.size();
                long itemsBy = end - left(single, 0, each);
                long editsBy = end - left(single, 1, each) - Math.min(ITEMS_NANOS, single * ITEM_NANOS);
                EventQueue.Remaining last = intake.takeLast(queue, clock.millis(), FILE_EVENTS, mergeSeconds, itemsBy,
                        editsBy);
                taking += System.nanoTime() - start;
                more = last.more();
                withoutItems += last.withoutItems();
                editedLeft += last.editedLeft();
                while (!intake.isEmpty()) {
                    List<PendingEvent> events = intake.head(MOST_FILE_EVENTS, FILE_BYTES);
                    write(events, threads);
                    taken += events.size();
                }
                queue.progressed();
            }
            while (!files.isEmpty()) {
                await(files.getFirst());
            }
        } catch (IOException | RuntimeException | Error e) {
            settle(e);
            throw e;
        } finally {
            threads.shutdown();
        }
    }

    /** {@link #left(int, int, int, long, long)} with the files that are being written now. */
    private long left(int single, int edited, long each) {
        long now = System.nanoTime();
        long slowest = fileNanos;
        int before = 0;
        for (Writing file : files) {
            if (!file.task().isDone()) {
                slowest = Math.max(slowest, now - file.startedNanos());
                before++;
            }
        }
        return left(single, edited, before, each, slowest);
    }

    /**
     * How long it takes to keep the events that belong to no edit, with every file that is written before theirs.
     *
     * @param single how many such events wait
     * @param edited how many files with parts of edits are still to be begun before them
     * @param before how many files are being written
     * @param each   what an event takes this thread, in nanoseconds
     * @param file   what a file takes, in nanoseconds
     * @return the nanoseconds, with some to spare
     */
    static long left(int single, int edited, int before, long each, long file) {
        int files = before + edited + Math.ceilDiv(single, FILE_EVENTS);
        return LAST_NANOS + Math.ceilDiv(files, THREADS) * file + single * each;
    }

    /**
     * Gives up what is not in a file, after {@link #keep} failed.
     *
     * @return how many events that costs
     */
    int abandon() {
        queue.close();
        return queue.abandon(writing.getAndSet(0) + intake.clear());
    }

    private void write(@NotNull List<PendingEvent> events, @NotNull ExecutorService threads) throws IOException {
        while (files.size() >= THREADS) {
            await(files.getFirst());
        }
        SpoolBacklog.Addition file = backlog.begin(events);
        long start = System.nanoTime();
        FutureTask<Written> task = new FutureTask<>(() -> new Written(writer.write(file), System.nanoTime() - start));
        files.add(new Writing(file, task, start));
        writing.addAndGet(events.size());
        intake.remove(events.size());
        try {
            threads.execute(task);
        } catch (RuntimeException | Error e) {
            // The server may start no more threads. It takes longer, but nothing else may cost the events.
            log.debug("Could not start a thread for the spool", e);
            task.run();
        }
    }

    /** Waits for a file. An interrupted thread waits too: onDisable no longer does, but the events are still here. */
    private void await(@NotNull Writing file) throws IOException {
        files.remove(file);
        long start = System.nanoTime();
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    Written written = file.task().get();
                    int events = file.addition().events().size();
                    backlog.added(file.addition(), written.size());
                    writing.addAndGet(-events);
                    spooled.addAndGet(events);
                    kept += events;
                    fileNanos = Math.max(written.nanos(), fileNanos - fileNanos / 4);
                    return;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } catch (ExecutionException e) {
            failed.add(file.addition());
            throw e.getCause() instanceof IOException failure ? failure : new IOException(e.getCause());
        } finally {
            waitedNanos += System.nanoTime() - start;
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Finishes the other files and takes the events back that are in none. */
    private void settle(@NotNull Throwable cause) {
        while (!files.isEmpty()) {
            try {
                await(files.getFirst());
            } catch (IOException | RuntimeException | Error e) {
                cause.addSuppressed(e);
            }
        }
        for (SpoolBacklog.Addition file : failed.reversed()) {
            intake.putBack(file.events());
            writing.addAndGet(-file.events().size());
        }
        failed.clear();
    }

    /** Tells what was kept and what was left out, once no more is tried. */
    void report() {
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

    /** Writes a file, on one of the threads for that. */
    @FunctionalInterface
    interface FileWriter {

        /**
         * Writes it.
         *
         * @param file the file
         * @return its bytes
         * @throws IOException when it cannot be written; none of its events is kept then
         */
        int write(@NotNull SpoolBacklog.Addition file) throws IOException;
    }

    /**
     * A file another thread writes.
     *
     * @param addition     the file
     * @param task         writes it
     * @param startedNanos when that began
     */
    private record Writing(@NotNull SpoolBacklog.Addition addition, @NotNull Future<Written> task, long startedNanos) {
    }

    /**
     * A file that is on the disk.
     *
     * @param size  its bytes
     * @param nanos how long that took
     */
    private record Written(int size, long nanos) {
    }
}
