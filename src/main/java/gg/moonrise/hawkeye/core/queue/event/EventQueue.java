package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.config.file.WriterSettings;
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
 * to be encoded ({@link QueuedEvent}) is resolved by {@link #drain}, on the writer's thread. A source on a thread
 * of its own that produces events faster than they are written (a large FastAsyncWorldEdit edit) calls
 * {@link #awaitRoom} so its events are not dropped.
 */
@SpringComponent
@RequiredArgsConstructor
public final class EventQueue {

    /** How long {@link #awaitRoom} waits for a writer that takes nothing. */
    private static final long STALLED_NANOS = TimeUnit.SECONDS.toNanos(5);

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
    /** Signalled when the writer took events while someone waits in {@link #awaitRoom}. */
    private final Condition room = lock.newCondition();
    private final AtomicInteger waitingForRoom = new AtomicInteger();
    private volatile boolean woken;
    /** Whether the last wait for room ended without the writer taking anything. */
    private volatile boolean stalled;

    /**
     * Queues an event for writing.
     *
     * @param event the event, ready or with its payload still to be encoded
     * @return {@code false} when the queue is full and the event was dropped
     */
    public boolean offer(@NotNull QueuedEvent event) {
        WriterSettings writer = configProvider.get().writer();
        int queued = size.incrementAndGet();
        if (queued > writer.queueCapacity()) {
            size.decrementAndGet();
            dropped.increment();
            return false;
        }
        events.add(event);
        accepted.increment();
        if (queued % writer.batchSize() == 0) {
            signalBatch();
        }
        return true;
    }

    /**
     * Drops events when the queue holds {@code writer.queue-capacity} events, counting them as {@link #offer} would:
     * capture checks it before copying a payload that would be thrown away. A full queue drops the whole event,
     * never a smaller one, even when the writer makes room before the event is offered.
     *
     * @param events how many events capture would offer
     * @return {@code true} when the queue is full and the events were counted as dropped
     */
    public boolean dropWhenFull(int events) {
        if (size.get() < configProvider.get().writer().queueCapacity()) {
            return false;
        }
        dropped.add(events);
        return true;
    }

    /**
     * Encodes the payloads of queued events ahead of {@link #drain} ({@link QueuedEvent#prepare}), oldest first,
     * until the deadline or a {@link #wake()}: the writer calls it while it cannot write, so a long outage holds
     * bytes, not item copies, and the shutdown spool has little left to encode.
     *
     * @param deadlineNanos when to stop, in {@link System#nanoTime()}
     */
    public void prepare(long deadlineNanos) {
        for (QueuedEvent event : events) {
            if (woken || System.nanoTime() - deadlineNanos >= 0) {
                return;
            }
            event.prepare();
        }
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
        if (!batch.isEmpty()) {
            signalRoom();
        }
        return batch;
    }

    /**
     * Waits while the queue is more than half full, so whoever fills it goes no faster than the writer. Gives up
     * when the writer takes nothing for five seconds (the database is down), and then no longer waits until it
     * takes events again: from then on a full queue drops events as {@link #offer} says. An interrupt ends the
     * wait and stays set.
     *
     * <p>Only for threads that may be held up, never one that runs the game.
     */
    public void awaitRoom() {
        awaitRoom(STALLED_NANOS);
    }

    /**
     * {@link #awaitRoom()} with another patience.
     *
     * @param stalledNanos how long to wait for a writer that takes nothing
     */
    void awaitRoom(long stalledNanos) {
        int enough = configProvider.get().writer().queueCapacity() / 2;
        if (stalled || size.get() <= enough) {
            return;
        }
        lock.lock();
        waitingForRoom.incrementAndGet();
        try {
            while (!stalled && size.get() > enough) {
                if (!room.await(stalledNanos, TimeUnit.NANOSECONDS)) {
                    stalled = true;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            waitingForRoom.decrementAndGet();
            lock.unlock();
        }
    }

    /**
     * Takes every event, for the shutdown spool. Payloads are encoded until the deadline; after it, an event whose
     * payload is not encoded yet is taken without its items ({@link QueuedEvent#resolveWithoutItems}), so a long
     * queue of item copies cannot hold the shutdown past its timeout.
     *
     * @param encodeByNanos when to stop encoding, in {@link System#nanoTime()}
     * @return the events, and how many lost their items
     */
    public @NotNull Remaining drainAll(long encodeByNanos) {
        List<PendingEvent> all = new ArrayList<>(Math.max(16, size.get()));
        int withoutItems = 0;
        for (QueuedEvent event = events.poll(); event != null; event = events.poll()) {
            size.decrementAndGet();
            if (!event.encoded() && System.nanoTime() - encodeByNanos >= 0) {
                withoutItems++;
                all.add(event.resolveWithoutItems());
            } else {
                all.add(event.resolve());
            }
        }
        signalRoom();
        return new Remaining(all, withoutItems);
    }

    /**
     * What {@link #drainAll} took.
     *
     * @param events       the events, oldest first
     * @param withoutItems how many were taken without their items, the deadline having passed
     */
    public record Remaining(@NotNull List<PendingEvent> events, int withoutItems) {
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

    /** Lets the threads in {@link #awaitRoom} look again. */
    private void signalRoom() {
        stalled = false;
        if (waitingForRoom.get() == 0) {
            return;
        }
        lock.lock();
        try {
            room.signalAll();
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
