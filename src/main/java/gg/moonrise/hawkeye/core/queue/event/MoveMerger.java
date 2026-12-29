package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.event.EventOrder;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.ToIntFunction;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Adds up what hoppers and droppers move ({@code logging.hopper-merge-seconds}): equal transfers become one withdrawal
 * at the source and one deposit at the destination, with their amounts added. A hopper that never stops makes 300
 * events a minute otherwise, two for every item.
 *
 * <p>A rollback takes the events of a time and makes each of them whole or not at all, container by container. So
 * that it neither loses nor doubles items, what is held is kept in step:
 * <ul>
 * <li>The two ends of a transfer are queued as one entry and are held as one sum: both ends stand for the same
 * moves. A move with one end (an item taken from the ground, an end that is not recorded) is held on its own. The
 * writer does not end a batch between the two ends, also of a transfer queued as two events ({@link #leaves}).</li>
 * <li>Sums that share a block are released together, and so are those that share a block with one of them: the
 * containers of one line. All their events get one stamp, that of the last move among them. A time limit then
 * takes every sum of a line or none, so no container is asked for items that have moved on in an event the limit
 * leaves out. An edit is stamped before it is queued, so a move made meanwhile is newer than the break that
 * releases its line; the line then gets the stamp just before that event's, or a rollback would find what it moved
 * both in the contents the break recorded and behind the break. Only a line with a sum that began after the
 * event's stamp keeps its own: the stamps a block's sums are written with never go back.</li>
 * <li>A sum stands for what one slot holds at most ({@link #MAX_AMOUNT}, or less for an item that stacks lower),
 * so a container with one free slot can take it back.</li>
 * </ul>
 *
 * <p>A line is released:
 * <ul>
 * <li>once the first move of one of its sums is as old as the setting;</li>
 * <li>before one of its sums would pass a slot;</li>
 * <li>before any other event that is ordered by place at one of its blocks, so a container that breaks or a player
 * who takes something keeps its position among the moves; and before such an event that is no container transaction
 * at a block beside one of them, because the other half of a double chest keeps its events there.</li>
 * </ul>
 * A flush releases everything, so a lookup or a rollback on this server misses nothing. A released event is often a
 * late one of its second, which {@link IdAssigner} numbers after the others.
 *
 * <p>Used by the writer thread only; {@link #held()} may be read from any thread. It never reads a clock: the caller
 * passes the time.
 */
final class MoveMerger {

    /** Events held before all are released, so neither many containers nor large items fill the memory. */
    static final int MAX_HELD = 65_536;

    /** Payload bytes held before all are released (16 MiB). */
    static final int MAX_HELD_BYTES = 16 * 1024 * 1024;

    /** The most one event stands for, whatever a slot holds: a stack. */
    static final int MAX_AMOUNT = 64;

    /** How far ahead of the clock a held move may lie before the clock counts as set back, as {@link IdAssigner}. */
    private static final long AHEAD_MILLIS = 2_000;

    /**
     * Who moves items without a player: hoppers and hopper minecarts, and droppers. The names of
     * {@code core.service.capture.Actors.HOPPER} and {@code DISPENSER}, which this layer cannot use.
     */
    private static final Set<Actor> MOVERS = Set.of(Actor.source("hopper"), Actor.source("dispenser"));

    private static final byte[] NO_DATA = new byte[0];

    private static final Comparator<Sum> FIRST_MOVES = Comparator.comparingLong(sum -> sum.order);

    /** How many of a moved item one slot holds. */
    private final ToIntFunction<PendingEvent> slot;
    /** What is held, in the order of the first moves. */
    private final LinkedHashMap<Link, Sum> held = new LinkedHashMap<>();
    /** What is held with an end at a block. */
    private final Map<Place, Set<Sum>> ends = new HashMap<>();
    private volatile int count;
    private long bytes;
    private long started;

    /**
     * A merger.
     *
     * @param slot how many of a moved item one slot holds, asked once for every sum; a sum never passes it
     */
    MoveMerger(@NotNull ToIntFunction<PendingEvent> slot) {
        this.slot = slot;
    }

    /**
     * Holds the moves among captured events back and returns the rest, with the held moves that are due in front of
     * the event that makes them due.
     *
     * @param events  the events, in capture order
     * @param seconds how long moves are added up, 0 for not at all
     * @return the events to number now
     */
    @NotNull List<PendingEvent> add(@NotNull List<PendingEvent> events, int seconds) {
        if (held.isEmpty() && (seconds <= 0 || events.stream().noneMatch(MoveMerger::isMove))) {
            return events;
        }
        if (seconds <= 0) {
            List<PendingEvent> out = all();
            out.addAll(events);
            return out;
        }
        long window = TimeUnit.SECONDS.toMillis(seconds);
        List<PendingEvent> out = new ArrayList<>(events.size());
        for (int i = 0; i < events.size(); i++) {
            PendingEvent event = events.get(i);
            releaseUntil(event.epochMillis() - window, out);
            if (isMove(event)) {
                boolean transfer = i + 1 < events.size() && arrives(event, events.get(i + 1));
                hold(event, transfer ? events.get(++i) : null, out);
            } else {
                if (!held.isEmpty() && EventOrder.byPlace(event.action().code())) {
                    releaseAround(event, out);
                }
                out.add(event);
            }
        }
        return out;
    }

    /**
     * Releases what is due by the clock: every line with a sum whose first move is as old as the setting. When the
     * clock was set back, so that held moves lie ahead of it, everything is released: they would wait until it caught
     * up.
     *
     * @param nowMillis the time in Unix milliseconds
     * @param seconds   how long moves are added up
     * @return the events to number now
     */
    @NotNull List<PendingEvent> due(long nowMillis, int seconds) {
        List<PendingEvent> out = new ArrayList<>();
        Map.Entry<Link, Sum> first = held.firstEntry();
        boolean setBack = first != null && first.getValue().since > nowMillis + AHEAD_MILLIS;
        releaseUntil(setBack ? Long.MAX_VALUE : nowMillis - TimeUnit.SECONDS.toMillis(seconds), out);
        return out;
    }

    /**
     * Releases everything (a flush, shutdown).
     *
     * @return the events to number now
     */
    @NotNull List<PendingEvent> all() {
        List<PendingEvent> out = new ArrayList<>(count);
        releaseUntil(Long.MAX_VALUE, out);
        return out;
    }

    /**
     * How many events are held back.
     *
     * @return the count: 0 when every event passed in has been returned
     */
    int held() {
        return count;
    }

    /** Forgets what is held. */
    void clear() {
        held.clear();
        ends.clear();
        count = 0;
        bytes = 0;
    }

    private void hold(@NotNull PendingEvent event, @Nullable PendingEvent arrival, @NotNull List<PendingEvent> out) {
        Link link = Link.of(event, arrival);
        Sum sum = held.get(link);
        if (sum != null && (long) sum.amount + event.amount() > sum.most) {
            release(sum, Long.MAX_VALUE, out);
            sum = null;
        }
        if (sum == null) {
            int most = Math.max(1, Math.min(MAX_AMOUNT, slot.applyAsInt(event)));
            sum = new Sum(link, started++, event.epochMillis(), event.stamp(), most);
            held.put(link, sum);
            ends.computeIfAbsent(link.place(), ignored -> new LinkedHashSet<>()).add(sum);
            if (link.arrival() != null) {
                ends.computeIfAbsent(link.arrival(), ignored -> new LinkedHashSet<>()).add(sum);
            }
            count += link.events();
            bytes += link.data().bytes().length;
        }
        sum.last = event;
        sum.arrival = arrival;
        sum.amount += event.amount();
        if (count >= MAX_HELD || bytes >= MAX_HELD_BYTES) {
            releaseUntil(Long.MAX_VALUE, out);
        }
    }

    private void releaseUntil(long untilMillis, @NotNull List<PendingEvent> out) {
        while (!held.isEmpty() && held.firstEntry().getValue().since <= untilMillis) {
            release(held.firstEntry().getValue(), Long.MAX_VALUE, out);
        }
    }

    /** Releases what is held at an event's block and, unless it is a container transaction, at the blocks beside it. */
    private void releaseAround(@NotNull PendingEvent event, @NotNull List<PendingEvent> out) {
        releaseAt(new Place(event.world(), event.position()), event.stamp(), out);
        if (isTransaction(event)) {
            return;
        }
        int x = BlockPositions.x(event.position());
        int y = BlockPositions.y(event.position());
        int z = BlockPositions.z(event.position());
        for (int side = 0; side < 4; side++) {
            int besideX = x + (side == 0 ? -1 : side == 1 ? 1 : 0);
            int besideZ = z + (side == 2 ? -1 : side == 3 ? 1 : 0);
            if (BlockPositions.contains(besideX, y, besideZ)) {
                releaseAt(new Place(event.world(), BlockPositions.pack(besideX, y, besideZ)), event.stamp(), out);
            }
        }
    }

    private void releaseAt(@NotNull Place place, long before, @NotNull List<PendingEvent> out) {
        Set<Sum> there = ends.get(place);
        if (there != null) {
            // Its line holds every sum of this block.
            release(there.iterator().next(), before, out);
        }
    }

    /**
     * Releases a sum's line: the sum, every sum that shares a block with it, and so on. Their events are returned
     * in the order of the sums' first moves, all with one stamp: the newest among them, or the one just before
     * {@code before} when that event was stamped before their last move and after the first move of every sum.
     *
     * @param before the stamp of the event they are released in front of, {@link Long#MAX_VALUE} without one
     */
    private void release(@NotNull Sum first, long before, @NotNull List<PendingEvent> out) {
        List<Sum> line = new ArrayList<>();
        Set<Place> joined = new HashSet<>();
        first.leaving = true;
        line.add(first);
        long stamp = 0;
        long began = 0;
        for (int next = 0; next < line.size(); next++) {
            Sum sum = line.get(next);
            began = Math.max(began, sum.began);
            stamp = Math.max(stamp, sum.arrival == null ? sum.last.stamp()
                    : Math.max(sum.last.stamp(), sum.arrival.stamp()));
            // Each block once: a chest that a thousand different items pass has a thousand sums.
            if (joined.add(sum.link.place())) {
                join(sum.link.place(), line);
            }
            if (sum.link.arrival() != null && joined.add(sum.link.arrival())) {
                join(sum.link.arrival(), line);
            }
        }
        if (before <= stamp && began < before) {
            // The event was stamped before the last of these moves and queued after it (an edit). Every sum began
            // before it, so the stamp just in front of it is no older than what their blocks were written with.
            stamp = before - 1;
        }
        line.sort(FIRST_MOVES);
        for (Sum sum : line) {
            Link link = sum.link;
            held.remove(link);
            forget(link.place(), sum);
            if (link.arrival() != null) {
                forget(link.arrival(), sum);
            }
            count -= link.events();
            bytes -= link.data().bytes().length;
            out.add(sum.last.withStamp(stamp).withAmount(sum.amount));
            if (sum.arrival != null) {
                out.add(sum.arrival.withStamp(stamp).withAmount(sum.amount));
            }
        }
    }

    private void join(@NotNull Place place, @NotNull List<Sum> line) {
        for (Sum sum : ends.getOrDefault(place, Set.of())) {
            if (!sum.leaving) {
                sum.leaving = true;
                line.add(sum);
            }
        }
    }

    private void forget(@NotNull Place place, @NotNull Sum sum) {
        Set<Sum> there = ends.get(place);
        if (there != null && there.remove(sum) && there.isEmpty()) {
            ends.remove(place);
        }
    }

    /**
     * Whether an event is the withdrawal of a mover, which the deposit of the same transfer may follow: whoever
     * hands events over in parts takes that one too.
     *
     * @param event an event
     * @return whether the next event may belong to it
     */
    static boolean leaves(@NotNull PendingEvent event) {
        return event.action() == Action.CONTAINER_WITHDRAW && isMove(event);
    }

    private static boolean isMove(@NotNull PendingEvent event) {
        return isTransaction(event) && MOVERS.contains(event.actor());
    }

    private static boolean isTransaction(@NotNull PendingEvent event) {
        return event.action() == Action.CONTAINER_DEPOSIT || event.action() == Action.CONTAINER_WITHDRAW;
    }

    /** Whether a move and the event queued after it are the two ends of one transfer. */
    private static boolean arrives(@NotNull PendingEvent move, @NotNull PendingEvent next) {
        return move.action() == Action.CONTAINER_WITHDRAW && next.action() == Action.CONTAINER_DEPOSIT
                && next.actor().equals(move.actor()) && next.amount() == move.amount()
                && next.world().equals(move.world()) && next.subject().equals(move.subject())
                && Arrays.equals(next.data(), move.data());
    }

    private record Place(@NotNull String world, long position) {
    }

    /**
     * What has to be equal for two moves to be one event: who moved which item with which data out of or into which
     * container and, for a transfer, into which other one.
     *
     * @param place            the block of the move, a transfer's source
     * @param container        the container's type there
     * @param arrival          a transfer's destination, else {@code null}
     * @param arrivalContainer the container's type there
     */
    private record Link(@NotNull Actor actor, @NotNull Action action, @NotNull String subject, @NotNull Data data,
            @NotNull Place place, @Nullable String container, @Nullable Place arrival,
            @Nullable String arrivalContainer) {

        private static @NotNull Link of(@NotNull PendingEvent event, @Nullable PendingEvent arrival) {
            return new Link(event.actor(), event.action(), event.subject(),
                    Data.of(Objects.requireNonNullElse(event.data(), NO_DATA)),
                    new Place(event.world(), event.position()), event.secondary(),
                    arrival == null ? null : new Place(arrival.world(), arrival.position()),
                    arrival == null ? null : arrival.secondary());
        }

        private int events() {
            return arrival == null ? 1 : 2;
        }
    }

    /**
     * A payload as a part of a key, hashed once: every sum is looked up, held and let go by it.
     *
     * @param bytes the payload
     * @param hash  its hash
     */
    private record Data(byte @NotNull [] bytes, int hash) {

        private static @NotNull Data of(byte @NotNull [] bytes) {
            return new Data(bytes, Arrays.hashCode(bytes));
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Data data && hash == data.hash && Arrays.equals(bytes, data.bytes);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    /** Equal moves added up. It is its own key where sums are collected: two are never equal. */
    private static final class Sum {

        private final Link link;
        private final long order;
        private final long since;
        /** The stamp of the first move. */
        private final long began;
        private final int most;
        private PendingEvent last;
        private @Nullable PendingEvent arrival;
        private int amount;
        private boolean leaving;

        private Sum(@NotNull Link link, long order, long since, long began, int most) {
            this.link = link;
            this.order = order;
            this.since = since;
            this.began = began;
            this.most = most;
        }
    }
}
