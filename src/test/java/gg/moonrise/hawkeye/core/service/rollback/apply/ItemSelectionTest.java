package gg.moonrise.hawkeye.core.service.rollback.apply;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

public class ItemSelectionTest {

    @Test
    public void wholeEventsAreChosenToFitAndAsFewItemsAsPossibleStayBehind() {
        assertEquals(List.of(1L, 2L, 3L), applied(List.of(10, 5, -3), 0, 12), "everything fits");
        assertEquals(List.of(1L), applied(List.of(10, 5), 0, 12), "the five make room for the ten");
        assertEquals(List.of(2L), applied(List.of(64, 5), 0, 12), "one too large leaves the rest");
        assertEquals(List.of(3L), applied(List.of(40, 30, 2), 0, 3), "one after the other");
        assertEquals(List.of(1L), applied(List.of(-4, -6), 5, 64), "only what is there comes out");
        assertEquals(List.of(1L), applied(List.of(-4, 64), 4, 0), "a full container still gives up its items");
        assertEquals(List.of(), applied(List.of(-4, 64), 0, 0), "neither side can be made");
        assertEquals(List.of(2L), applied(List.of(-10, 5), 0, 5), "the deposit is gone, the withdrawal goes back");
    }

    private static List<Long> applied(List<Integer> deltas, int held, int room) {
        List<PlannedChange.ItemEvent> events = new ArrayList<>();
        for (int delta : deltas) {
            events.add(new PlannedChange.ItemEvent(events.size() + 1L, delta));
        }
        ItemSelection selection = ItemSelection.of(events, held, room);
        assertEquals(events.size(), selection.applied().size() + selection.left().size());
        assertEquals(selection.delta(), selection.applied().stream().mapToInt(PlannedChange.ItemEvent::delta).sum());
        return selection.applied().stream().map(PlannedChange.ItemEvent::event).toList();
    }
}
