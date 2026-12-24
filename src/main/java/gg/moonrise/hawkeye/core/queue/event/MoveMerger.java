package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.event.EventOrder;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Adds up what hoppers and droppers move ({@code logging.hopper-merge-seconds}): equal transfers become one withdrawal
 * at the source and one deposit at the destination, with their amounts added and the stamps of the last transfer. A
 * hopper that never stops makes 300 events a minute otherwise, two for every item.
 *
 * <p>The two ends of a transfer are queued one after the other and are held as one, so they always stand for the same
 * moves and lie in the same second: a time limit takes both or neither, and a rollback returns to the source what it
 * takes out of the destination. A move with one end (an item taken from the ground, an end that is not recorded, a
 * transfer another thread's event came between) is held on its own.
 *
 * <p>What is held is released, both ends together:
 * <ul>
 * <li>once its first move is as old as the setting;</li>
 * <li>before its amount would pass {@link #MAX_AMOUNT}, because a rollback makes an event whole or not at all;</li>
 * <li>before any other event that is ordered by place at one of its two blocks, so a container that breaks or a player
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

    /** The most one event stands for: a stack. What a rollback cannot make whole stays as it is, all of it. */
    static final int MAX_AMOUNT = 64;

    /** How far ahead of the clock a held move may lie before the clock counts as set back, as for {@link IdAssigner}. */
    private static final long AHEAD_MILLIS = 2_000;

    /**
     * Who moves items without a player: hoppers and hopper minecarts, and droppers. The names of
     * {@code core.service.capture.Actors.HOPPER} and {@code DISPENSER}, which this layer cannot use.
     */
    private static final Set<Actor> MOVERS = Set.of(Actor.source("hopper"), Actor.source("dispenser"));

    private static final byte[] NO_DATA = new byte[0];

    /** What is held, in the order of the first moves. */
    private final LinkedHashMap<Link, Sum> held = new LinkedHashMap<>();
    /** What is held with an end at a block. */
    private final Map<Place, Set<Link>> ends = new HashMap<>();
    private volatile int count;
    private long bytes;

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
        long window = TimeUnit.SECONDS.toMillis(seconds);
        List<PendingEvent> out = new ArrayList<>(events.size());
        for (int i = 0; i < events.size(); i++) {
            PendingEvent event = events.get(i);
            releaseUntil(event.epochMillis() - window, out);
            if (seconds > 0 && isMove(event)) {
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
     * Releases what is due by the clock: every transfer whose first move is as old as the setting. When the clock was
     * set back, so that held moves lie ahead of it, everything is released: they would wait until it caught up.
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

    private void hold(@NotNull PendingEvent event, @Nullable PendingEvent arrival, @NotNull List<PendingEvent> out) {
        Link link = Link.of(event, arrival);
        Sum sum = held.get(link);
        if (sum != null && (long) sum.amount + event.amount() > MAX_AMOUNT) {
            release(link, out);
            sum = null;
        }
        if (sum == null) {
            sum = new Sum(event.epochMillis());
            held.put(link, sum);
            ends.computeIfAbsent(link.place(), ignored -> new LinkedHashSet<>()).add(link);
            if (link.arrival() != null) {
                ends.computeIfAbsent(link.arrival(), ignored -> new LinkedHashSet<>()).add(link);
            }
            count += link.events();
            bytes += link.data().capacity();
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
            release(held.firstEntry().getKey(), out);
        }
    }

    /** Releases what is held at an event's block and, unless it is a container transaction, at the blocks beside it. */
    private void releaseAround(@NotNull PendingEvent event, @NotNull List<PendingEvent> out) {
        releaseAt(new Place(event.world(), event.position()), out);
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
                releaseAt(new Place(event.world(), BlockPositions.pack(besideX, y, besideZ)), out);
            }
        }
    }

    private void releaseAt(@NotNull Place place, @NotNull List<PendingEvent> out) {
        Set<Link> links = ends.get(place);
        if (links != null) {
            List.copyOf(links).forEach(link -> release(link, out));
        }
    }

    private void release(@NotNull Link link, @NotNull List<PendingEvent> out) {
        Sum sum = held.remove(link);
        out.add(sum.last.withAmount(sum.amount));
        if (sum.arrival != null) {
            out.add(sum.arrival.withAmount(sum.amount));
        }
        forget(link.place(), link);
        if (link.arrival() != null) {
            forget(link.arrival(), link);
        }
        count -= link.events();
        bytes -= link.data().capacity();
    }

    private void forget(@NotNull Place place, @NotNull Link link) {
        Set<Link> links = ends.get(place);
        if (links != null && links.remove(link) && links.isEmpty()) {
            ends.remove(place);
        }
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
    private record Link(@NotNull Actor actor, @NotNull Action action, @NotNull String subject, @NotNull ByteBuffer data,
            @NotNull Place place, @Nullable String container, @Nullable Place arrival,
            @Nullable String arrivalContainer) {

        private static @NotNull Link of(@NotNull PendingEvent event, @Nullable PendingEvent arrival) {
            return new Link(event.actor(), event.action(), event.subject(),
                    ByteBuffer.wrap(Objects.requireNonNullElse(event.data(), NO_DATA)),
                    new Place(event.world(), event.position()), event.secondary(),
                    arrival == null ? null : new Place(arrival.world(), arrival.position()),
                    arrival == null ? null : arrival.secondary());
        }

        private int events() {
            return arrival == null ? 1 : 2;
        }
    }

    /** Equal moves added up. */
    private static final class Sum {

        private final long since;
        private PendingEvent last;
        private @Nullable PendingEvent arrival;
        private int amount;

        private Sum(long since) {
            this.since = since;
        }
    }
}
