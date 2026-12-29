package gg.moonrise.hawkeye.core.queue.id;

import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.event.EventOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jetbrains.annotations.NotNull;

/**
 * Renumbers captured events onto the one-second grid ({@link EventIds#slotStamp(long, int)}). Events
 * are buffered by slot until the slot has closed, then sorted in {@link EventOrder}'s fixed order and
 * ranked 0, 1, 2, ... so the archive can rebuild every rank from the stored rows alone.
 *
 * <p>Each slot keeps its rank counter after it is taken, so events of that slot that arrive later (a
 * forced partial take, a late event) continue the numbering and no rank is issued twice. Only the
 * newest {@link #RETAINED_SLOTS} counters are kept; dropping older ones raises the floor, so an event
 * stamped for a forgotten slot is numbered in the oldest retained slot instead.
 *
 * <p>Used by the writer thread only. It never reads a clock: the caller passes the time, so the result
 * depends on its input alone. {@link #pending()} may be read from any thread.
 */
public final class IdAssigner {

    /** How long after a second ends its slot stays open: game threads may still be queueing its events. */
    public static final long GRACE_MILLIS = 250;

    /** How many of the newest slots keep their rank counters. */
    public static final int RETAINED_SLOTS = 120;

    /**
     * The fixed order of one server's events of a slot: events not ordered by place first, by capture
     * stamp; then every other event by world, packed position and capture stamp. The order they were
     * added breaks any remaining tie, so the sort is total and deterministic.
     */
    private static final Comparator<Buffered> ORDER = (first, second) -> {
        int byPlace = Boolean.compare(first.placed(), second.placed());
        if (byPlace != 0) {
            return byPlace;
        }
        if (first.placed()) {
            int world = first.event().world().compareTo(second.event().world());
            if (world != 0) {
                return world;
            }
            int position = Long.compare(first.event().position(), second.event().position());
            if (position != 0) {
                return position;
            }
        }
        int stamp = Long.compare(first.event().stamp(), second.event().stamp());
        return stamp != 0 ? stamp : Long.compare(first.sequence(), second.sequence());
    };

    private final int maxRank;
    private final TreeMap<Long, List<Buffered>> buffered = new TreeMap<>();
    private final TreeMap<Long, Integer> counters = new TreeMap<>();
    private long floor;
    private long sequence;
    private volatile int pending;
    /** The list of the slot the last event was added to, while it is still in {@link #buffered}; else null. */
    private List<Buffered> lastList;
    private long lastSlot;

    /** An assigner with the full {@link EventIds#MAX_RANK} ranks per slot. */
    public IdAssigner() {
        this(EventIds.MAX_RANK);
    }

    /**
     * An assigner with a smaller rank limit, so tests can fill a slot quickly.
     *
     * @param maxRank the largest rank issued in one slot
     */
    IdAssigner(int maxRank) {
        this.maxRank = maxRank;
    }

    /**
     * Buffers captured events by slot: the slot of their capture stamp, or the floor when that is later.
     *
     * @param events the events, with capture stamps
     */
    public void add(@NotNull List<PendingEvent> events) {
        int added = 0;
        try {
            for (PendingEvent event : events) {
                long slot = Math.max(EventIds.stampSlot(event.stamp()), floor);
                if (lastList == null || slot != lastSlot) {
                    lastList = buffered.computeIfAbsent(slot, key -> new ArrayList<>());
                    lastSlot = slot;
                }
                lastList.add(new Buffered(event, EventOrder.byPlace(event.action().code()), sequence++));
                added++;
            }
        } finally {
            pending += added;
        }
    }

    /**
     * Removes the events of every closed slot and gives them their final stamps.
     *
     * @param nowMillis the current time in Unix milliseconds
     * @param all       {@code true} to take every slot, closed or not (a flush or shutdown)
     * @return copies of the events whose stamp is {@code slotStamp(slot, rank)}, in id order
     */
    public @NotNull List<PendingEvent> take(long nowMillis, boolean all) {
        lastList = null;
        List<PendingEvent> out = new ArrayList<>();
        while (!buffered.isEmpty()) {
            long slot = buffered.firstKey();
            if (!all && !closed(slot, nowMillis)) {
                break;
            }
            List<Buffered> entries = buffered.pollFirstEntry().getValue();
            // Before the work that needs memory: a count that stayed too high would keep the writer from taking more.
            pending -= entries.size();
            entries.sort(ORDER);
            int rank = counters.getOrDefault(slot, 0);
            int numbered = 0;
            for (Buffered entry : entries) {
                if (rank > maxRank) {
                    break;
                }
                out.add(entry.event().withStamp(EventIds.slotStamp(slot, rank++)));
                numbered++;
            }
            counters.put(slot, rank);
            if (numbered < entries.size()) {
                // The slot is full: the rest moves on to the next slot, which is never older than they are.
                buffered.computeIfAbsent(slot + 1, key -> new ArrayList<>())
                        .addAll(entries.subList(numbered, entries.size()));
                pending += entries.size() - numbered;
            }
        }
        forgetOldCounters();
        return out;
    }

    /**
     * Raises the floor: events of earlier slots are numbered in the floor slot. Never lowers it.
     *
     * @param slot the smallest slot to issue ranks in
     */
    public void floor(long slot) {
        if (slot > floor) {
            floor = slot;
            rebase();
        }
    }

    /**
     * The current floor: events stamped for an earlier slot are numbered in this one. A caller that
     * feeds events in time order compares their slots with it to count the events it moves forward.
     *
     * @return the smallest slot ranks are issued in
     */
    public long floorSlot() {
        return floor;
    }

    /**
     * Buffered events not yet taken.
     *
     * @return the count
     */
    public int pending() {
        return pending;
    }

    /** Forgets the buffered events. The ranks issued so far stay taken. */
    public void clear() {
        lastList = null;
        buffered.clear();
        pending = 0;
    }

    /**
     * Whether a slot can be numbered now: its second is over and the grace has passed, or it lies more
     * than a second ahead of the clock. Only the floor puts events that far ahead (a database whose
     * newest id is in the future, because another server's clock runs fast), and waiting for the clock
     * to reach that slot would hold them back for as long as the clocks disagree; they are numbered at
     * once and later arrivals continue the slot's ranks.
     */
    private static boolean closed(long slot, long nowMillis) {
        long end = EventIds.EPOCH_MILLIS + (slot + 1) * EventIds.SLOT_MILLIS;
        return nowMillis >= end + GRACE_MILLIS || nowMillis < end - 2L * EventIds.SLOT_MILLIS;
    }

    private void forgetOldCounters() {
        if (counters.size() <= RETAINED_SLOTS) {
            return;
        }
        while (counters.size() > RETAINED_SLOTS) {
            counters.pollFirstEntry();
        }
        floor(counters.firstKey());
    }

    /** Moves buffered events of slots below the floor into the floor slot. */
    private void rebase() {
        lastList = null;
        Map<Long, List<Buffered>> below = buffered.headMap(floor);
        if (below.isEmpty()) {
            return;
        }
        List<Buffered> moved = new ArrayList<>();
        below.values().forEach(moved::addAll);
        buffered.computeIfAbsent(floor, key -> new ArrayList<>()).addAll(moved);
        below.clear();
    }

    /**
     * A buffered event and the order it was added in.
     *
     * @param event    the event
     * @param placed   whether it is ordered by place ({@link EventOrder#byPlace}), worked out once
     * @param sequence the running count of added events, the last tie-breaker
     */
    private record Buffered(@NotNull PendingEvent event, boolean placed, long sequence) {
    }
}
