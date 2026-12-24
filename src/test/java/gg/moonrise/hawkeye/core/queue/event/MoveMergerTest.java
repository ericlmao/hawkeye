package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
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
    public void addsEqualMovesUpUntilTheFirstIsOldEnoughAndKeepsTheLastStamps() {
        MoveMerger merger = new MoveMerger();
        byte[] sword = {1, 2};
        List<PendingEvent> moves = new ArrayList<>();
        // Taken from the ground, twice; then transfers from 7 to 8 that differ in one thing each.
        moves.add(move(0, 7, Action.CONTAINER_DEPOSIT, "coal", 1, null));
        moves.add(move(400, 7, Action.CONTAINER_DEPOSIT, "coal", 1, null));
        moves.addAll(transfer(800, Actors.HOPPER, 7, 8, "iron", 1, null));
        moves.addAll(transfer(900, Actors.HOPPER, 7, 8, "iron", 1, null));
        moves.addAll(transfer(1_000, Actors.HOPPER, 7, 8, "gold", 2, null));
        moves.addAll(transfer(1_100, Actors.HOPPER, 7, 8, "sword", 1, sword));
        moves.addAll(transfer(1_200, Actors.HOPPER, 7, 8, "sword", 1, sword.clone()));
        moves.addAll(transfer(1_300, Actors.HOPPER, 7, 8, "sword", 1, new byte[] {1, 3}));
        moves.addAll(transfer(1_400, Actors.DISPENSER, 7, 8, "iron", 1, null));
        moves.addAll(transfer(5_000, Actors.HOPPER, 7, 20, "iron", 1, null));
        moves.add(move(59_999, 7, Action.CONTAINER_DEPOSIT, "coal", 3, null));
        assertEquals(List.of(), merger.add(moves, 60));
        assertEquals(13, merger.held());
        assertEquals(List.of(), merger.due(T0 + 59_999, 60));
        assertEquals(List.of("#hopper +coal 5 null at 7 +59999"), shown(merger.due(T0 + 60_000, 60)));
        // A late event is due by its own time too, as when a long queue is taken at once after an outage.
        assertEquals(List.of("#hopper -iron 2 null at 7 +900", "#hopper +iron 2 null at 8 +900",
                "#hopper -gold 2 null at 7 +1000", "#hopper +gold 2 null at 8 +1000",
                "#hopper -sword 2 [1, 2] at 7 +1200", "#hopper +sword 2 [1, 2] at 8 +1200",
                "#hopper -sword 1 [1, 3] at 7 +1300", "#hopper +sword 1 [1, 3] at 8 +1300"),
                shown(merger.add(transfer(61_350, Actors.HOPPER, 7, 30, "iron", 1, null), 60)));

        // Someone at a block beside the source, before anything else is old enough: a transaction there is another
        // container's, a break may be the other half of a double chest.
        PendingEvent taken = event(61_360, 6, Action.CONTAINER_WITHDRAW, ALEX, "iron", 1, null);
        assertEquals(List.of(taken), merger.add(List.of(taken), 60));
        assertEquals(List.of("#dispenser -iron 1 null at 7 +1400", "#dispenser +iron 1 null at 8 +1400",
                "#hopper -iron 1 null at 7 +5000", "#hopper +iron 1 null at 20 +5000",
                "#hopper -iron 1 null at 7 +61350", "#hopper +iron 1 null at 30 +61350",
                "Alex BLOCK_BREAK chest 0 null at 6 +61370"),
                shown(merger.add(List.of(event(61_370, 6, Action.BLOCK_BREAK, ALEX, "chest", 0, null)), 60)));
        assertEquals(0, merger.held());

        // A clock set back an hour: nothing waits for it to catch up.
        merger.add(List.of(move(62_000, 7, Action.CONTAINER_DEPOSIT, "coal", 1, null)), 60);
        assertEquals(List.of(), merger.due(T0 + 62_000, 60));
        assertEquals(1, merger.due(T0 - 3_600_000, 60).size());
        assertSame(moves, merger.add(moves, 0), "switched off");
    }

    @Test
    public void holdsOnlySoManyEventsSoMuchItemDataAndAStackInOneEvent() {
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
            many.add(move(20, 100 + i, Action.CONTAINER_DEPOSIT, "iron", 1, null));
        }
        assertEquals(MoveMerger.MAX_HELD, merger.add(many, 60).size());
        assertEquals(10, merger.all().size());

        // A hopper that never stops: a rollback makes an event whole or not at all, so one stands for a stack at most.
        List<PendingEvent> written = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            written.addAll(merger.add(transfer(30 + i * 400L, Actors.HOPPER, 1, 2, "iron", 1, null), 60));
        }
        written.addAll(merger.add(transfer(60_000, Actors.HOPPER, 1, 2, "iron", 100, null), 60));
        written.addAll(merger.all());
        assertEquals(List.of("-64", "+64", "-64", "+64", "-22", "+22", "-100", "+100"), written.stream()
                .map(event -> (event.action() == Action.CONTAINER_DEPOSIT ? "+" : "-") + event.amount()).toList());
    }

    /**
     * Whatever happens around containers: their moves stay between the other events of their block and the breaks
     * beside it, none is lost, and whichever time a rollback or a lookup is limited to, what left the sources since
     * then is what arrived at the destinations.
     */
    @Test
    public void movesNothingPastAnotherEventThereAndCutsBothEndsOfATransferAlike() {
        Random random = new Random(3);
        for (int round = 0; round < 200; round++) {
            MoveMerger merger = new MoveMerger();
            List<PendingEvent> captured = new ArrayList<>();
            List<PendingEvent> written = new ArrayList<>();
            long at = 0;
            for (int drain = 0; drain < 20; drain++) {
                List<PendingEvent> drained = new ArrayList<>();
                for (int i = random.nextInt(60); i > 0; i--) {
                    drained.addAll(random(random, at += random.nextInt(400)));
                }
                captured.addAll(drained);
                written.addAll(merger.add(drained, 5));
                written.addAll(random.nextInt(5) == 0 ? merger.all() : merger.due(T0 + at, 5));
            }
            written.addAll(merger.all());
            assertEquals(0, merger.held());
            assertEquals(between(captured), between(written));
            for (long limit = 0; limit <= at; limit += 500) {
                assertEquals(0, leftMinusArrived(written, T0 + limit), "since +" + limit + " ms");
            }
            assertTrue(captured.size() < 200 || written.size() < captured.size(), "nothing added up");
        }
    }

    /**
     * Per block, the other events there and the breaks beside it in order, and between them the amounts moved: what
     * a rollback and a lookup without a time limit get out of the history.
     */
    private static @NotNull Map<Long, List<Object>> between(@NotNull List<PendingEvent> events) {
        Map<Long, List<Object>> places = new HashMap<>();
        events.stream().sorted((a, b) -> Long.compare(a.stamp(), b.stamp())).forEach(event -> {
            if (event.actor().equals(ALEX)) {
                places.computeIfAbsent(event.position(), ignored -> new ArrayList<>()).add(event);
                if (event.action() == Action.BLOCK_BREAK) {
                    int x = BlockPositions.x(event.position());
                    places.computeIfAbsent(position(x - 1), ignored -> new ArrayList<>()).add(event);
                    places.computeIfAbsent(position(x + 1), ignored -> new ArrayList<>()).add(event);
                }
                return;
            }
            List<Object> history = places.computeIfAbsent(event.position(), ignored -> new ArrayList<>());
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

    /** What transfers took out of their sources from a time on, less what they put into their destinations. */
    private static int leftMinusArrived(@NotNull List<PendingEvent> events, long sinceMillis) {
        return events.stream().filter(event -> event.actor().equals(Actors.HOPPER)
                && !event.subject().equals("coal") && event.epochMillis() >= sinceMillis)
                .mapToInt(event -> event.action() == Action.CONTAINER_WITHDRAW ? event.amount() : -event.amount())
                .sum();
    }

    /** Something at one of four blocks, three of them in a row: mostly a hopper's transfer to another of them. */
    private static @NotNull List<PendingEvent> random(@NotNull Random random, long at) {
        int[] blocks = {0, 1, 2, 10};
        int block = blocks[random.nextInt(4)];
        Action action = random.nextBoolean() ? Action.CONTAINER_DEPOSIT : Action.CONTAINER_WITHDRAW;
        String item = random.nextBoolean() ? "iron" : "gold";
        byte[] data = random.nextInt(4) == 0 ? new byte[] {(byte) random.nextInt(2)} : null;
        return switch (random.nextInt(12)) {
            case 0 -> List.of(event(at, block, Action.BLOCK_BREAK, ALEX, "chest", 0, null));
            case 1 -> List.of(event(at, block, action, ALEX, item, 1 + random.nextInt(64), data));
            case 2 -> List.of(event(at, block, action, Actors.DISPENSER, "coal", 1, data));
            case 3 -> List.of(event(at, block, action, Actors.HOPPER, "coal", 1 + random.nextInt(2), data));
            default -> transfer(at, Actors.HOPPER, block, blocks[random.nextInt(4)], item, 1 + random.nextInt(2),
                    data);
        };
    }

    private static @NotNull List<String> shown(@NotNull List<PendingEvent> events) {
        return events.stream().map(event -> event.actor().name() + " "
                + (event.action() == Action.CONTAINER_DEPOSIT ? "+" : event.action() == Action.CONTAINER_WITHDRAW
                        ? "-" : event.action() + " ")
                + event.subject() + " " + event.amount() + " " + Arrays.toString(event.data()) + " at "
                + BlockPositions.x(event.position()) + " +" + (event.epochMillis() - T0)).toList();
    }

    /** The two ends of a transfer, as the recorder queues them: out of the source, then into the destination. */
    private static @NotNull List<PendingEvent> transfer(long at, @NotNull Actor actor, int from, int to,
            @NotNull String item, int amount, byte[] data) {
        return List.of(event(at, from, Action.CONTAINER_WITHDRAW, actor, item, amount, data),
                event(at, to, Action.CONTAINER_DEPOSIT, actor, item, amount, data));
    }

    private static @NotNull PendingEvent move(long at, int x, @NotNull Action action, @NotNull String item,
            int amount, byte[] data) {
        return event(at, x, action, Actors.HOPPER, item, amount, data);
    }

    private static @NotNull PendingEvent event(long at, int x, @NotNull Action action, @NotNull Actor actor,
            @NotNull String subject, int amount, byte[] data) {
        return new PendingEvent(EventIds.stamp(T0 + at, 0), "world", position(x), actor, action, subject, null,
                amount, data);
    }

    private static long position(int x) {
        return BlockPositions.pack(x, 64, 0);
    }
}
