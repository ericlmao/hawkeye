package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedEvent;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * The hand-off between the game threads and the writer. {@link #offer} is lock-free and never blocks:
 * when the queue holds {@code writer.queue-capacity} events (the database has been down for a long
 * time) new events are dropped and counted. The writer sleeps in {@link #awaitWork} until a full
 * batch is waiting, the flush interval passes or {@link #wake()} is called, and in {@link #pause} (while
 * the database is unreachable) until {@link #wake()} is called or the delay passes: a backed-up queue
 * does not end a pause, so the writer never spins on a queue it cannot drain. An event whose payload is still
 * to be encoded ({@link QueuedEvent}) is resolved by {@link #drain}, on the writer's thread.
 */
@SpringComponent
@RequiredArgsConstructor
public final class EventQueue {

    private final @NotNull HawkeyeConfigProvider configProvider;
    private final ConcurrentLinkedQueue<QueuedEvent> events = new ConcurrentLinkedQueue<>();
    private final AtomicInteger size = new AtomicInteger();
    private final LongAdder accepted = new LongAdder();
    private final LongAdder dropped = new LongAdder();
    private final ReentrantLock lock = new ReentrantLock();
    /** Signalled by a full batch and by {@link #wake()}. */
    private final Condition work = lock.newCondition();
    /** Signalled by {@link #wake()} only. */
    private final Condition woke = lock.newCondition();
    private volatile boolean woken;

    /**
     * Queues an event for writing.
     *
     * @param event the event, ready or with its payload still to be encoded
     * @return {@code false} when the queue is full and the event was dropped
     */
    public boolean offer(@NotNull QueuedEvent event) {
        int capacity = configProvider.get().writer().queueCapacity();
        int queued = size.incrementAndGet();
        if (queued > capacity) {
            size.decrementAndGet();
            dropped.increment();
            return false;
        }
        events.add(event);
        accepted.increment();
        if (queued % configProvider.get().writer().batchSize() == 0) {
            signalBatch();
        }
        return true;
    }

    /**
     * Takes up to {@code max} events, oldest first, encoding the payloads capture left for later.
     *
     * @param max the most events
     * @return the events
     */
    public @NotNull List<PendingEvent> drain(int max) {
        List<PendingEvent> batch = new ArrayList<>(Math.min(max, Math.max(16, size.get())));
        while (batch.size() < max) {
            QueuedEvent event = events.poll();
            if (event == null) {
                break;
            }
            size.decrementAndGet();
            batch.add(event.resolve());
        }
        return batch;
    }

    /**
     * Waits until a full batch is queued, {@link #wake()} is called or the timeout passes.
     *
     * @param timeoutMillis the longest wait
     * @throws InterruptedException when the writer thread is interrupted
     */
    public void awaitWork(long timeoutMillis) throws InterruptedException {
        long remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        lock.lock();
        try {
            while (!woken && size.get() < configProvider.get().writer().batchSize() && remaining > 0) {
                remaining = work.awaitNanos(remaining);
            }
            woken = false;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Waits until {@link #wake()} is called or the delay passes. A full batch does not end the wait, and
     * the wake is left set, so the {@link #awaitWork} after it returns at once.
     *
     * @param delayMillis the longest wait
     * @throws InterruptedException when the writer thread is interrupted
     */
    public void pause(long delayMillis) throws InterruptedException {
        long remaining = TimeUnit.MILLISECONDS.toNanos(delayMillis);
        lock.lock();
        try {
            while (!woken && remaining > 0) {
                remaining = woke.awaitNanos(remaining);
            }
        } finally {
            lock.unlock();
        }
    }

    /** Forgets a wake not yet consumed, so the next {@link #pause} waits for a new one. */
    public void clearWake() {
        lock.lock();
        try {
            woken = false;
        } finally {
            lock.unlock();
        }
    }

    /** Wakes the writer now (a flush request, the database becoming ready, shutdown). */
    public void wake() {
        lock.lock();
        try {
            woken = true;
            work.signalAll();
            woke.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** Tells a writer waiting in {@link #awaitWork} that a full batch is queued; a pause goes on. */
    private void signalBatch() {
        lock.lock();
        try {
            work.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Events waiting to be written.
     *
     * @return the queue length
     */
    public int size() {
        return size.get();
    }

    /**
     * Events accepted since start.
     *
     * @return the count
     */
    public long accepted() {
        return accepted.sum();
    }

    /**
     * Events dropped because the queue was full.
     *
     * @return the count
     */
    public long dropped() {
        return dropped.sum();
    }
}
