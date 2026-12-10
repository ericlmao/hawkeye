package gg.moonrise.hawkeye.util.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.action.ActionFamily;
import org.junit.jupiter.api.Test;

public class EventOrderTest {

    @Test
    public void messageSessionAndSnapshotActionsAreOrderedByTimeAndEveryOtherActionByPlace() {
        for (Action action : Action.values()) {
            boolean aboutAPlayer = action.family() == ActionFamily.MESSAGE || action.family() == ActionFamily.SESSION
                    || action.family() == ActionFamily.SNAPSHOT;
            assertEquals(!aboutAPlayer, EventOrder.byPlace(action.code()), action.name());
        }
        // The rule also covers the codes no action uses yet: 40-59 are ordered by time.
        assertTrue(EventOrder.byPlace(0));
        assertTrue(EventOrder.byPlace(39));
        assertFalse(EventOrder.byPlace(40));
        assertFalse(EventOrder.byPlace(59));
        assertTrue(EventOrder.byPlace(60));
        assertTrue(EventOrder.byPlace(255));
    }
}
