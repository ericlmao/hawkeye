package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

public class EventIntakeTest {

    /** What a batch or a spool file may hold in memory was passed by whatever the last event had. */
    @Test
    public void onlyAnEventThatIsTooLargeByItselfPassesTheBytesOfABatch() {
        EventIntake intake = new EventIntake();
        intake.putBack(Stream.of(4, 6, 1, 50, 3, 0, 7).map(bytes -> new PendingEvent(bytes, "world", 0,
                Actor.source("tnt"), Action.BLOCK_BREAK, null, null, 0, new byte[bytes])).toList());

        List<List<Integer>> batches = new ArrayList<>();
        while (!intake.isEmpty()) {
            List<PendingEvent> head = intake.head(5, 10);
            batches.add(head.stream().map(event -> event.data().length).toList());
            intake.remove(head.size());
        }

        assertEquals(List.of(List.of(4, 6), List.of(1), List.of(50), List.of(3, 0, 7)), batches);
    }
}
