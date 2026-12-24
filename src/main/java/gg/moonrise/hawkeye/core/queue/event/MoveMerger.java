package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.event.EventOrder;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Adds up what hoppers and droppers move ({@code logging.hopper-merge-seconds}): moves of the same item into or out
 * of the same container become one event with their amounts added and the stamp of the last one. A hopper that never
 * stops makes 300 events a minute otherwise, two for every item.
 *
 * <p>The moves held for a place are released together: once the first of them is as old as the setting, and before
 * any other event that is ordered by that place, so a container that breaks or a player who takes something keeps its
 * position among them. A flush releases everything, so a lookup or a rollback misses nothing. A released event is
 * often a late one of its second, which {@link IdAssigner} numbers after the others.
 *
 * <p>Used by the writer thread only. It never reads a clock: the caller passes the time.
 */
final class MoveMerger {

    /** Events held before all are released, so neither many containers nor large items fill the memory. */
    static final int MAX_HELD = 65_536;

    /** Payload bytes held before all are released (16 MiB). */
    static final int MAX_HELD_BYTES = 16 * 1024 * 1024;

    /** Who moves items without a player: hoppers and hopper minecarts, and droppers. */
    private static final Set<Actor> MOVERS = Set.of(Actor.source("hopper"), Actor.source("dispenser"));

    private static final byte[] NO_DATA = new byte[0];

    /** By place, in the order of their first moves. */
    private final LinkedHashMap<Place, Moves> held = new LinkedHashMap<>();
    private int count;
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
        if (seconds <= 0 && held.isEmpty()) {
            return events;
        }
        long window = TimeUnit.SECONDS.toMillis(seconds);
        List<PendingEvent> out = new ArrayList<>();
        for (PendingEvent event : events) {
            release(event.epochMillis() - window, out);
            if (seconds > 0 && isMove(event)) {
                hold(event);
                if (count >= MAX_HELD || bytes >= MAX_HELD_BYTES) {
                    release(Long.MAX_VALUE, out);
                }
                continue;
            }
            if (EventOrder.byPlace(event.action().code())) {
                release(held.remove(new Place(event.world(), event.position())), out);
            }
            out.add(event);
        }
        return out;
    }

    /**
     * Releases the moves of every place whose first one is old enough.
     *
     * @param untilMillis the newest time of a first move to release, in Unix milliseconds; {@link Long#MAX_VALUE} for
     *                    all
     * @return the events to number now
     */
    @NotNull List<PendingEvent> release(long untilMillis) {
        List<PendingEvent> out = new ArrayList<>();
        release(untilMillis, out);
        return out;
    }

    /**
     * Whether nothing is held back.
     *
     * @return {@code true} when every event passed in has been returned
     */
    boolean isEmpty() {
        return held.isEmpty();
    }

    private void release(long untilMillis, @NotNull List<PendingEvent> out) {
        while (!held.isEmpty() && held.firstEntry().getValue().since <= untilMillis) {
            release(held.pollFirstEntry().getValue(), out);
        }
    }

    private void release(@Nullable Moves moves, @NotNull List<PendingEvent> out) {
        if (moves == null) {
            return;
        }
        moves.sums.forEach((move, sum) -> {
            out.add(sum.last.withAmount(sum.amount));
            count--;
            bytes -= move.data().capacity();
        });
    }

    private void hold(@NotNull PendingEvent event) {
        Moves moves = held.computeIfAbsent(new Place(event.world(), event.position()),
                ignored -> new Moves(event.epochMillis()));
        Sum sum = moves.sums.computeIfAbsent(Move.of(event), move -> {
            count++;
            bytes += move.data().capacity();
            return new Sum();
        });
        sum.last = event;
        sum.amount += event.amount();
    }

    private static boolean isMove(@NotNull PendingEvent event) {
        return (event.action() == Action.CONTAINER_DEPOSIT || event.action() == Action.CONTAINER_WITHDRAW)
                && MOVERS.contains(event.actor());
    }

    private record Place(@NotNull String world, long position) {
    }

    /** What has to be equal for two moves at a place to be one event. */
    private record Move(@NotNull Actor actor, @NotNull Action action, @NotNull String subject,
            @Nullable String secondary, @NotNull ByteBuffer data) {

        private static @NotNull Move of(@NotNull PendingEvent event) {
            return new Move(event.actor(), event.action(), event.subject(), event.secondary(),
                    ByteBuffer.wrap(event.data() == null ? NO_DATA : event.data()));
        }
    }

    /** The moves held for one place. */
    private static final class Moves {

        private final Map<Move, Sum> sums = new LinkedHashMap<>();
        private final long since;

        private Moves(long since) {
            this.since = since;
        }
    }

    /** Equal moves added up. */
    private static final class Sum {

        private PendingEvent last;
        private int amount;
    }
}
