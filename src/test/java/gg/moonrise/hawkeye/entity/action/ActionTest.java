package gg.moonrise.hawkeye.entity.action;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

public class ActionTest {

    @Test
    public void everyCodeRoundTrips() {
        for (Action action : Action.values()) {
            assertEquals(Optional.of(action), Action.byCode(action.code()));
        }
        assertEquals(Optional.empty(), Action.byCode(63));
        assertEquals(Optional.empty(), Action.byCode(-1));
    }

    @Test
    public void storedCodesNeverChange() {
        assertEquals(1, Action.BLOCK_BREAK.code());
        assertEquals(2, Action.BLOCK_PLACE.code());
        assertEquals(10, Action.CONTAINER_DEPOSIT.code());
        assertEquals(12, Action.VIRTUAL_DEPOSIT.code());
        assertEquals(13, Action.VIRTUAL_WITHDRAW.code());
        assertEquals(30, Action.ENTITY_KILL.code());
        assertEquals(41, Action.COMMAND.code());
        assertEquals(51, Action.QUIT.code());
        assertEquals(52, Action.SNAPSHOT_JOIN.code());
        assertEquals(53, Action.SNAPSHOT_QUIT.code());
        assertEquals(54, Action.SNAPSHOT_TELEPORT.code());
        assertEquals(55, Action.SNAPSHOT_DEATH.code());
    }

    @Test
    public void snapshotsVirtualContainersAndGrowthAreNeverRolledBackAndOnlyWorldFamiliesHaveASubject() {
        Set<ActionFamily> withSubject = EnumSet.of(ActionFamily.BLOCK, ActionFamily.CONTAINER, ActionFamily.ITEM,
                ActionFamily.ENTITY);
        for (ActionFamily family : ActionFamily.values()) {
            assertEquals(withSubject.contains(family), family.hasSubject(), family.name());
        }
        assertArrayEquals(new Action[] {Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW, Action.VIRTUAL_DEPOSIT,
                Action.VIRTUAL_WITHDRAW}, Action.of(ActionFamily.CONTAINER));
        assertEquals(6, Action.of(ActionFamily.BLOCK).length);
        for (Action action : new Action[] {Action.SNAPSHOT_JOIN, Action.SNAPSHOT_QUIT, Action.SNAPSHOT_TELEPORT,
                Action.SNAPSHOT_DEATH, Action.VIRTUAL_DEPOSIT, Action.VIRTUAL_WITHDRAW, Action.BLOCK_GROW}) {
            assertFalse(action.reversible(), action.name());
        }
        for (Action action : new Action[] {Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW, Action.ENTITY_SPAWN,
                Action.ENTITY_REMOVE}) {
            assertTrue(action.reversible(), action.name());
        }
    }
}
