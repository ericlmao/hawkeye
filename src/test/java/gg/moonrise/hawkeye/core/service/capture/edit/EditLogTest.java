package gg.moonrise.hawkeye.core.service.capture.edit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.event.EventQueue;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.container.OpenContainers;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedEdit;
import gg.moonrise.hawkeye.entity.payload.Payload;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.block.data.BlockData;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

public class EditLogTest {

    private static final Payload DIAMONDS = new Payload.Inventory(List.of(new Payload.Slot(0, new byte[] {1})));
    private static final Payload STICKS = new Payload.Inventory(List.of(new Payload.Slot(0, new byte[] {2})));
    private static final String CHEST = "minecraft:chest[facing=north,type=single,waterlogged=false]";
    private static final String WET_CHEST = "minecraft:chest[facing=north,type=single,waterlogged=true]";
    private static final String WATER = "minecraft:water[level=0]";

    private EventQueue queue;
    private EditLog edit;

    @BeforeEach
    public void setUp() {
        ServerMock server = MockBukkit.mock();
        HawkeyeConfigProvider config = new HawkeyeConfigProvider(MockBukkit.createMockPlugin("Hawkeye"),
                name -> Optional.empty());
        config.load();
        queue = new EventQueue(config);
        edit = new EditLog(new EventClock(Clock.systemUTC()), queue, OpenContainers.NONE,
                server.addSimpleWorld("world"), Actors.WORLDEDIT, true);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aChangedBlockIsOneEventAndOneThatHeldSomethingIsBrokenFirst() {
        assertEquals(List.of("BLOCK_PLACE minecraft:stone <- minecraft:air"), change("minecraft:air", null,
                "minecraft:stone", null));
        assertEquals(List.of("BLOCK_CHANGE " + CHEST + " <- minecraft:stone +"), change("minecraft:stone", null,
                CHEST, DIAMONDS));
        assertEquals(List.of(), change(CHEST, DIAMONDS, CHEST, DIAMONDS));

        assertEquals(List.of("BLOCK_BREAK " + CHEST + " <- minecraft:air +"), change(CHEST, DIAMONDS,
                "minecraft:air", null));
        assertEquals(List.of("BLOCK_BREAK " + CHEST + " <- minecraft:air +",
                "BLOCK_PLACE minecraft:stone <- minecraft:air"), change(CHEST, DIAMONDS, "minecraft:stone", null));
        assertEquals(List.of("BLOCK_BREAK " + CHEST + " <- minecraft:air +",
                "BLOCK_PLACE " + CHEST + " <- minecraft:air +"), change(CHEST, DIAMONDS, CHEST, STICKS),
                "other contents in the same block");
        assertEquals(List.of("BLOCK_BREAK " + CHEST + " <- minecraft:air",
                "BLOCK_PLACE " + CHEST + " <- minecraft:air +"), change(CHEST, null, CHEST, STICKS),
                "an empty chest replaced by a filled one");

        // A tool that empties a container and leaves the block entity where it is.
        Payload named = new Payload.Inventory(List.of(new Payload.Slot(0, new byte[] {1})), new byte[] {7});
        assertEquals(new Payload.Inventory(List.of(), new byte[] {7}),
                block(CHEST, null).over(block(WET_CHEST, named)).contents(), "its name stays, its items go");
        assertNull(block(CHEST, null).over(block(WET_CHEST, DIAMONDS)).contents());
        assertNull(block("minecraft:campfire[lit=false]", null).over(block("minecraft:campfire", named)).contents(),
                "a campfire's data is the food it loses");

        assertEquals(List.of("BLOCK_BREAK " + WET_CHEST + " <- " + WATER + " +"), change(WET_CHEST, DIAMONDS,
                WATER, null), "the water a waterlogged chest leaves behind is not placed");
        assertEquals(List.of("BLOCK_BREAK " + WET_CHEST + " <- minecraft:air +"), change(WET_CHEST, DIAMONDS,
                "minecraft:air", null), "an edit that sets air leaves no water");
    }

    @Test
    public void onlyAnEditThatQueuedBlocksItselfWaitsForRoom() throws InterruptedException {
        queue.offer(new Blocks(600_000), true);
        assertFalse(waits(false), "a copy to the clipboard only reads: another edit's blocks do not hold it up");
        assertTrue(waits(true), "unless nothing would make an edit wait at its end");
        Thread unchanged = Thread.ofPlatform().daemon().start(edit::awaitRoom);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (unchanged.isAlive() && unchanged.getState() != Thread.State.TIMED_WAITING
                && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertTrue(unchanged.isAlive(), "then it is held up");
        edit.record(new Blocks(1));
        assertTrue(waits(false));

        queue.drain(10);
        unchanged.join(TimeUnit.SECONDS.toMillis(3));
        assertFalse(unchanged.isAlive());
    }

    /** Asked on another thread than the one that runs the game, which never waits. */
    private boolean waits(boolean unchanged) {
        return CompletableFuture.supplyAsync(() -> edit.waits(unchanged)).join();
    }

    /** The events as {@code <action> <subject> <- <secondary>}, with a {@code +} for a payload. */
    private @NotNull List<String> change(@NotNull String before, @Nullable Payload held, @NotNull String after,
            @Nullable Payload holds) {
        return edit.change(edit.stamp(), 1, 64, 1, block(before, held), block(after, holds)).stream()
                .map(EditLogTest::text)
                .toList();
    }

    private static @NotNull String text(@NotNull PendingEvent event) {
        return event.action() + " " + event.subject() + " <- " + event.secondary() + (event.data() == null ? "" : " +");
    }

    private static @NotNull EditedBlock block(@NotNull String state, @Nullable Payload contents) {
        BlockData data = Bukkit.createBlockData(state);
        return new EditedBlock(state, data, contents != null, contents);
    }

    /**
     * An edit's part of so many blocks, which nobody takes.
     *
     * @param blocks how many
     */
    private record Blocks(int blocks) implements QueuedEdit {

        @Override
        public int left() {
            return blocks;
        }

        @Override
        public boolean take(@NotNull List<PendingEvent> events) {
            return false;
        }
    }
}
