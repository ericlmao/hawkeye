package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.config.file.WriterSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.Queued;
import gg.moonrise.hawkeye.entity.event.QueuedEdit;
import gg.moonrise.hawkeye.entity.event.QueuedEvent;
import gg.moonrise.hawkeye.entity.event.QueuedPair;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The hand-off between the game threads and the writer. {@link #offer} is lock-free and never blocks:
 * when the queue holds {@code writer.queue-capacity} events (the database is down and the disk takes no events
 * either) new events are dropped and counted. The writer sleeps in {@link #awaitWork} until a full
 * batch is waiting, the flush interval passes or {@link #wake()} is called, and in {@link #pause} (while
 * the database is unreachable) until {@link #wake()} is called or the delay passes: a backed-up queue
 * does not end a pause, so the writer never spins on a queue it cannot drain. An event whose payload is still
 * to be encoded ({@link QueuedEvent}) is resolved by {@link #drain}, on the writer's thread. The two ends of a transfer
 * are one entry ({@link QueuedPair}) that counts as two events.
 *
 * <p>An edit that changes whole chunks queues each as one entry ({@link QueuedEdit}), in order with the single
 * events but counted apart, so a large edit takes no place from what players do, nor do they hold an edit up. An edit
 * produces them faster than they are written: on a thread that may be held up it calls {@link #awaitRoom} before it
 * begins the next chunk.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class EventQueue {

    /** How long {@link #awaitRoom} waits for a writer that takes nothing. */
    private static final long STALLED_NANOS = TimeUnit.SECONDS.toNanos(5);

    private final @NotNull HawkeyeConfigProvider configProvider;
    private final ConcurrentLinkedQueue<Queued> events = new ConcurrentLinkedQueue<>();
    /** Events waiting, without the edits: a pair counts as two. */
    private final AtomicInteger size = new AtomicInteger();
    /** Blocks of the edits waiting. */
    private final AtomicInteger editedBlocks = new AtomicInteger();
    private final LongAdder accepted = new LongAdder();
    private final LongAdder dropped = new LongAdder();
    private final ReentrantLock lock = new ReentrantLock();
    /** Signalled by a full batch, by {@link #wake()} and by whoever waits for room. */
    private final Condition work = lock.newCondition();
    /** Signalled by {@link #wake()} only. */
    private final Condition woke = lock.newCondition();
    /** Signalled when the writer took events while someone waits in {@link #awaitRoom}. */
    private final Condition room = lock.newCondition();
    private final AtomicInteger waitingForRoom = new AtomicInteger();
    private volatile boolean woken;
    /** Whether the last wait for room ended without the writer taking anything. */
    private volatile boolean stalled;
    /** When the writer last stored something, in {@link System#nanoTime()}. */
    private volatile long progressNanos = System.nanoTime();
    /** Whether the last events are being taken: whatever comes now is not written any more. */
    private volatile boolean closed;
    private final AtomicBoolean told = new AtomicBoolean();
    /** The edit whose events are being taken; used by the writer thread only. */
    private @Nullable QueuedEdit taking;
    /** {@link #accepted} when {@link #prepare} last left nothing to encode; used by the writer thread only. */
    private long prepared;
    /** What was taken of {@link #accepted}; written by the writer thread only. */
    private volatile long taken;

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
        // Counted first: whoever reads the count then never misses an event ahead of theirs.
        accepted.increment();
        events.add(event);
        if (queued % writer.batchSize() == 0) {
            signalBatch();
        }
        return true;
    }

    /**
     * Queues two events that belong together, one right behind the other, or drops both: with room for one only,
     * a transfer would be recorded as items that vanished.
     *
     * @param pair the events, ready or with their payloads still to be encoded
     * @return {@code false} when there was no room for both and they were dropped
     */
    public boolean offer(@NotNull QueuedPair pair) {
        WriterSettings writer = configProvider.get().writer();
        // Never counted before there is room for both, or a single event could be refused the last place for a pair
        // that does not get it either.
        int before = size.getAndUpdate(waiting ->
                waiting > writer.queueCapacity() - QueuedPair.EVENTS ? waiting : waiting + QueuedPair.EVENTS);
        if (before > writer.queueCapacity() - QueuedPair.EVENTS) {
            dropped.add(QueuedPair.EVENTS);
            return false;
        }
        accepted.add(QueuedPair.EVENTS);
        events.add(pair);
        if (before / writer.batchSize() != (before + QueuedPair.EVENTS) / writer.batchSize()) {
            signalBatch();
        }
        return true;
    }

    /**
     * Queues what an edit does to a piece of the world. A source that may be held up is never refused while the
     * writer works, even over the capacity: it waits in {@link #awaitRoom} before it begins more. Without that, the
     * edit is dropped once as many blocks wait as the queue holds events.
     *
     * @param edit    the edit's part
     * @param mayWait whether its source calls {@link #awaitRoom}
     * @return {@code false} when it was dropped
     */
    public boolean offer(@NotNull QueuedEdit edit, boolean mayWait) {
        int blocks = edit.blocks();
        if (closed || (stalled || !mayWait)
                && editedBlocks.get() >= configProvider.get().writer().queueCapacity()) {
            return refuse(blocks);
        }
        accepted.add(blocks);
        editedBlocks.addAndGet(blocks);
        events.add(edit);
        if (closed && events.remove(edit)) {
            // Closed in between, and not among the last ones taken.
            editedBlocks.addAndGet(-blocks);
            return refuse(blocks);
        }
        signalBatch();
        return true;
    }

    /**
     * Drops events when the queue holds {@code writer.queue-capacity} events, counting them as {@link #offer} would:
     * capture checks it before copying a payload that would be thrown away. A full queue drops the whole event,
     * never a smaller one, even when the writer makes room before the event is offered. One free place counts as room;
     * capture asks {@link #dropPairWhenFull} for a pair.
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
     * Drops a pair of events when there is no room for both, counting them as {@link #offer(QueuedPair)} would: the
     * same check as {@link #dropWhenFull}, for capture that would copy a payload for a {@link QueuedPair}.
     *
     * @return {@code true} when both events were counted as dropped
     */
    public boolean dropPairWhenFull() {
        if (size.get() <= configProvider.get().writer().queueCapacity() - QueuedPair.EVENTS) {
            return false;
        }
        dropped.add(QueuedPair.EVENTS);
        return true;
    }

    /**
     * Encodes the payloads of queued events ahead of {@link #drain} ({@link QueuedEvent#prepare}), oldest first,
     * until the deadline or a {@link #wake()}: the writer calls it while it can neither write the events nor keep them
     * on disk, so a long outage holds bytes, not item copies, and the shutdown spool has little left to encode. It
     * calls it about once a second, so a queue that was walked to its end is not walked again before more is queued.
     *
     * @param deadlineNanos when to stop, in {@link System#nanoTime()}
     */
    public void prepare(long deadlineNanos) {
        // In this order: an event counts in size first, then in accepted, and is added last. One that is counted here
        // but not added yet is missing below.
        long queued = accepted.sum();
        int waiting = size.get();
        if (queued == prepared) {
            return;
        }
        int met = 0;
        for (Queued entry : events) {
            if (woken) {
                return;
            }
            // Not a switch over the types: the writer comes here too seldom for it to be compiled, and it costs more.
            if (entry instanceof QueuedEvent event) {
                if (!prepare(event, deadlineNanos)) {
                    return;
                }
                met++;
            } else if (entry instanceof QueuedPair pair) {
                if (!prepare(pair.first(), deadlineNanos) || !prepare(pair.second(), deadlineNanos)) {
                    return;
                }
                met += QueuedPair.EVENTS;
            }
            // An edit holds no items.
        }
        if (met >= waiting) {
            prepared = queued;
        }
    }

    /** Encodes one payload, unless the deadline has passed. Reading the clock costs more than passing an entry by. */
    private static boolean prepare(@NotNull QueuedEvent event, long deadlineNanos) {
        if (event.encoded()) {
            return true;
        }
        if (System.nanoTime() - deadlineNanos >= 0) {
            return false;
        }
        event.prepare();
        return true;
    }

    /**
     * The oldest events whose payloads are still to be encoded, for {@link AheadEncoder}. They stay queued.
     *
     * @param entries how many entries of the queue to look at, a pair counting as two
     * @return the events, oldest first
     */
    @NotNull List<QueuedEvent> unencoded(int entries) {
        List<QueuedEvent> found = new ArrayList<>();
        int left = entries;
        for (Queued queued : events) {
            if (left-- <= 0) {
                break;
            }
            switch (queued) {
                case QueuedEvent event -> addUnencoded(event, found);
                case QueuedPair pair -> {
                    left--;
                    addUnencoded(pair.first(), found);
                    addUnencoded(pair.second(), found);
                }
                case QueuedEdit ignored -> {
                    // Holds no items.
                }
            }
        }
        return found;
    }

    private static void addUnencoded(@NotNull QueuedEvent event, @NotNull List<QueuedEvent> found) {
        if (!event.encoded()) {
            found.add(event);
        }
    }

    /**
     * Takes events, oldest first, encoding the payloads capture left for later.
     *
     * @param max how many are enough; the last part of an edit may go over it, and the second event of a pair
     * @return the events
     */
    public @NotNull List<PendingEvent> drain(int max) {
        List<PendingEvent> batch = new ArrayList<>(Math.min(max, Math.max(16, size())));
        boolean took = false;
        while (batch.size() < max) {
            if (taking != null) {
                takePart(taking, batch);
                took = true;
                continue;
            }
            Queued next = events.poll();
            if (next == null) {
                break;
            }
            took = true;
            switch (next) {
                case QueuedEvent event -> {
                    size.decrementAndGet();
                    taken++;
                    batch.add(event.resolve());
                }
                case QueuedPair pair -> {
                    size.addAndGet(-QueuedPair.EVENTS);
                    taken += QueuedPair.EVENTS;
                    batch.add(pair.first().resolve());
                    batch.add(pair.second().resolve());
                }
                case QueuedEdit edit -> taking = edit;
            }
        }
        // Also without an event: an edit that changed nothing after all made room too.
        if (took) {
            signalRoom();
        }
        return batch;
    }

    private void takePart(@NotNull QueuedEdit edit, @NotNull List<PendingEvent> into) {
        boolean more = false;
        try {
            more = edit.take(into);
        } finally {
            if (!more) {
                taking = null;
                editedBlocks.addAndGet(-edit.blocks());
                taken += edit.blocks();
            }
        }
    }

    /**
     * Waits while the blocks of edits take more than half of their room, so whoever fills it goes no faster than the
     * writer. Single events do not count: a server whose hoppers keep the writer busy would hold every edit up for
     * good. Gives up when the writer neither takes nor stores anything for five seconds (the database is down), and
     * then no longer waits until it does again: from then on a full queue drops what is offered. An interrupt ends
     * the wait and stays set.
     *
     * <p>Only for threads that may be held up: never one that runs the game, nor one that holds a lock such a
     * thread may want.
     */
    public void awaitRoom() {
        awaitRoom(STALLED_NANOS);
    }

    /**
     * {@link #awaitRoom()} with another patience.
     *
     * @param stalledNanos how long to wait for a writer that does nothing
     */
    void awaitRoom(long stalledNanos) {
        if (!crowded()) {
            return;
        }
        lock.lock();
        waitingForRoom.incrementAndGet();
        // The writer may be waiting for a full batch, which is not going to come while this waits for the writer.
        work.signalAll();
        try {
            while (crowded()) {
                if (!room.await(stalledNanos, TimeUnit.NANOSECONDS)
                        && crowded() && System.nanoTime() - progressNanos >= stalledNanos) {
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
     * Whether {@link #awaitRoom()} would wait.
     *
     * @return {@code true} while edits take more than half of their room and the writer works
     */
    public boolean crowded() {
        return !stalled && editedBlocks.get() > configProvider.get().writer().queueCapacity() / 2;
    }

    private boolean refuse(int blocks) {
        dropped.add(blocks);
        if (closed && !told.getAndSet(true)) {
            log.error("An edit goes on while the server stops; what it changes from now on is not logged");
        }
        return false;
    }

    /** Refuses edits from now on: their threads go on while the server stops, after the last events were taken. */
    public void close() {
        closed = true;
    }

    /**
     * Takes the next events for the shutdown spool, oldest first. It is called until nothing is left, so that only
     * these are in memory as events, however large the edits that wait are.
     *
     * <p>Little time is left then. Past {@code itemsBy}, an event whose payload is not encoded yet is taken without its
     * items ({@link QueuedEvent#resolveWithoutItems}). Past {@code editsBy}, what is left of the edits is left out,
     * also of one begun before, so a huge edit does not cost everything else that waits. Both are looked at before
     * each event and each part of an edit.
     *
     * @param max     how many are enough; the last part of an edit may go over it, and the second event of a pair
     * @param itemsBy when to stop encoding, in {@link System#nanoTime()}
     * @param editsBy when to stop taking edits, in {@link System#nanoTime()}
     * @return the events, what was lost, and whether more wait
     */
    public @NotNull Remaining drainLast(int max, long itemsBy, long editsBy) {
        List<PendingEvent> last = new ArrayList<>(Math.min(max, Math.max(16, size())));
        int withoutItems = 0;
        int editedLeft = 0;
        while (last.size() < max) {
            if (taking != null) {
                if (System.nanoTime() - editsBy >= 0) {
                    editedLeft += taking.left();
                    editedBlocks.addAndGet(-taking.blocks());
                    taking = null;
                } else {
                    takePart(taking, last);
                }
                continue;
            }
            Queued next = events.poll();
            if (next == null) {
                break;
            }
            boolean late = System.nanoTime() - itemsBy >= 0;
            switch (next) {
                case QueuedEvent event -> {
                    size.decrementAndGet();
                    withoutItems += addLast(event, late, last);
                }
                case QueuedPair pair -> {
                    size.addAndGet(-QueuedPair.EVENTS);
                    withoutItems += addLast(pair.first(), late, last);
                    withoutItems += addLast(pair.second(), late, last);
                }
                case QueuedEdit edit -> taking = edit;
            }
        }
        dropped.add(editedLeft);
        signalRoom();
        return new Remaining(last, withoutItems, editedLeft, taking != null || !events.isEmpty());
    }

    /** Adds an event, without its items when it is late and they are not encoded; returns how many that were. */
    private static int addLast(@NotNull QueuedEvent event, boolean late, @NotNull List<PendingEvent> last) {
        boolean bare = late && !event.encoded();
        last.add(bare ? event.resolveWithoutItems() : event.resolve());
        return bare ? 1 : 0;
    }

    /**
     * What {@link #drainLast} took.
     *
     * @param events       the events, oldest first
     * @param withoutItems how many were taken without their items, their deadline having passed
     * @param editedLeft   how many blocks of edits were left out, their deadline having passed
     * @param more         whether anything is left to take
     */
    public record Remaining(@NotNull List<PendingEvent> events, int withoutItems, int editedLeft, boolean more) {
    }

    /**
     * Gives up everything that waits, because it can be kept nowhere.
     *
     * @param taken how many events are lost that were taken before
     * @return how many events and blocks of edits are lost with them; they count as dropped
     */
    int abandon(int taken) {
        int lost = taken;
        for (Queued next = taking != null ? taking : events.poll(); next != null; next = events.poll()) {
            switch (next) {
                case QueuedEvent ignored -> {
                    size.decrementAndGet();
                    lost++;
                }
                case QueuedPair ignored -> {
                    size.addAndGet(-QueuedPair.EVENTS);
                    lost += QueuedPair.EVENTS;
                }
                case QueuedEdit edit -> {
                    editedBlocks.addAndGet(-edit.blocks());
                    lost += edit.left();
                }
            }
        }
        taking = null;
        dropped.add(lost);
        signalRoom();
        return lost;
    }

    /**
     * Waits until a full batch is queued, someone waits in {@link #awaitRoom}, {@link #wake()} is called or the
     * timeout passes.
     *
     * @param timeoutMillis the longest wait
     * @throws InterruptedException when the writer thread is interrupted
     */
    public void awaitWork(long timeoutMillis) throws InterruptedException {
        long remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        lock.lock();
        try {
            while (!woken && waitingForRoom.get() == 0 && size() < configProvider.get().writer().batchSize()
                    && remaining > 0) {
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
     * @return whether it was woken
     * @throws InterruptedException when the writer thread is interrupted
     */
    public boolean pause(long delayMillis) throws InterruptedException {
        long remaining = TimeUnit.MILLISECONDS.toNanos(delayMillis);
        lock.lock();
        try {
            while (!woken && remaining > 0) {
                remaining = woke.awaitNanos(remaining);
            }
            return woken;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether {@link #wake()} was called and nothing has consumed that yet.
     *
     * @return {@code true} when the next {@link #pause} or {@link #awaitWork} returns at once
     */
    public boolean woken() {
        return woken;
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
     * Tells the queue that the writer stored a batch. It takes many batches at once, so the queue would not see for
     * a while that a slow database still works.
     */
    public void progressed() {
        progressNanos = System.nanoTime();
        stalled = false;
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
     * Events waiting to be written, an edit's blocks as one each.
     *
     * @return the queue length
     */
    public int size() {
        return size.get() + editedBlocks.get();
    }

    /**
     * Events waiting that belong to no edit.
     *
     * @return the count
     */
    int single() {
        return size.get();
    }

    /**
     * What was queued since start, an edit's blocks as one event each: once {@link #taken()} has reached it, the
     * writer has everything queued before this call.
     *
     * @return the count
     */
    public long accepted() {
        return accepted.sum();
    }

    /**
     * What the writer took since start, counted like {@link #accepted()}; an edit counts when its last event is out.
     *
     * @return the count
     */
    public long taken() {
        return taken;
    }

    /**
     * Events dropped because the queue was full, an edit's blocks as one each.
     *
     * @return the count
     */
    public long dropped() {
        return dropped.sum();
    }
}
