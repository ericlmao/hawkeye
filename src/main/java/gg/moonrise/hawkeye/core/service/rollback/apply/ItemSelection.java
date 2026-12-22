package gg.moonrise.hawkeye.core.service.rollback.apply;

import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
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

    private static final Comparator<PlannedChange.ItemEvent> BY_SIZE = Comparator
            .<PlannedChange.ItemEvent>comparingInt(event -> Math.abs(event.delta()))
            .thenComparingLong(PlannedChange.ItemEvent::event);

    /**
     * Selects the events, leaving out as few items as it can: the smallest event that makes the rest fit, or
     * the largest one and then again.
     *
     * @param events every event of the change
     * @param held   how many such items the container holds
     * @param room   how many more it takes
     * @return the selection; its {@code delta} lies between {@code -held} and {@code room}
     */
    static @NotNull ItemSelection of(@NotNull List<PlannedChange.ItemEvent> events, int held, int room) {
        long delta = events.stream().mapToLong(PlannedChange.ItemEvent::delta).sum();
        if (delta >= -(long) held && delta <= room) {
            return new ItemSelection(events, List.of(), (int) delta);
        }
        TreeSet<PlannedChange.ItemEvent> in = new TreeSet<>(BY_SIZE);
        TreeSet<PlannedChange.ItemEvent> out = new TreeSet<>(BY_SIZE);
        events.forEach(event -> (event.delta() > 0 ? in : out).add(event));
        Set<Long> left = new HashSet<>();
        while (delta > room || delta < -(long) held) {
            boolean tooMany = delta > room;
            TreeSet<PlannedChange.ItemEvent> candidates = tooMany ? in : out;
            int excess = (int) Math.min(Integer.MAX_VALUE, tooMany ? delta - room : -(long) held - delta);
            PlannedChange.ItemEvent enough = candidates.ceiling(new PlannedChange.ItemEvent(Long.MIN_VALUE, excess));
            // Never empty here: without any event left on this side the sum could not be out of range.
            PlannedChange.ItemEvent next = Objects.requireNonNullElseGet(enough, candidates::last);
            candidates.remove(next);
            left.add(next.event());
            delta -= next.delta();
        }
        return new ItemSelection(events.stream().filter(event -> !left.contains(event.event())).toList(),
                events.stream().filter(event -> left.contains(event.event())).toList(), (int) delta);
    }
}
