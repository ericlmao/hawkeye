package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.ArrayDeque;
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
    public void addsEqualMovesUpUntilTheFirstIsOldEnoughAndReleasesALineAsOne() {
        MoveMerger merger = merger();
        byte[] sword = {1, 2};
        List<PendingEvent> moves = new ArrayList<>();
        // Taken from the ground, twice; then transfers out of 20 that differ in one thing each.
        moves.add(move(0, 7, Action.CONTAINER_DEPOSIT, "coal", 1, null));
        moves.add(move(400, 7, Action.CONTAINER_DEPOSIT, "coal", 1, null));
        moves.addAll(transfer(800, Actors.HOPPER, 20, 21, "iron", 1, null));
        moves.addAll(transfer(900, Actors.HOPPER, 20, 21, "iron", 1, null));
        moves.addAll(transfer(1_000, Actors.HOPPER, 20, 21, "gold", 2, null));
        moves.addAll(transfer(1_100, Actors.HOPPER, 20, 21, "sword", 1, sword));
        moves.addAll(transfer(1_200, Actors.HOPPER, 20, 21, "sword", 1, sword.clone()));
        moves.addAll(transfer(1_300, Actors.HOPPER, 20, 21, "sword", 1, new byte[] {1, 3}));
        moves.addAll(transfer(1_400, Actors.DISPENSER, 20, 21, "iron", 1, null));
        moves.addAll(transfer(5_000, Actors.HOPPER, 20, 40, "iron", 1, null));
        moves.add(move(59_999, 7, Action.CONTAINER_DEPOSIT, "coal", 3, null));
        assertEquals(List.of(), merger.add(moves, 60));
        assertEquals(13, merger.held());
        assertEquals(List.of(), merger.due(T0 + 59_999, 60));
        assertEquals(List.of("#hopper +coal 5 null at 7 +59999"), shown(merger.due(T0 + 60_000, 60)));
        // A late event is due by its own time too, as when a long queue is taken at once after an outage. Every sum
        // with an end at 20 goes with the oldest, in the order of their first moves, at the time of the last move.
        assertEquals(List.of("#hopper -iron 2 null at 20 +5000", "#hopper +iron 2 null at 21 +5000",
                "#hopper -gold 2 null at 20 +5000", "#hopper +gold 2 null at 21 +5000",
                "#hopper -sword 2 [1, 2] at 20 +5000", "#hopper +sword 2 [1, 2] at 21 +5000",
                "#hopper -sword 1 [1, 3] at 20 +5000", "#hopper +sword 1 [1, 3] at 21 +5000",
                "#dispenser -iron 1 null at 20 +5000", "#dispenser +iron 1 null at 21 +5000",
                "#hopper -iron 1 null at 20 +5000", "#hopper +iron 1 null at 40 +5000"),
                shown(merger.add(transfer(60_800, Actors.HOPPER, 50, 51, "iron", 1, null), 60)));
        assertEquals(2, merger.held());

        // Someone at a block beside a held one: a transaction there is another container's, a break may be the
        // other half of a double chest, to either side.
        PendingEvent taken = event(60_900, 49, Action.CONTAINER_WITHDRAW, ALEX, "iron", 1, null);
        assertEquals(List.of(taken), merger.add(List.of(taken), 60));
        PendingEvent broken = new PendingEvent(EventIds.stamp(T0 + 61_000, 0), "world",
                BlockPositions.pack(51, 64, -1), ALEX, Action.BLOCK_BREAK, "chest", null, 0, null);
        assertEquals(List.of("#hopper -iron 1 null at 50 +60800", "#hopper +iron 1 null at 51 +60800",
                "Alex BLOCK_BREAK chest 0 null at 51 +61000"), shown(merger.add(List.of(broken), 60)));
        assertEquals(0, merger.held());

        // A clock set back an hour: nothing waits for it to catch up.
        merger.add(List.of(move(62_000, 7, Action.CONTAINER_DEPOSIT, "coal", 1, null)), 60);
        assertEquals(List.of(), merger.due(T0 + 62_000, 60));
        assertEquals(1, merger.due(T0 - 3_600_000, 60).size());
        // Switched off: what is held goes first, and nothing is held any more.
        merger.add(List.of(move(63_000, 7, Action.CONTAINER_DEPOSIT, "coal", 1, null)), 60);
        assertEquals(List.of("#hopper +coal 1 null at 7 +63000", "#hopper +coal 1 null at 7 +63500"),
                shown(merger.add(List.of(move(63_500, 7, Action.CONTAINER_DEPOSIT, "coal", 1, null)), 0)));
        assertEquals(0, merger.held());
        assertEquals(moves, merger.add(moves, 0));
    }

    /**
     * A chest feeds a hopper that feeds a chest. Released one by one, the two sums would end at different moments, and
     * a rollback limited to a time between them would return to the first chest what the hopper has long passed on.
     * Nor does the line go behind a break that was stamped before its last move.
     */
    @Test
    public void releasesEverySumOfALineTogetherWithTheTimeOfItsLastMove() {
        MoveMerger merger = merger();
        List<PendingEvent> moves = new ArrayList<>(transfer(0, Actors.HOPPER, 10, 11, "iron", 1, null));
        for (int i = 0; i < 31; i++) {
            if (i > 0) {
                moves.addAll(transfer(i * 400L - 200, Actors.HOPPER, 2, 3, "iron", 1, null));
            }
            moves.addAll(transfer(i * 400L, Actors.HOPPER, 1, 2, "iron", 1, null));
        }
        moves.add(event(12_250, 3, Action.CONTAINER_WITHDRAW, ALEX, "iron", 10, null));
        moves.addAll(transfer(12_400, Actors.HOPPER, 1, 2, "iron", 1, null));
        assertEquals(List.of("#hopper -iron 31 null at 1 +12000", "#hopper +iron 31 null at 2 +12000",
                "#hopper -iron 30 null at 2 +12000", "#hopper +iron 30 null at 3 +12000",
                "Alex -iron 10 null at 3 +12250"), shown(merger.add(moves, 60)));
        assertEquals(List.of("#hopper -iron 1 null at 10 +0", "#hopper +iron 1 null at 11 +0",
                "#hopper -iron 1 null at 1 +12400", "#hopper +iron 1 null at 2 +12400"), shown(merger.all()));

        // An edit is stamped before it is queued, so a move made meanwhile is queued in front of it with a later
        // stamp. The line stays in front of the break: the contents the break recorded hold what it moved, and a
        // rollback of both would leave them there and return them to the first chest as well.
        MoveMerger edited = merger();
        List<PendingEvent> queued = new ArrayList<>(transfer(0, Actors.HOPPER, 1, 2, "iron", 1, null));
        queued.addAll(transfer(400, Actors.HOPPER, 2, 3, "iron", 1, null));
        queued.addAll(transfer(1_000, Actors.HOPPER, 1, 2, "iron", 1, null));
        queued.add(event(900, 3, Action.BLOCK_BREAK, ALEX, "chest", 0, null));
        assertEquals(List.of("#hopper -iron 2 null at 1 +899", "#hopper +iron 2 null at 2 +899",
                "#hopper -iron 1 null at 2 +899", "#hopper +iron 1 null at 3 +899",
                "Alex BLOCK_BREAK chest 0 null at 3 +900"), shown(edited.add(queued, 60)));
        // A line with a sum that began after the break's stamp keeps its time, wherever in the line that sum is:
        // its blocks may have been written with a later one meanwhile, and the times at a block never go back.
        queued = new ArrayList<>(transfer(3_000, Actors.HOPPER, 0, 1, "iron", 1, null));
        queued.addAll(transfer(3_050, Actors.HOPPER, 2, 3, "iron", 1, null));
        queued.addAll(transfer(3_600, Actors.HOPPER, 1, 2, "iron", 1, null));
        queued.add(event(3_500, 3, Action.BLOCK_BREAK, ALEX, "chest", 0, null));
        assertEquals(List.of("#hopper -iron 1 null at 0 +3600", "#hopper +iron 1 null at 1 +3600",
                "#hopper -iron 1 null at 2 +3600", "#hopper +iron 1 null at 3 +3600",
                "#hopper -iron 1 null at 1 +3600", "#hopper +iron 1 null at 2 +3600",
                "Alex BLOCK_BREAK chest 0 null at 3 +3500"), shown(edited.add(queued, 60)));
        // A break beside the line (the other half of a double chest) also takes a line that began before it in
        // front, with the stamp just before its own.
        queued = new ArrayList<>(transfer(5_000, Actors.HOPPER, 1, 2, "iron", 1, null));
        queued.addAll(transfer(5_400, Actors.HOPPER, 1, 2, "iron", 1, null));
        queued.add(event(5_200, 3, Action.BLOCK_BREAK, ALEX, "chest", 0, null));
        List<PendingEvent> beside = edited.add(queued, 60);
        assertEquals(List.of("#hopper -iron 2 null at 1 +5199", "#hopper +iron 2 null at 2 +5199",
                "Alex BLOCK_BREAK chest 0 null at 3 +5200"), shown(beside));
        assertEquals(EventIds.stamp(T0 + 5_200, 0) - 1, beside.getFirst().stamp());
        assertEquals(0, edited.held());
    }

    @Test
    public void holdsOnlySoManyEventsSoMuchItemDataAndASlotOfTheItemInOneEvent() {
        MoveMerger merger = merger();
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
        assertEquals(List.of("-64", "+64", "-64", "+64", "-22", "+22", "-100", "+100"), amounts(written));

        // Eggs fill a slot at 16, and what does not stack is never added up: 64 totems fit no chest in one piece.
        written.clear();
        for (int i = 0; i < 20; i++) {
            written.addAll(merger.add(transfer(70_000 + i, Actors.HOPPER, 5, 6, "egg", 1, null), 60));
        }
        for (int i = 0; i < 3; i++) {
            written.addAll(merger.add(transfer(71_000 + i, Actors.HOPPER, 8, 9, "totem", 1, null), 60));
        }
        written.addAll(merger.all());
        assertEquals(List.of("-16", "+16", "-1", "+1", "-1", "+1", "-4", "+4", "-1", "+1"), amounts(written));
    }

    /**
     * Whatever happens around containers: their moves stay between the other events of their block and the breaks
     * beside it, none is lost, and whichever time a rollback is limited to, it takes the moves of every block from
     * one moment on and both ends of a transfer alike.
     */
    @Test
    public void movesNothingPastAnotherEventThereAndKeepsEveryBlockInStep() {
        Random random = new Random(3);
        for (int round = 0; round < 200; round++) {
            MoveMerger merger = merger();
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
            assertInStep(captured, written);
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
            moved.merge(end(event), event.amount(), Integer::sum);
        });
        return places;
    }

    /**
     * Gives every captured event the time it is written with: a move that of the sum it went into (what is written
     * for one end of one block holds its moves in their order). At each block these times never go back, so the
     * events from any time on are the block's events from one moment on; and a transfer's two ends have the same one.
     */
    private static void assertInStep(@NotNull List<PendingEvent> captured, @NotNull List<PendingEvent> written) {
        Map<String, ArrayDeque<long[]>> sums = new HashMap<>();
        for (PendingEvent event : written) {
            sums.computeIfAbsent(event.position() + end(event), ignored -> new ArrayDeque<>())
                    .add(new long[] {event.stamp(), event.amount()});
        }
        Map<Long, Long> newest = new HashMap<>();
        PendingEvent before = null;
        long beforeStamp = 0;
        for (PendingEvent event : captured) {
            long stamp = event.stamp();
            if (!event.actor().equals(ALEX)) {
                ArrayDeque<long[]> ends = sums.getOrDefault(event.position() + end(event), new ArrayDeque<>());
                long[] first = ends.peekFirst();
                assertTrue(first != null, "a move that is written nowhere");
                stamp = first[0];
                // Two sums of one line may share a move between them, as they are told apart by their other end.
                for (int left = event.amount(); left > 0;) {
                    long[] sum = ends.peekFirst();
                    assertTrue(sum != null && sum[0] == stamp, "a move in sums of two times");
                    long taken = Math.min(left, sum[1]);
                    left -= (int) taken;
                    sum[1] -= taken;
                    if (sum[1] == 0) {
                        ends.removeFirst();
                    }
                }
            }
            Long earlier = newest.put(event.position(), stamp);
            assertTrue(earlier == null || earlier <= stamp, () -> "at " + BlockPositions.x(event.position())
                    + " a move is written with an earlier time than one before it");
            if (before != null && before.stamp() == event.stamp() && before.action() == Action.CONTAINER_WITHDRAW
                    && event.action() == Action.CONTAINER_DEPOSIT && before.actor().equals(Actors.HOPPER)
                    && event.actor().equals(Actors.HOPPER) && end(before).substring(1).equals(end(event).substring(1))
                    && before.amount() == event.amount()) {
                assertEquals(beforeStamp, stamp, "the two ends of a transfer");
            }
            before = event;
            beforeStamp = stamp;
        }
    }

    /** What makes two moves at a block equal, with the direction in front. */
    private static @NotNull String end(@NotNull PendingEvent event) {
        return (event.action() == Action.CONTAINER_DEPOSIT ? "+" : "-") + event.actor().name() + event.subject()
                + Arrays.toString(event.data());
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

    /** A merger for which eggs stack to 16 and totems not at all. */
    private static @NotNull MoveMerger merger() {
        return new MoveMerger(event -> switch (event.subject()) {
            case "egg" -> 16;
            case "totem" -> 1;
            default -> 64;
        });
    }

    private static @NotNull List<String> amounts(@NotNull List<PendingEvent> events) {
        return events.stream()
                .map(event -> (event.action() == Action.CONTAINER_DEPOSIT ? "+" : "-") + event.amount()).toList();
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
