package gg.moonrise.hawkeye.core.service.rollback.apply;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;
import org.junit.jupiter.api.Test;

public class ItemSelectionTest {

    @Test
    public void wholeEventsAreChosenToFitAndAsFewItemsAsPossibleStayBehind() {
        assertEquals(List.of(1L, 2L, 3L), applied(List.of(10, 5, -3), 0, 12), "everything fits");
        assertEquals(List.of(1L), applied(List.of(10, 5), 0, 12), "the five make room for the ten");
        assertEquals(List.of(2L), applied(List.of(64, 5), 0, 12), "one too large leaves the rest");
        assertEquals(List.of(3L), applied(List.of(40, 30, 2), 0, 3), "one after the other");
        assertEquals(List.of(2L), applied(List.of(5, 5), 0, 5), "of two alike the older one stays behind");
        assertEquals(List.of(1L), applied(List.of(-4, -6), 5, 64), "only what is there comes out");
        assertEquals(List.of(1L), applied(List.of(-4, 64), 4, 0), "a full container still gives up its items");
        assertEquals(List.of(), applied(List.of(-4, 64), 0, 0), "neither side can be made");
        assertEquals(List.of(), applied(List.of(-10, 5), 0, 5), "with the deposit gone, nothing is owed for the rest");
        assertEquals(List.of(2L, 3L), applied(List.of(-3, -10, 8), 3, 64), "eight of the ten went out again");
    }

    @Test
    public void anEventMovesNothingThatWasNotThereAtItsTime() {
        // Ten of the twelve items came back from a container that stood here after the first event.
        assertEquals(List.of(2L, 3L), applied(List.of(-5, -4, 1), 12, 64, event -> event.event() == 1 ? 10 : 0));
        assertEquals(List.of(1L, 2L), applied(List.of(-2, -10), 12, 64, event -> event.event() == 1 ? 10 : 0));
        assertEquals(List.of(), applied(List.of(-10, 5), 1, 64, event -> 1), "still nothing is owed for the rest");
    }

    private static List<Long> applied(List<Integer> deltas, int held, int room) {
        return applied(deltas, held, room, event -> 0);
    }

    private static List<Long> applied(List<Integer> deltas, int held, int room,
            ToIntFunction<PlannedChange.ItemEvent> outOfReach) {
        List<PlannedChange.ItemEvent> events = new ArrayList<>();
        for (int delta : deltas) {
            events.add(new PlannedChange.ItemEvent(events.size() + 1L, delta));
        }
        ItemSelection selection = ItemSelection.of(events, held, room, outOfReach);
        assertEquals(events.size(), selection.applied().size() + selection.left().size());
        assertEquals(selection.delta(), selection.applied().stream().mapToInt(PlannedChange.ItemEvent::delta).sum());
        return selection.applied().stream().map(PlannedChange.ItemEvent::event).toList();
    }
}
