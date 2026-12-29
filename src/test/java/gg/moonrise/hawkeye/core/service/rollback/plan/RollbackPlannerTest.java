package gg.moonrise.hawkeye.core.service.rollback.plan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.rollback.RollbackMode;
import gg.moonrise.hawkeye.core.service.rollback.RollbackOrigin;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignSides;
import gg.moonrise.hawkeye.entity.payload.SignStyle;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

public class RollbackPlannerTest {

    private static final Actor ALEX = Actor.player(UUID.fromString("00000000-0000-0000-0000-00000000000a"), "Alex");
    private static final String STONE = "minecraft:stone";
    private static final String DIRT = "minecraft:dirt";
    private static final String AIR = "minecraft:air";
    private static final String WATER = "minecraft:water[level=0]";
    private static final String CHEST = "minecraft:chest[facing=north,type=single,waterlogged=false]";
    private static final String SIGN = "minecraft:oak_sign[rotation=0,waterlogged=false]";
    private static final String DIAMOND = "minecraft:diamond";
    private static final byte[] NO_DATA = {};
    private static final PlanOptions ALL = new PlanOptions(true, true, null);

    private final RollbackPlanner planner = new RollbackPlanner(
            state -> state.startsWith("minecraft:chest") || state.startsWith("minecraft:barrel"));

    @Test
    public void rollbackPutsBackWhatWasThereBeforeTheOldestEvent() {
        List<StoredEvent> events = List.of(
                block(1, Action.BLOCK_BREAK, 0, 64, 0, STONE, AIR),
                block(2, Action.BLOCK_PLACE, 0, 64, 0, DIRT, AIR),
                block(3, Action.BLOCK_BREAK, 0, 64, 0, DIRT, AIR),
                block(4, Action.BLOCK_PLACE, 1, 64, 0, STONE, WATER),
                block(5, Action.BLOCK_CHANGE, 2, 64, 0, DIRT, "minecraft:grass_block[snowy=false]"));

        RollbackPlan plan = planner.plan(RollbackMode.ROLLBACK, events, ALL);

        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), plan.eventIds());
        assertEquals(List.of(
                setBlock(0, 64, 0, STONE, 1, 2, 3),
                setBlock(1, 64, 0, WATER, 4),
                changed(2, "minecraft:grass_block[snowy=false]", 5)), plan.changes().toList());
    }

    @Test
    public void restorePutsBackWhatTheNewestEventMade() {
        List<StoredEvent> events = List.of(
                block(1, Action.BLOCK_BREAK, 0, 64, 0, STONE, AIR),
                block(2, Action.BLOCK_PLACE, 0, 64, 0, DIRT, AIR),
                block(3, Action.BLOCK_PLACE, 1, 64, 0, STONE, WATER),
                block(4, Action.BLOCK_BREAK, 1, 64, 0, STONE, null),
                block(5, Action.BLOCK_CHANGE, 2, 64, 0, DIRT, "minecraft:grass_block[snowy=false]"));

        RollbackPlan plan = planner.plan(RollbackMode.RESTORE, events, ALL);

        assertEquals(List.of(
                setBlock(0, 64, 0, DIRT, 1, 2),
                setBlock(1, 64, 0, AIR, 3, 4),
                changed(2, DIRT, 5)), plan.changes().toList());
    }

    @Test
    public void thePlanDoesNotDependOnTheOrderEventsArriveIn() {
        List<StoredEvent> events = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            events.add(block(i + 1, i % 2 == 0 ? Action.BLOCK_BREAK : Action.BLOCK_PLACE, i % 5, 64, i % 3,
                    i % 2 == 0 ? STONE : DIRT, AIR));
        }
        RollbackPlan ordered = planner.plan(RollbackMode.ROLLBACK, events, ALL);
        List<StoredEvent> shuffled = new ArrayList<>(events);
        Collections.shuffle(shuffled, new Random(7));
        assertEquals(ordered, planner.plan(RollbackMode.ROLLBACK, shuffled, ALL));
    }

    @Test
    public void aBrokenContainerGetsItsContentsBack() {
        List<Payload.Slot> slots =
                List.of(new Payload.Slot(0, new byte[] {1, 2}), new Payload.Slot(13, new byte[] {3}));
        StoredEvent broke = block(1, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR, new Payload.Inventory(slots));

        RollbackPlan plan = planner.plan(RollbackMode.ROLLBACK, List.of(broke), ALL);

        PlannedChange.SetBlock set = assertInstanceOf(PlannedChange.SetBlock.class, plan.changes().findFirst()
                .orElseThrow());
        assertEquals(CHEST, set.state());
        assertEquals(List.of(returned(slots, Long.MIN_VALUE, 1)), set.swap().arriving());
        PlannedChange.SetBlock restored = assertInstanceOf(PlannedChange.SetBlock.class,
                planner.plan(RollbackMode.RESTORE, List.of(broke), ALL).changes().findFirst().orElseThrow());
        assertEquals(AIR, restored.state());
        assertEquals(new ContainerSwap(List.of(), List.of(returned(slots, Long.MIN_VALUE, 1)),
                ContainerSwap.Span.ALWAYS, true, List.of()),
                restored.swap(), "what was in it goes with it again");
    }

    @Test
    public void containerChangesFollowTheContainerTheyHappenedIn() {
        List<Payload.Slot> slots = List.of(new Payload.Slot(0, new byte[] {1}));
        StoredEvent broke = block(3, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR, new Payload.Inventory(slots));
        List<StoredEvent> replacedTwice = List.of(
                item(2, Action.CONTAINER_DEPOSIT, DIAMOND, 1, null),
                broke,
                block(4, Action.BLOCK_PLACE, 0, 64, 0, "minecraft:barrel", AIR),
                item(5, Action.CONTAINER_DEPOSIT, DIAMOND, 2, null),
                block(6, Action.BLOCK_BREAK, 0, 64, 0, "minecraft:barrel", AIR),
                block(7, Action.BLOCK_PLACE, 0, 64, 0, CHEST, AIR),
                item(8, Action.CONTAINER_DEPOSIT, DIAMOND, 4, null));
        ContainerSwap.Returned second = returned(List.of(), 4, 6, adjust(DIAMOND, new PlannedChange.ItemEvent(5, -2)));
        assertEquals(List.of(
                replaced(DIAMOND, new PlannedChange.ItemEvent(8, -4)),
                swapped(CHEST, new ContainerSwap(List.of(returned(slots, Long.MIN_VALUE, 3), second),
                        List.of(), new ContainerSwap.Span(7, Long.MAX_VALUE), false, List.of()), 3, 4, 6, 7, 5),
                adjust(DIAMOND, new PlannedChange.ItemEvent(2, -1))),
                planner.plan(RollbackMode.ROLLBACK, replacedTwice, ALL).changes().toList());
        assertEquals(List.of(
                replaced(DIAMOND, new PlannedChange.ItemEvent(2, 1)),
                swapped(CHEST, new ContainerSwap(List.of(), List.of(returned(slots, Long.MIN_VALUE, 3), second),
                        ContainerSwap.Span.ALWAYS, false, List.of()), 3, 4, 6, 7, 5),
                adjust(DIAMOND, new PlannedChange.ItemEvent(8, 4))),
                planner.plan(RollbackMode.RESTORE, replacedTwice, ALL).changes().toList());

        // Three diamonds taken out of a barrel someone else had put there (not among the events) and that is gone
        // too: they belong to whoever lost them.
        List<StoredEvent> stolen = List.of(broke,
                item(5, Action.CONTAINER_WITHDRAW, DIAMOND, 3, null),
                block(6, Action.BLOCK_BREAK, 0, 64, 0, "minecraft:barrel", AIR));
        assertEquals(List.of(swapped(CHEST, coming(6, returned(slots, Long.MIN_VALUE, 3),
                returned(List.of(), 3, 6, adjust(DIAMOND, new PlannedChange.ItemEvent(5, 3)))), 3, 6, 5)),
                planner.plan(RollbackMode.ROLLBACK, stolen, ALL).changes().toList());

        // The same barrel broken with things in it: they go back too, less what the thief had put into that barrel.
        List<Payload.Slot> more = List.of(new Payload.Slot(0, new byte[] {2}));
        List<StoredEvent> robbed = List.of(broke,
                item(5, Action.CONTAINER_DEPOSIT, DIAMOND, 3, null),
                block(6, Action.BLOCK_BREAK, 0, 64, 0, "minecraft:barrel", AIR, new Payload.Inventory(more)));
        assertEquals(List.of(swapped(CHEST, coming(6, returned(slots, Long.MIN_VALUE, 3),
                returned(more, 3, 6, adjust(DIAMOND, new PlannedChange.ItemEvent(5, -3)))), 3, 6, 5)),
                planner.plan(RollbackMode.ROLLBACK, robbed, ALL).changes().toList());
        assertEquals(List.of(swapped(AIR, new ContainerSwap(List.of(), List.of(returned(slots, Long.MIN_VALUE, 3),
                returned(more, 3, 6, adjust(DIAMOND, new PlannedChange.ItemEvent(5, -3)))),
                        ContainerSwap.Span.ALWAYS, true, List.of()), 3, 6, 5)),
                planner.plan(RollbackMode.RESTORE, robbed, ALL).changes().toList());

        // Of another kind, it is another one, whatever it held.
        List<StoredEvent> otherKind = List.of(broke, block(6, Action.BLOCK_BREAK, 0, 64, 0,
                "minecraft:barrel[facing=up,open=false]", AIR, new Payload.Inventory(slots)));
        assertEquals(List.of(swapped(CHEST, coming(6, returned(slots, Long.MIN_VALUE, 3), returned(slots, 3, 6)),
                3, 6)),
                planner.plan(RollbackMode.ROLLBACK, otherKind, ALL).changes().toList());

        // Put into a chest that others set where the player had broken an empty one, and broken with it.
        List<StoredEvent> ownDeposit = List.of(block(3, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR),
                item(5, Action.CONTAINER_DEPOSIT, DIAMOND, 3, null),
                block(6, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR, new Payload.Inventory(more)));
        assertEquals(List.of(swapped(CHEST, coming(6, returned(more, 3, 6, adjust(DIAMOND,
                new PlannedChange.ItemEvent(5, -3)))), 3, 6, 5)),
                planner.plan(RollbackMode.ROLLBACK, ownDeposit, ALL).changes().toList());

        // Broken with exactly what the first one held: a rollback had put that one back in between.
        List<StoredEvent> again = List.of(broke,
                item(5, Action.CONTAINER_WITHDRAW, DIAMOND, 1, null),
                block(6, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR, new Payload.Inventory(slots)));
        assertEquals(List.of(swapped(CHEST, coming(6, returned(slots, Long.MIN_VALUE, 6)), 3, 6),
                adjust(DIAMOND, new PlannedChange.ItemEvent(5, 1))),
                planner.plan(RollbackMode.ROLLBACK, again, ALL).changes().toList());

        // Three taken out through a chest of their own, placed beside someone's: nothing holds them now, so they are
        // not passed over in silence.
        for (Payload leftIn : Arrays.asList(null, new Payload.Inventory(more))) {
            List<StoredEvent> beside = List.of(
                    block(1, Action.BLOCK_PLACE, 0, 64, 0, "minecraft:chest[type=right]", AIR),
                    item(2, Action.CONTAINER_WITHDRAW, DIAMOND, 3, null),
                    block(3, Action.BLOCK_BREAK, 0, 64, 0, "minecraft:chest[type=right]", AIR, leftIn));
            assertEquals(List.of(swapped(AIR, coming(3), 1, 3), adjust(DIAMOND, new PlannedChange.ItemEvent(2, 3))),
                    planner.plan(RollbackMode.ROLLBACK, beside, ALL).changes().toList());
        }

        // A filled chest pasted over stone is another chest than the one that stands there when it is restored.
        List<StoredEvent> pasted = List.of(
                block(1, Action.BLOCK_CHANGE, 0, 64, 0, CHEST, STONE, new Payload.Inventory(slots)));
        assertEquals(List.of(swapped(CHEST, new ContainerSwap(List.of(returned(slots, 1, Long.MAX_VALUE)),
                List.of(), ContainerSwap.Span.ALWAYS, false, List.of()), 1)),
                planner.plan(RollbackMode.RESTORE, pasted, ALL).changes().toList());

        // Imported history has no contents with the break: they are withdrawals after it.
        List<StoredEvent> imported = List.of(
                block(1, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR),
                item(2, Action.CONTAINER_WITHDRAW, DIAMOND, 10, null));
        assertEquals(List.of(swapped(CHEST, coming(1), 1), adjust(DIAMOND, new PlannedChange.ItemEvent(2, 10))),
                planner.plan(RollbackMode.ROLLBACK, imported, ALL).changes().toList());

        // Seconds later it is another container that someone set there: eight taken from it, and six put back.
        long later = EventIds.compose(EventIds.EPOCH_MILLIS + 5_000, 1, 0);
        List<StoredEvent> next = List.of(
                block(1, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR),
                item(later, Action.CONTAINER_WITHDRAW, DIAMOND, 8, null),
                item(later + 1, Action.CONTAINER_DEPOSIT, DIAMOND, 6, null));
        assertEquals(List.of(replaced(DIAMOND, new PlannedChange.ItemEvent(later, 8),
                new PlannedChange.ItemEvent(later + 1, -6)), swapped(CHEST, coming(1), 1)),
                planner.plan(RollbackMode.ROLLBACK, next, ALL).changes().toList());

        // A container that only changes its state keeps what is in it.
        List<StoredEvent> changed = List.of(
                block(1, Action.BLOCK_CHANGE, 0, 64, 0, "minecraft:chest[type=left]", CHEST),
                item(2, Action.CONTAINER_WITHDRAW, DIAMOND, 10, null));
        assertEquals(List.of(changed(0, CHEST, 1), adjust(DIAMOND, new PlannedChange.ItemEvent(2, 10))),
                planner.plan(RollbackMode.ROLLBACK, changed, ALL).changes().toList());
    }

    @Test
    public void aRestorePutsItemsBackBeforeTheHalfTheyWereInBreaksAgain() {
        List<Payload.Slot> slots = List.of(new Payload.Slot(0, new byte[] {1}));
        StoredEvent deposit = item(2, Action.CONTAINER_DEPOSIT, DIAMOND, 8, null);
        PlannedChange.AdjustItems put = adjust(DIAMOND, new PlannedChange.ItemEvent(2, 8));

        // Recorded at the half that stays, but it was in the one that broke, and was set again later or not.
        StoredEvent broke = block(3, Action.BLOCK_BREAK, 1, 64, 0, CHEST, AIR, new Payload.Inventory(slots));
        for (List<StoredEvent> events : List.of(List.of(deposit, broke),
                List.of(deposit, broke, block(4, Action.BLOCK_PLACE, 1, 64, 0, CHEST, AIR)))) {
            assertEquals(put, planner.plan(RollbackMode.RESTORE, events, ALL).changes().toList().getFirst());
        }

        // Into a chest that was set itself, for the first time or again, before the one beside it broke.
        StoredEvent placed = block(1, Action.BLOCK_PLACE, 0, 64, 0, CHEST, AIR);
        for (List<StoredEvent> events : List.of(
                List.of(block(0, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR), placed, deposit, broke),
                List.of(placed, deposit, broke, block(4, Action.BLOCK_PLACE, 1, 64, 0, CHEST, AIR)))) {
            List<PlannedChange> both = planner.plan(RollbackMode.RESTORE, events, ALL).changes().toList();
            assertEquals(put, both.get(1));
            assertEquals(position(1, 64, 0), both.get(2).position());
        }

        // The other half came first, and can be the only one with room for it.
        List<StoredEvent> extended = List.of(block(1, Action.BLOCK_PLACE, 1, 64, 0, CHEST, AIR), deposit);
        assertEquals(put, planner.plan(RollbackMode.RESTORE, extended, ALL).changes().toList().getLast());
    }

    @Test
    public void whatWasPutIntoAChestMinecartIsTakenOutOfTheOneThatComesBack() {
        byte[] minecart = {4};
        List<StoredEvent> events = List.of(
                item(1, Action.CONTAINER_DEPOSIT, DIAMOND, 5, null),
                entity(2, Action.ENTITY_REMOVE, "minecraft:chest_minecart", new Payload.Entity(minecart)),
                block(3, Action.BLOCK_PLACE, 0, 64, 0, CHEST, AIR));

        List<PlannedChange> changes = planner.plan(RollbackMode.ROLLBACK, events, ALL).changes().toList();

        assertEquals(adjust(DIAMOND, new PlannedChange.ItemEvent(1, -5)), changes.getLast(),
                "once the chest that was placed there later is gone");
        assertTrue(changes.stream().filter(PlannedChange.SetBlock.class::isInstance)
                .allMatch(change -> change.events().equals(List.of(3L))));

        // Two minecarts, one before and one after a chest stood there; what went into the chest is the chest's.
        List<StoredEvent> twice = List.of(
                item(1, Action.CONTAINER_DEPOSIT, DIAMOND, 1, null),
                entity(2, Action.ENTITY_REMOVE, "minecraft:chest_minecart", new Payload.Entity(minecart)),
                item(3, Action.CONTAINER_DEPOSIT, DIAMOND, 2, null),
                block(4, Action.BLOCK_PLACE, 0, 64, 0, CHEST, AIR),
                item(5, Action.CONTAINER_DEPOSIT, DIAMOND, 4, null),
                entity(6, Action.ENTITY_REMOVE, "minecraft:chest_minecart", new Payload.Entity(minecart)),
                block(7, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR),
                item(8, Action.CONTAINER_DEPOSIT, DIAMOND, 8, null),
                entity(9, Action.ENTITY_REMOVE, "minecraft:chest_minecart", new Payload.Entity(minecart)));
        assertEquals(adjust(DIAMOND, new PlannedChange.ItemEvent(1, -1), new PlannedChange.ItemEvent(8, -8)),
                planner.plan(RollbackMode.ROLLBACK, twice, ALL).changes().toList().getLast());

        // A mob killed on a chest that someone set where the player had broken one held none of its items.
        List<StoredEvent> mob = List.of(block(1, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR),
                item(2, Action.CONTAINER_DEPOSIT, DIAMOND, 3, null), kill(3, new Payload.Entity(new byte[] {5})),
                block(4, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR));
        assertEquals(List.of(1L, 4L, 2L), planner.plan(RollbackMode.ROLLBACK, mob, ALL).changes()
                .filter(PlannedChange.SetBlock.class::isInstance).findFirst().orElseThrow().events());
    }

    @Test
    public void aBusyMinecartIsPlannedInTimeThatGrowsWithItsEvents() {
        List<StoredEvent> events = new ArrayList<>();
        int moves = 60_000;
        for (int i = 1; i <= moves; i++) {
            events.add(item(i, Action.CONTAINER_DEPOSIT, DIAMOND, 1, null));
        }
        events.add(entity(moves + 1, Action.ENTITY_REMOVE, "minecraft:chest_minecart",
                new Payload.Entity(new byte[] {4})));
        events.add(block(moves + 2, Action.BLOCK_PLACE, 0, 64, 0, STONE, AIR));

        // Milliseconds, where comparing every item event with every other one takes about 20 seconds.
        RollbackPlan plan = assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> planner.plan(RollbackMode.ROLLBACK, events, ALL));

        assertEquals(moves + 2, plan.eventIds().size());
    }

    @Test
    public void aPlaceWhereManyContainersBrokeIsPlannedInTimeThatGrowsWithThem() {
        int breaks = 15_000;
        List<StoredEvent> events = new ArrayList<>();
        for (int i = 1; i <= breaks; i++) {
            List<Payload.Slot> slots = new ArrayList<>(Collections.nCopies(26, new Payload.Slot(0, new byte[60])));
            slots.add(new Payload.Slot(26, new byte[] {(byte) i, (byte) (i >> 8)}));
            events.add(block(i, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR, new Payload.Inventory(slots)));
        }

        // Well under a second, where comparing the contents of every container with all others takes about a minute.
        RollbackPlan plan = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> planner.plan(RollbackMode.ROLLBACK, events, ALL));

        PlannedChange.SetBlock set = (PlannedChange.SetBlock) plan.changes().findFirst().orElseThrow();
        assertEquals(breaks, set.swap().arriving().size());
    }

    @Test
    public void aBrokenSignGetsItsTextAndStyleBack() {
        SignSides text = new SignSides(List.of(json("hello"), json("there")), List.of(json("back")));
        SignStyle style = new SignStyle("red", true, "black", false, true);
        StoredEvent broke = block(1, Action.BLOCK_BREAK, 0, 64, 0, SIGN, AIR, new Payload.Sign(text, SignSides.EMPTY,
                style));

        PlannedChange.SetBlock set = assertInstanceOf(PlannedChange.SetBlock.class,
                planner.plan(RollbackMode.ROLLBACK, List.of(broke), ALL).changes().findFirst().orElseThrow());

        assertEquals(SIGN, set.state());
        assertEquals(SignPatch.full(text, style), set.sign());

        // Edited before it broke: the older text, but still the style it broke with.
        SignSides old = new SignSides(List.of(json("old")), List.of(json("back")));
        StoredEvent edited = block(0, Action.SIGN_EDIT, 0, 64, 0, SIGN, null, new Payload.Sign(old, text));
        assertEquals(List.of(new PlannedChange.SetBlock(position(0, 64, 0), SIGN, NO_DATA, SignPatch.full(old, style),
                ContainerSwap.NONE, true, List.of(0L, 1L))),
                planner.plan(RollbackMode.ROLLBACK, List.of(edited, broke), ALL).changes().toList());
    }

    @Test
    public void aBlocksOwnDataComesBackWithTheBlockItWasRecordedFor() {
        String head = "minecraft:player_head[rotation=0]";
        byte[] first = {1};
        byte[] second = {2};
        List<StoredEvent> events = List.of(
                block(1, Action.BLOCK_BREAK, 0, 64, 0, head, AIR, new Payload.Inventory(List.of(), first)),
                block(2, Action.BLOCK_PLACE, 0, 64, 0, head, AIR, new Payload.Inventory(List.of(), second)));

        assertEquals(List.of(new PlannedChange.SetBlock(position(0, 64, 0), head, first, SignPatch.NONE,
                ContainerSwap.NONE, true, List.of(1L, 2L))),
                planner.plan(RollbackMode.ROLLBACK, events, ALL).changes().toList());
        assertEquals(List.of(new PlannedChange.SetBlock(position(0, 64, 0), head, second, SignPatch.NONE,
                ContainerSwap.NONE, true, List.of(1L, 2L))),
                planner.plan(RollbackMode.RESTORE, events, ALL).changes().toList());
        assertEquals(List.of(setBlock(0, 64, 0, AIR, 2)),
                planner.plan(RollbackMode.ROLLBACK, events.subList(1, 2), ALL).changes().toList());

        // Water poured into it before it broke changes its state, not whose head it is.
        String wet = "minecraft:player_head[rotation=0,waterlogged=true]";
        String dry = "minecraft:player_head[rotation=0,waterlogged=false]";
        List<StoredEvent> wetted = List.of(
                block(1, Action.BLOCK_CHANGE, 0, 64, 0, wet, dry),
                block(2, Action.BLOCK_BREAK, 0, 64, 0, wet, WATER, new Payload.Inventory(List.of(), first)));
        assertEquals(List.of(new PlannedChange.SetBlock(position(0, 64, 0), dry, first, SignPatch.NONE,
                ContainerSwap.NONE, true, List.of(1L, 2L))), planner.plan(RollbackMode.ROLLBACK, wetted, ALL).changes()
                .toList());
    }

    @Test
    public void signEditsRollBackEachChangedSideToItsOldestBefore() {
        SignSides blank = new SignSides(List.of(), List.of());
        SignSides frontA = new SignSides(List.of(json("a")), List.of());
        SignSides frontB = new SignSides(List.of(json("b")), List.of());
        SignSides frontBBackC = new SignSides(List.of(json("b")), List.of(json("c")));
        List<StoredEvent> edits = List.of(
                block(1, Action.SIGN_EDIT, 0, 64, 0, SIGN, null, new Payload.Sign(blank, frontA)),
                block(2, Action.SIGN_EDIT, 0, 64, 0, SIGN, null, new Payload.Sign(frontA, frontB)),
                block(3, Action.SIGN_EDIT, 0, 64, 0, SIGN, null, new Payload.Sign(frontB, frontBBackC)));

        PlannedChange.SetSignText rollback = assertInstanceOf(PlannedChange.SetSignText.class,
                planner.plan(RollbackMode.ROLLBACK, edits, ALL).changes().findFirst().orElseThrow());
        assertEquals(new SignPatch(new SignSides(List.of(), List.of()), true, true, null), rollback.sign());

        PlannedChange.SetSignText partial = assertInstanceOf(PlannedChange.SetSignText.class,
                planner.plan(RollbackMode.ROLLBACK, edits.subList(1, 2), ALL).changes().findFirst().orElseThrow());
        assertEquals(new SignPatch(new SignSides(List.of(json("a")), List.of()), true, false, null), partial.sign());

        PlannedChange.SetSignText restore = assertInstanceOf(PlannedChange.SetSignText.class,
                planner.plan(RollbackMode.RESTORE, edits, ALL).changes().findFirst().orElseThrow());
        assertEquals(new SignPatch(frontBBackC, true, true, null), restore.sign());
    }

    @Test
    public void anEditedThenBrokenSignComesBackWithItsTextBeforeTheEdit() {
        SignSides before = new SignSides(List.of(json("old")), List.of(json("back")));
        SignSides after = new SignSides(List.of(json("new")), List.of(json("back")));
        List<StoredEvent> events = List.of(
                block(1, Action.SIGN_EDIT, 0, 64, 0, SIGN, null, new Payload.Sign(before, after)),
                block(2, Action.BLOCK_BREAK, 0, 64, 0, SIGN, AIR, new Payload.Sign(SignSides.EMPTY, after)));

        PlannedChange.SetBlock set = assertInstanceOf(PlannedChange.SetBlock.class,
                planner.plan(RollbackMode.ROLLBACK, events, ALL).changes().findFirst().orElseThrow());

        assertEquals(SIGN, set.state());
        assertEquals(SignPatch.full(before, null), set.sign());
        assertEquals(List.of(setBlock(0, 64, 0, AIR, 1, 2)), planner.plan(RollbackMode.RESTORE, events, ALL).changes()
                .toList());
    }

    @Test
    public void aPlacedThenEditedSignIsRestoredWithItsText() {
        SignSides text = new SignSides(List.of(json("hi")), List.of());
        List<StoredEvent> events = List.of(
                block(1, Action.BLOCK_PLACE, 0, 64, 0, SIGN, AIR),
                block(2, Action.SIGN_EDIT, 0, 64, 0, SIGN, null, new Payload.Sign(SignSides.EMPTY, text)));

        PlannedChange.SetBlock restored = assertInstanceOf(PlannedChange.SetBlock.class,
                planner.plan(RollbackMode.RESTORE, events, ALL).changes().findFirst().orElseThrow());
        assertEquals(SIGN, restored.state());
        assertEquals(new SignPatch(new SignSides(List.of(json("hi")), List.of()), true, false, null), restored.sign());
        assertEquals(List.of(setBlock(0, 64, 0, AIR, 1, 2)), planner.plan(RollbackMode.ROLLBACK, events, ALL).changes()
                .toList());
    }

    @Test
    public void containerChangesAreReversedAndMergedPerItem() {
        byte[] named = {9, 9, 9};
        List<StoredEvent> events = List.of(
                item(1, Action.CONTAINER_DEPOSIT, DIAMOND, 5, null),
                item(2, Action.CONTAINER_WITHDRAW, DIAMOND, 2, null),
                item(3, Action.CONTAINER_WITHDRAW, DIAMOND, 1, new Payload.Item(named)),
                item(4, Action.CONTAINER_DEPOSIT, "minecraft:stick", 3, null),
                item(5, Action.CONTAINER_WITHDRAW, "minecraft:stick", 3, null));

        RollbackPlan rollback = planner.plan(RollbackMode.ROLLBACK, events, ALL);
        PlannedChange.AdjustItems sticks = adjust("minecraft:stick", new PlannedChange.ItemEvent(4, -3),
                new PlannedChange.ItemEvent(5, 3));
        assertEquals(List.of(
                adjust(DIAMOND, new PlannedChange.ItemEvent(1, -5), new PlannedChange.ItemEvent(2, 2)),
                new PlannedChange.AdjustItems(position(0, 64, 0), DIAMOND, named,
                        List.of(new PlannedChange.ItemEvent(3, 1)), false),
                sticks), rollback.changes().toList());
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), rollback.eventIds());

        RollbackPlan restore = planner.plan(RollbackMode.RESTORE, events, ALL);
        assertEquals(List.of(
                new PlannedChange.AdjustItems(position(0, 64, 0), DIAMOND, named,
                        List.of(new PlannedChange.ItemEvent(3, -1)), false),
                adjust(DIAMOND, new PlannedChange.ItemEvent(1, 5), new PlannedChange.ItemEvent(2, -2)),
                adjust("minecraft:stick", new PlannedChange.ItemEvent(4, 3), new PlannedChange.ItemEvent(5, -3))),
                restore.changes().toList(), "what comes out makes room for what goes in");
    }

    @Test
    public void virtualContainerChangesAreNeverReversed() {
        List<StoredEvent> events = List.of(
                item(1, Action.VIRTUAL_DEPOSIT, DIAMOND, 5, new Payload.VirtualItem("ender_chest", new byte[0])),
                item(2, Action.VIRTUAL_WITHDRAW, DIAMOND, 2, new Payload.VirtualItem("Vault #1", new byte[] {9})),
                item(3, Action.CONTAINER_DEPOSIT, DIAMOND, 4, null));
        for (RollbackMode mode : RollbackMode.values()) {
            RollbackPlan plan = planner.plan(mode, events, ALL);
            assertEquals(List.of(3L), plan.eventIds(), mode.name());
            assertEquals(1, plan.changes().count(), mode.name());
        }
        Set<Action> container = EnumSet.of(Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW,
                Action.VIRTUAL_DEPOSIT, Action.VIRTUAL_WITHDRAW);
        LookupQuery query = planner.query(LookupQuery.at(new Area.Everywhere()).withActions(container),
                RollbackMode.ROLLBACK, ALL).orElseThrow();
        assertEquals(Set.of(Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW), query.actions());
        assertTrue(planner.query(LookupQuery.at(new Area.Everywhere()).withActions(EnumSet.of(Action.VIRTUAL_DEPOSIT,
                Action.VIRTUAL_WITHDRAW)), RollbackMode.RESTORE, ALL).isEmpty());
    }

    @Test
    public void containerChangesCanBeTurnedOff() {
        PlanOptions blocksOnly = new PlanOptions(false, true, null);
        RollbackPlan plan = planner.plan(RollbackMode.ROLLBACK,
                List.of(item(1, Action.CONTAINER_DEPOSIT, DIAMOND, 5, null)), blocksOnly);
        assertTrue(plan.isEmpty());
        LookupQuery query = planner.query(LookupQuery.at(new Area.Everywhere()), RollbackMode.ROLLBACK, blocksOnly)
                .orElseThrow();
        assertFalse(query.actions().contains(Action.CONTAINER_DEPOSIT));
        assertTrue(query.actions().contains(Action.BLOCK_BREAK));
    }

    @Test
    public void killedAndRemovedEntitiesAreRespawnedOnRollbackOnly() {
        byte[] zombie = {4, 2};
        List<StoredEvent> events = List.of(
                kill(1, new Payload.Entity(zombie)),
                kill(2, null));

        RollbackPlan rollback = planner.plan(RollbackMode.ROLLBACK, events, ALL);
        assertEquals(List.of(new PlannedChange.SpawnEntity(position(0, 64, 0), zombie, 1)),
                rollback.changes().toList());
        assertEquals(List.of(1L), rollback.eventIds());

        assertTrue(planner.plan(RollbackMode.RESTORE, events, ALL).isEmpty());
        assertTrue(planner.plan(RollbackMode.ROLLBACK, events, new PlanOptions(true, false, null)).isEmpty());
        assertFalse(planner.query(LookupQuery.at(new Area.Everywhere()), RollbackMode.RESTORE, ALL).orElseThrow()
                .actions().contains(Action.ENTITY_KILL));

        byte[] painting = {7, 7};
        List<StoredEvent> removed = List.of(
                entity(1, Action.ENTITY_REMOVE, "minecraft:painting", new Payload.Entity(painting)),
                entity(2, Action.ENTITY_REMOVE, "minecraft:item_frame", null));
        RollbackPlan respawned = planner.plan(RollbackMode.ROLLBACK, removed, ALL);
        assertEquals(List.of(new PlannedChange.SpawnEntity(position(0, 64, 0), painting, 1)),
                respawned.changes().toList(), "removed entities are respawned too");
        assertEquals(List.of(1L), respawned.eventIds());
        assertTrue(planner.plan(RollbackMode.RESTORE, removed, ALL).isEmpty());
        assertTrue(planner.plan(RollbackMode.ROLLBACK, removed, new PlanOptions(true, false, null)).isEmpty());
    }

    @Test
    public void spawnedEntitiesAreRemovedByTheirUuidOnRollbackOnly() {
        UUID golem = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
        List<StoredEvent> events = List.of(
                entity(1, Action.ENTITY_SPAWN, "minecraft:iron_golem", new Payload.EntityRef(golem)),
                entity(2, Action.ENTITY_SPAWN, "minecraft:zombie", null),
                entity(3, Action.ENTITY_SPAWN, "minecraft:zombie", new Payload.Text("not a reference")));

        RollbackPlan rollback = planner.plan(RollbackMode.ROLLBACK, events, ALL);
        assertEquals(List.of(new PlannedChange.RemoveEntity(position(0, 64, 0), golem, 1)),
                rollback.changes().toList());
        assertEquals(List.of(1L), rollback.eventIds());
        assertEquals(0, rollback.blocks());

        assertTrue(planner.plan(RollbackMode.RESTORE, events, ALL).isEmpty());
        assertTrue(planner.plan(RollbackMode.ROLLBACK, events, new PlanOptions(true, false, null)).isEmpty());
        LookupQuery restore = planner.query(LookupQuery.at(new Area.Everywhere()), RollbackMode.RESTORE, ALL)
                .orElseThrow();
        assertFalse(restore.actions().contains(Action.ENTITY_SPAWN));
        assertFalse(restore.actions().contains(Action.ENTITY_REMOVE));
        LookupQuery noEntities = planner.query(LookupQuery.at(new Area.Everywhere()), RollbackMode.ROLLBACK,
                new PlanOptions(true, false, null)).orElseThrow();
        assertFalse(noEntities.actions().contains(Action.ENTITY_SPAWN));
    }

    @Test
    public void eventsThatAreNotReversibleAreIgnored() {
        List<StoredEvent> events = List.of(
                block(1, Action.INTERACT, 0, 64, 0, "minecraft:lever[powered=true]", "minecraft:lever[powered=false]"),
                new StoredEvent(2, "server", "world", position(0, 64, 0), ALEX, Action.CHAT, "", null, 0, false,
                        PayloadCodec.encode(new Payload.Text("hi"))));
        assertTrue(planner.plan(RollbackMode.ROLLBACK, events, ALL).isEmpty());
        LookupQuery chatOnly = LookupQuery.at(new Area.Everywhere()).withActions(Set.of(Action.CHAT));
        assertTrue(planner.query(chatOnly, RollbackMode.ROLLBACK, ALL).isEmpty());

        List<StoredEvent> interactions = new ArrayList<>();
        long id = 1;
        for (Action action : List.of(Action.ENTITY_SHEAR, Action.ENTITY_NAME, Action.ENTITY_LEASH,
                Action.ENTITY_UNLEASH, Action.ENTITY_TAME, Action.ENTITY_DYE)) {
            interactions.add(entity(id++, action, "minecraft:sheep", new Payload.Text("red")));
        }
        assertTrue(planner.plan(RollbackMode.ROLLBACK, interactions, ALL).isEmpty(),
                "entity interactions are never reversed");
        LookupQuery shearAndDye = LookupQuery.at(new Area.Everywhere())
                .withActions(EnumSet.of(Action.ENTITY_SHEAR, Action.ENTITY_DYE));
        assertTrue(planner.query(shearAndDye, RollbackMode.ROLLBACK, ALL).isEmpty());
    }

    @Test
    public void theQueryReadsOnlyWhatTheModeReverses() {
        LookupQuery query = LookupQuery.at(new Area.Everywhere())
                .withActions(EnumSet.of(Action.BLOCK_BREAK, Action.ITEM_DROP));
        LookupQuery rollback = planner.query(query, RollbackMode.ROLLBACK, ALL).orElseThrow();
        assertEquals(Set.of(Action.BLOCK_BREAK), rollback.actions());
        assertEquals(RollbackState.ACTIVE, rollback.rollbackState());
        LookupQuery restore = planner.query(query, RollbackMode.RESTORE, ALL).orElseThrow();
        assertEquals(RollbackState.ROLLED_BACK, restore.rollbackState());
        LookupQuery everything = planner.query(LookupQuery.at(new Area.Everywhere()), RollbackMode.ROLLBACK, ALL)
                .orElseThrow();
        assertEquals(EnumSet.of(Action.BLOCK_BREAK, Action.BLOCK_PLACE, Action.BLOCK_CHANGE, Action.SIGN_EDIT,
                Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW, Action.ENTITY_KILL, Action.ENTITY_SPAWN,
                Action.ENTITY_REMOVE), everything.actions());
    }

    @Test
    public void chunksNearestTheIssuerComeFirstAndOtherWorldsLast() {
        List<StoredEvent> events = List.of(
                block(1, Action.BLOCK_BREAK, 160, 64, 0, STONE, AIR),
                block(2, Action.BLOCK_BREAK, 20, 64, 0, STONE, AIR),
                block(3, Action.BLOCK_BREAK, -50, 64, 0, STONE, AIR),
                new StoredEvent(4, "server", "nether", position(0, 64, 0), ALEX, Action.BLOCK_BREAK, STONE, AIR, 0,
                        false, null),
                block(5, Action.BLOCK_BREAK, 3, 64, 3, STONE, AIR));

        RollbackPlan plan = planner.plan(RollbackMode.ROLLBACK, events,
                new PlanOptions(true, true, new RollbackOrigin("world", 8, 8)));

        assertEquals(List.of("world:0", "world:1", "world:-4", "world:10", "nether:0"),
                plan.chunks().stream().map(chunk -> chunk.world() + ":" + chunk.chunkX()).toList());
        RollbackPlan fixed = planner.plan(RollbackMode.ROLLBACK, events, ALL);
        assertEquals(List.of("nether:0", "world:-4", "world:0", "world:1", "world:10"),
                fixed.chunks().stream().map(chunk -> chunk.world() + ":" + chunk.chunkX()).toList());

        UUID boat = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
        StoredEvent spawned = new StoredEvent(1, "server", "world", position(40, 64, -20), ALEX, Action.ENTITY_SPAWN,
                "minecraft:oak_boat", null, 0, false, PayloadCodec.encode(new Payload.EntityRef(boat)));
        ChunkPlan chunk = planner.plan(RollbackMode.ROLLBACK, List.of(spawned), ALL).chunks().getFirst();
        assertEquals("world", chunk.world(), "a spawned entity is removed in the chunk it was spawned in");
        assertEquals(2, chunk.chunkX());
        assertEquals(-2, chunk.chunkZ());
    }

    @Test
    public void aChunkChangesBlocksThenRespawnsThenItemsThenRemovals() {
        UUID frame = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
        List<StoredEvent> events = List.of(
                entity(1, Action.ENTITY_SPAWN, "minecraft:item_frame", new Payload.EntityRef(frame)),
                kill(2, new Payload.Entity(new byte[] {1})),
                item(3, Action.CONTAINER_DEPOSIT, DIAMOND, 1, null),
                block(4, Action.BLOCK_BREAK, 0, 64, 0, CHEST, AIR),
                block(5, Action.BLOCK_BREAK, 0, 63, 0, STONE, AIR),
                block(6, Action.BLOCK_PLACE, 0, 62, 0, CHEST, AIR));

        List<PlannedChange> changes = planner.plan(RollbackMode.ROLLBACK, events, ALL).chunks().getFirst().changes();

        assertEquals(6, changes.size());
        assertEquals(setBlock(0, 63, 0, STONE, 5), changes.get(0));
        assertEquals(swapped(CHEST, coming(4), 4), changes.get(1));
        assertInstanceOf(PlannedChange.SpawnEntity.class, changes.get(2));
        assertArrayEquals(new byte[] {1}, ((PlannedChange.SpawnEntity) changes.get(2)).entity());
        assertInstanceOf(PlannedChange.AdjustItems.class, changes.get(3));
        assertEquals(new PlannedChange.SetBlock(position(0, 62, 0), AIR, NO_DATA, SignPatch.NONE,
                new ContainerSwap(List.of(), List.of(), new ContainerSwap.Span(6, Long.MAX_VALUE), true, List.of()),
                true, List.of(6L)), changes.get(4), "it may be the half that holds what was taken out");
        assertEquals(new PlannedChange.RemoveEntity(position(0, 64, 0), frame, 1), changes.get(5));
    }

    private static StoredEvent block(long id, Action action, int x, int y, int z, String subject,
            @Nullable String secondary) {
        return block(id, action, x, y, z, subject, secondary, null);
    }

    private static StoredEvent block(long id, Action action, int x, int y, int z, String subject,
            @Nullable String secondary, @Nullable Payload payload) {
        return new StoredEvent(id, "server", "world", position(x, y, z), ALEX, action, subject, secondary, 0, false,
                payload == null ? null : PayloadCodec.encode(payload));
    }

    private static StoredEvent item(long id, Action action, String material, int amount, @Nullable Payload payload) {
        return new StoredEvent(id, "server", "world", position(0, 64, 0), ALEX, action, material, null, amount, false,
                payload == null ? null : PayloadCodec.encode(payload));
    }

    private static StoredEvent kill(long id, @Nullable Payload payload) {
        return entity(id, Action.ENTITY_KILL, "minecraft:zombie", payload);
    }

    private static StoredEvent entity(long id, Action action, String type, @Nullable Payload payload) {
        return new StoredEvent(id, "server", "world", position(0, 64, 0), ALEX, action, type, null, 0, false,
                payload == null ? null : PayloadCodec.encode(payload));
    }

    private static PlannedChange.SetBlock setBlock(int x, int y, int z, String state, long... events) {
        return new PlannedChange.SetBlock(position(x, y, z), state, NO_DATA, SignPatch.NONE, ContainerSwap.NONE, true,
                Arrays.stream(events).boxed().toList());
    }

    private static PlannedChange.SetBlock swapped(String state, ContainerSwap swap, long... events) {
        return new PlannedChange.SetBlock(position(0, 64, 0), state, NO_DATA, SignPatch.NONE, swap, true,
                Arrays.stream(events).boxed().toList());
    }

    /** Containers a rollback puts back where the last event left none: what is there now came later. */
    private static ContainerSwap coming(long last, ContainerSwap.Returned... containers) {
        return new ContainerSwap(List.of(containers), List.of(), new ContainerSwap.Span(last, Long.MAX_VALUE), false,
                List.of());
    }

    private static ContainerSwap.Returned returned(List<Payload.Slot> slots, long after, long before,
            PlannedChange.AdjustItems... changes) {
        return new ContainerSwap.Returned(slots, new ContainerSwap.Span(after, before), List.of(changes), List.of());
    }

    /** A block that changed without being broken or placed. */
    private static PlannedChange.SetBlock changed(int x, String state, long event) {
        return new PlannedChange.SetBlock(position(x, 64, 0), state, NO_DATA, SignPatch.NONE, ContainerSwap.NONE,
                false, List.of(event));
    }

    /** Items of a container that is replaced next. */
    private static PlannedChange.AdjustItems replaced(String material, PlannedChange.ItemEvent... changes) {
        return new PlannedChange.AdjustItems(position(0, 64, 0), material, NO_DATA, List.of(changes), true);
    }

    private static PlannedChange.AdjustItems adjust(String material, PlannedChange.ItemEvent... changes) {
        return new PlannedChange.AdjustItems(position(0, 64, 0), material, new byte[0], List.of(changes),
                false);
    }

    private static long position(int x, int y, int z) {
        return BlockPositions.pack(x, y, z);
    }

    private static String json(String text) {
        return "{\"text\":\"" + text + "\"}";
    }
}
