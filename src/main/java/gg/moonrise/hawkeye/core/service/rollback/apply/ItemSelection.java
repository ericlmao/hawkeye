package gg.moonrise.hawkeye.core.service.rollback.apply;

import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;

/**
 * Which events of an item change can be carried out in full with what a container holds and has room for. An
 * event is flagged as a whole, so it is made as a whole or left for another time: half a stack put back under a
 * flagged event could never be asked for again, and under an unflagged one would be put back twice.
 *
 * @param applied the events to carry out
 * @param left    the events to leave alone
 * @param delta   how many items the applied events move together
 */
record ItemSelection(@NotNull List<PlannedChange.ItemEvent> applied, @NotNull List<PlannedChange.ItemEvent> left,
        int delta) {

    /**
     * Selects the events, leaving out as few items as it can: the smallest event that makes the rest fit, or
     * the largest one and then again. Events that together take items out never end up putting some in: with the
     * deposit gone, the withdrawal next to it was made from that deposit, not from what the container is owed.
     *
     * @param events every event of the change
     * @param held   how many such items the container holds
     * @param space  how many more it takes
     * @return the selection; its {@code delta} lies between {@code -held} and {@code space}
     */
    static @NotNull ItemSelection of(@NotNull List<PlannedChange.ItemEvent> events, int held, int space) {
        long delta = events.stream().mapToLong(PlannedChange.ItemEvent::delta).sum();
        if (delta >= -(long) held && delta <= space) {
            return new ItemSelection(events, List.of(), (int) delta);
        }
        int room = delta < 0 ? 0 : space;
        BySize in = new BySize();
        BySize out = new BySize();
        events.stream().sorted(Comparator.comparingLong(PlannedChange.ItemEvent::event))
                .forEach(event -> (event.delta() > 0 ? in : out).add(event));
        Set<Long> left = new HashSet<>();
        while (delta > room || delta < -(long) held) {
            boolean tooMany = delta > room;
            int excess = (int) Math.min(Integer.MAX_VALUE, tooMany ? delta - room : -(long) held - delta);
            // There is always one: without any event left on this side the sum could not be out of range.
            PlannedChange.ItemEvent next = (tooMany ? in : out).take(excess);
            left.add(next.event());
            delta -= next.delta();
        }
        return without(events, left, (int) delta);
    }

    /**
     * Selects the events when some of the items there cannot be theirs.
     *
     * @param events     every event of the change
     * @param held       how many such items the container holds
     * @param space      how many more it takes
     * @param outOfReach how many of the held items an event cannot have moved
     * @return the selection
     */
    static @NotNull ItemSelection of(@NotNull List<PlannedChange.ItemEvent> events, int held, int space,
            @NotNull ToIntFunction<PlannedChange.ItemEvent> outOfReach) {
        int foreign = events.stream().filter(event -> event.delta() < 0).mapToInt(outOfReach).max().orElse(0);
        if (foreign == 0) {
            return of(events, held, space);
        }
        // First those events with only what they can reach, then all that are left with everything.
        List<PlannedChange.ItemEvent> limited = events.stream()
                .filter(event -> event.delta() > 0 || outOfReach.applyAsInt(event) > 0).toList();
        Set<Long> left = of(limited, Math.max(0, held - foreign), space).left().stream()
                .filter(event -> event.delta() < 0).map(PlannedChange.ItemEvent::event).collect(Collectors.toSet());
        // Without those the others may come out ahead, but together they still put nothing in.
        long delta = events.stream().mapToLong(PlannedChange.ItemEvent::delta).sum();
        ItemSelection rest = of(events.stream().filter(event -> !left.contains(event.event())).toList(), held,
                delta < 0 ? 0 : space);
        rest.left().forEach(event -> left.add(event.event()));
        return without(events, left, rest.delta());
    }

    private static @NotNull ItemSelection without(@NotNull List<PlannedChange.ItemEvent> events,
            @NotNull Set<Long> left, int delta) {
        return new ItemSelection(events.stream().filter(event -> !left.contains(event.event())).toList(),
                events.stream().filter(event -> left.contains(event.event())).toList(), delta);
    }

    /**
     * Events by how many items they move. A change can have hundreds of thousands of events, but they come in few
     * sizes, and the server waits meanwhile.
     */
    private static final class BySize {

        private final NavigableMap<Integer, Deque<PlannedChange.ItemEvent>> sizes = new TreeMap<>();

        /** Adds an event; of each size the oldest has to come first. */
        private void add(@NotNull PlannedChange.ItemEvent event) {
            sizes.computeIfAbsent(Math.abs(event.delta()), size -> new ArrayDeque<>()).add(event);
        }

        /** Takes the oldest of the smallest events that are large enough, or else the newest of the largest ones. */
        private @NotNull PlannedChange.ItemEvent take(int enough) {
            Integer size = sizes.ceilingKey(enough);
            Deque<PlannedChange.ItemEvent> events = sizes.get(size != null ? size : sizes.lastKey());
            PlannedChange.ItemEvent event = size != null ? events.removeFirst() : events.removeLast();
            if (events.isEmpty()) {
                sizes.remove(Math.abs(event.delta()));
            }
            return event;
        }
    }
}
