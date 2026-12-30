package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.serialize.StackSizes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * The events on their way from the queue to the database: what hoppers move is added up ({@link MoveMerger}), then
 * every event gets its final stamp ({@link IdAssigner}) and waits here until it is stored or kept on disk.
 *
 * <p>Used by the writer thread only; the counts may be read from any thread.
 */
final class EventIntake {

    /** The fewest events the assigner may hold before the writer stops draining the queue into it. */
    private static final int MIN_HELD = 32_768;

    /** What hoppers moved lately, waiting to be added up. */
    private final MoveMerger merger = new MoveMerger(event -> StackSizes.of(event.subject(), event.data()));
    /** Encodes what the writer takes next while it writes. */
    private final AheadEncoder ahead = new AheadEncoder();
    private final IdAssigner assigner = new IdAssigner();
    /** Events with final stamps; the head is the batch being retried. */
    private final ArrayDeque<PendingEvent> numbered = new ArrayDeque<>();
    private volatile int numberedCount;
    /** How many of them, from the head, were sent to the database: it may hold them, whatever it said. */
    private int sent;

    /**
     * Moves events from the queue to the numbered ones.
     *
     * @param queue        the queue
     * @param now          the time
     * @param all          whether open seconds are numbered too, and nothing waits in the {@link MoveMerger}
     * @param batchSize    the most events in one transaction
     * @param mergeSeconds how long what hoppers move is added up
     */
    void take(@NotNull EventQueue queue, long now, boolean all, int batchSize, int mergeSeconds) {
        boolean full = fill(queue, now, all, batchSize, mergeSeconds);
        number(assigner.take(now, full || all));
    }

    /**
     * Takes some of the last events from the queue, for the shutdown spool, and numbers them. What hoppers move is
     * still added up until nothing is left in the queue.
     *
     * @param queue        the queue
     * @param now          the time
     * @param most         how many events are enough
     * @param mergeSeconds how long what hoppers move is added up
     * @param itemsBy      when to stop encoding items, in {@link System#nanoTime()}
     * @param editsBy      when to stop taking edits, in {@link System#nanoTime()}
     * @return what was taken
     */
    @NotNull EventQueue.Remaining takeLast(@NotNull EventQueue queue, long now, int most, int mergeSeconds,
            long itemsBy, long editsBy) {
        ahead.start(queue, 2 * most, itemsBy);
        EventQueue.Remaining last = queue.drainLast(most, itemsBy, editsBy);
        assigner.add(merger.add(last.events(), mergeSeconds));
        if (!last.more()) {
            assigner.add(merger.all());
        }
        number(assigner.take(now, true));
        return last;
    }

    /**
     * Drains the queue into the assigner while it holds fewer than its limit. What hoppers move waits in the
     * {@link MoveMerger} on the way.
     *
     * @return {@code true} when the assigner is full, so open seconds must be taken to make room
     */
    private boolean fill(@NotNull EventQueue queue, long now, boolean all, int batchSize, int mergeSeconds) {
        int limit = Math.max(16 * batchSize, MIN_HELD);
        int room = limit - assigner.pending();
        if (room > 0) {
            // What this takes now and what it will take next, which is encoded while this is written.
            ahead.start(queue, room + limit);
            assigner.add(merger.add(take(queue, room), mergeSeconds));
        }
        assigner.add(all ? merger.all() : merger.due(now, mergeSeconds));
        return assigner.pending() >= limit;
    }

    /**
     * Takes events from the queue: as many as there is room for, and one more when the last one is a mover's
     * withdrawal, which its deposit follows. The two ends of a transfer are added up as one only when they are
     * taken together, and a queue longer than the room would cut every other batch between them.
     *
     * @param queue the queue
     * @param room  how many are enough
     * @return the events
     */
    static @NotNull List<PendingEvent> take(@NotNull EventQueue queue, int room) {
        List<PendingEvent> taken = queue.drain(room);
        if (!taken.isEmpty() && MoveMerger.leaves(taken.getLast())) {
            taken.addAll(queue.drain(1));
        }
        return taken;
    }

    private void number(@NotNull List<PendingEvent> events) {
        numbered.addAll(events);
        numberedCount = numbered.size();
    }

    /**
     * Raises the assigner's floor ({@link IdAssigner#floor}).
     *
     * @param slot the smallest slot to number events in
     */
    void floor(long slot) {
        assigner.floor(slot);
    }

    /**
     * Whether no numbered event waits.
     *
     * @return {@code true} when there is nothing to write
     */
    boolean isEmpty() {
        return numbered.isEmpty();
    }

    /**
     * The oldest numbered events. They stay until {@link #remove}.
     *
     * @param most how many at most
     * @return the events
     */
    @NotNull List<PendingEvent> head(int most) {
        return head(most, Long.MAX_VALUE);
    }

    /**
     * The oldest numbered events, but no more than some payloads. One whose payload alone is above that comes by
     * itself.
     *
     * @param most      how many at most
     * @param mostBytes how many bytes of payloads at most, unless the first event has more
     * @return the events
     */
    @NotNull List<PendingEvent> head(int most, long mostBytes) {
        int size = Math.min(most, numbered.size());
        List<PendingEvent> head = new ArrayList<>(size);
        Iterator<PendingEvent> events = numbered.iterator();
        long bytes = 0;
        while (head.size() < size) {
            PendingEvent event = events.next();
            bytes += event.data() == null ? 0 : event.data().length;
            if (bytes > mostBytes && !head.isEmpty()) {
                break;
            }
            head.add(event);
        }
        return head;
    }

    /**
     * Forgets the oldest numbered events: they are stored, or kept on disk.
     *
     * @param count how many
     */
    void remove(int count) {
        for (int i = 0; i < count; i++) {
            numbered.removeFirst();
        }
        sent = Math.max(0, sent - count);
        numberedCount = numbered.size();
    }

    /**
     * Forgets those of some events that still wait here: the database has stored them after all. What came behind them
     * stays, also when some of them, or all, are in a file by now.
     *
     * @param events a {@link #head} from earlier
     */
    void stored(@NotNull List<PendingEvent> events) {
        int count = 0;
        Iterator<PendingEvent> waiting = numbered.iterator();
        PendingEvent next = waiting.hasNext() ? waiting.next() : null;
        for (PendingEvent event : events) {
            // The very same one: they leave from the head, in their order.
            if (event == next) {
                count++;
                next = waiting.hasNext() ? waiting.next() : null;
            }
        }
        remove(count);
    }

    /**
     * Notes that the oldest numbered events are sent to the database. Should they still be here afterwards, it may have
     * stored them all the same, and packed them into the archive by the time they are sent again.
     *
     * @param count how many
     */
    void sent(int count) {
        sent = Math.max(sent, Math.min(count, numbered.size()));
    }

    /**
     * Whether the database may already hold some of the oldest numbered events.
     *
     * @return {@code true} once they were {@link #sent}
     */
    boolean maybeStored() {
        return sent > 0;
    }

    /**
     * How many events are numbered or wait to be.
     *
     * @return the count, without what is held back in the {@link MoveMerger}
     */
    int onTheirWay() {
        return assigner.pending() + numberedCount;
    }

    /**
     * How many events were taken from the queue and are here.
     *
     * @return the count
     */
    int size() {
        return merger.held() + onTheirWay();
    }

    /**
     * Takes events back that {@link #remove} forgot, in front of the others: a file for them could not be written.
     * Whether they were {@link #sent} before is forgotten too, so they count as if they were.
     *
     * @param events the events, with their final stamps, oldest first
     */
    void putBack(@NotNull List<PendingEvent> events) {
        for (PendingEvent event : events.reversed()) {
            numbered.addFirst(event);
        }
        sent += events.size();
        numberedCount = numbered.size();
    }

    /**
     * Forgets every event that is here.
     *
     * @return how many that were
     */
    int clear() {
        int size = size();
        merger.clear();
        assigner.clear();
        numbered.clear();
        sent = 0;
        numberedCount = 0;
        return size;
    }

    /**
     * Ends the encoding ahead.
     *
     * @param latestNanos how long to wait at most for an item being encoded, in {@link System#nanoTime()}
     */
    void stop(long latestNanos) {
        ahead.stop(latestNanos);
    }
}
