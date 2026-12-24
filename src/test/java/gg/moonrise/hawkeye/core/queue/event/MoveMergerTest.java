package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

public class MoveMergerTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L;
    private static final Actor ALEX = Actor.player(new UUID(0, 1), "Alex");

    @Test
    public void addsEqualMovesUpUntilTheFirstIsOldEnoughAndKeepsTheLastStamp() {
        MoveMerger merger = new MoveMerger();
        byte[] sword = {1, 2};
        List<PendingEvent> moves = List.of(move(0, 7, Action.CONTAINER_WITHDRAW, "iron", 1, null),
                move(400, 7, Action.CONTAINER_WITHDRAW, "iron", 1, null),
                move(400, 7, Action.CONTAINER_DEPOSIT, "iron", 1, null),
                move(800, 7, Action.CONTAINER_WITHDRAW, "gold", 2, null),
                move(800, 7, Action.CONTAINER_WITHDRAW, "sword", 1, sword),
                move(900, 7, Action.CONTAINER_WITHDRAW, "sword", 1, sword.clone()),
                move(900, 7, Action.CONTAINER_WITHDRAW, "sword", 1, new byte[] {1, 3}),
                event(1_000, 7, Action.CONTAINER_WITHDRAW, Actors.DISPENSER, "iron", 1, null),
                move(5_000, 8, Action.CONTAINER_WITHDRAW, "iron", 1, null),
                move(59_999, 7, Action.CONTAINER_WITHDRAW, "iron", 3, null));
        assertEquals(List.of(), merger.add(moves, 60));
        assertEquals(List.of(), merger.release(T0 - 1));
        assertEquals(List.of(move(59_999, 7, Action.CONTAINER_WITHDRAW, "iron", 5, null),
                move(400, 7, Action.CONTAINER_DEPOSIT, "iron", 1, null),
                move(800, 7, Action.CONTAINER_WITHDRAW, "gold", 2, null)), merger.release(T0).subList(0, 3));
        // Late events are due by their own times too, as when a long queue is taken at once after an outage.
        assertEquals(List.of(move(5_000, 8, Action.CONTAINER_WITHDRAW, "iron", 1, null)),
                merger.add(List.of(move(65_000, 9, Action.CONTAINER_WITHDRAW, "iron", 1, null)), 60));
        assertEquals(1, merger.release(Long.MAX_VALUE).size());
        assertEquals(List.of(), merger.release(Long.MAX_VALUE));
        assertEquals(moves, merger.add(moves, 0), "switched off");
    }

    @Test
    public void holdsOnlySoManyEventsAndSoMuchItemData() {
        MoveMerger merger = new MoveMerger();
        for (int i = 0; i < 15; i++) {
            byte[] box = new byte[1024 * 1024];
            box[0] = (byte) i;
            assertEquals(List.of(), merger.add(List.of(move(i, 1, Action.CONTAINER_DEPOSIT, "box", 1, box)), 60));
        }
        assertEquals(16, merger.add(List.of(move(15, 1, Action.CONTAINER_DEPOSIT, "box", 1, new byte[1024 * 1024 + 1])),
                60).size());
        List<PendingEvent> many = new ArrayList<>();
        for (int i = 0; i < MoveMerger.MAX_HELD + 10; i++) {
            many.add(move(20, i, Action.CONTAINER_DEPOSIT, "iron", 1, null));
        }
        assertEquals(MoveMerger.MAX_HELD, merger.add(many, 60).size());
        assertEquals(10, merger.release(Long.MAX_VALUE).size());
    }

    /** Whatever happens around a container: its moves stay between the other events of its block, and none is lost. */
    @Test
    public void neverMovesAnythingPastAnotherEventOfItsPlaceAndLosesNothing() {
        Random random = new Random(3);
        for (int round = 0; round < 200; round++) {
            MoveMerger merger = new MoveMerger();
            List<PendingEvent> captured = new ArrayList<>();
            List<PendingEvent> written = new ArrayList<>();
            long at = 0;
            for (int drain = 0; drain < 20; drain++) {
                List<PendingEvent> drained = new ArrayList<>();
                for (int i = random.nextInt(60); i > 0; i--) {
                    drained.add(random(random, at += random.nextInt(400)));
                }
                captured.addAll(drained);
                written.addAll(merger.add(drained, 5));
                written.addAll(merger.release(random.nextInt(5) == 0 ? Long.MAX_VALUE : T0 + at - 5_000));
            }
            written.addAll(merger.release(Long.MAX_VALUE));
            assertEquals(between(captured), between(written));
            assertTrue(captured.size() < 200 || written.size() < captured.size(), "nothing added up");
        }
    }

    /**
     * Per place, the other events in order and between them the amounts moved: what a rollback and a lookup get out
     * of the history.
     */
    private static @NotNull Map<Long, List<Object>> between(@NotNull List<PendingEvent> events) {
        Map<Long, List<Object>> places = new HashMap<>();
        events.stream().sorted((a, b) -> Long.compare(a.stamp(), b.stamp())).forEach(event -> {
            List<Object> history = places.computeIfAbsent(event.position(), ignored -> new ArrayList<>());
            if (event.actor().equals(ALEX)) {
                history.add(event);
                return;
            }
            if (history.isEmpty() || !(history.getLast() instanceof Map<?, ?>)) {
                history.add(new HashMap<String, Integer>());
            }
            @SuppressWarnings("unchecked")
            Map<String, Integer> moved = (Map<String, Integer>) history.getLast();
            moved.merge(event.actor().name() + event.action() + event.subject() + Arrays.toString(event.data()),
                    event.amount(), Integer::sum);
        });
        return places;
    }

    private static @NotNull PendingEvent random(@NotNull Random random, long at) {
        int position = random.nextInt(3);
        Action action = random.nextBoolean() ? Action.CONTAINER_DEPOSIT : Action.CONTAINER_WITHDRAW;
        String item = random.nextBoolean() ? "iron" : "gold";
        byte[] data = random.nextInt(4) == 0 ? new byte[] {(byte) random.nextInt(2)} : null;
        return switch (random.nextInt(12)) {
            case 0 -> event(at, position, Action.BLOCK_BREAK, ALEX, "chest", 0, null);
            case 1 -> event(at, position, action, ALEX, item, 1 + random.nextInt(64), data);
            case 2 -> event(at, position, action, Actors.DISPENSER, item, 1, data);
            default -> event(at, position, action, Actors.HOPPER, item, 1 + random.nextInt(2), data);
        };
    }

    private static @NotNull PendingEvent move(long at, long position, @NotNull Action action, @NotNull String item,
            int amount, byte[] data) {
        return event(at, position, action, Actors.HOPPER, item, amount, data);
    }

    private static @NotNull PendingEvent event(long at, long position, @NotNull Action action, @NotNull Actor actor,
            @NotNull String subject, int amount, byte[] data) {
        return new PendingEvent(EventIds.stamp(T0 + at, 0), "world", position, actor, action, subject, null, amount,
                data);
    }
}
