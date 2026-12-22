package gg.moonrise.hawkeye.core.service.rollback.apply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.rollback.RollbackMode;
import gg.moonrise.hawkeye.core.service.rollback.plan.ChunkPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.ContainerSwap;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.SignPatch;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Jukebox;
import org.bukkit.entity.Zombie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** Applying a plan over ticks, chunk by chunk, on the region scheduler. */
public class ChunkApplierTest {

    private static final ChunkApplier.Progress NOTHING = new ChunkApplier.Progress() {
        @Override
        public void settled(List<Long> events) {
        }

        @Override
        public void chunkDone(int done, int total) {
        }
    };

    private ServerMock server;
    private World world;
    private ChunkApplier applier;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        TestPlugins.load();
        world = server.addSimpleWorld("world");
        applier = TestPlugins.bean(ChunkApplier.class);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aChunkIsSpreadOverTicksByTheTaskLimitAndEachEffectIsCounted() throws Exception {
        CompletableFuture<ChunkApplier.Result> missing = applier.apply(plan(new ChunkPlan("nowhere", 0, 0,
                List.of(stone(1), stone(2)))), 10, 2, NOTHING, new UndoLimits());
        assertTrue(missing.isDone(), "chunks of a missing world are skipped at once");
        assertEquals(2, missing.get().unapplied().events());
        CompletableFuture<ChunkApplier.Result> empty = applier.apply(plan(), 10, 2, NOTHING, new UndoLimits());
        assertTrue(empty.isDone(), "an empty plan is done at once");
        assertEquals(new ChunkApplier.Result(0, 0, 0, Unapplied.Report.NONE), empty.get());

        RollbackPlan plan = plan(new ChunkPlan("world", 0, 0, List.of(stone(1), stone(2), stone(3))));

        CompletableFuture<ChunkApplier.Result> result = applier.apply(plan, 1, 4, NOTHING, new UndoLimits());

        assertEquals(0, stones(1, 2, 3));
        server.getScheduler().performOneTick();
        assertEquals(1, stones(1, 2, 3));
        server.getScheduler().performOneTick();
        assertEquals(2, stones(1, 2, 3));
        assertFalse(result.isDone());
        server.getScheduler().performOneTick();
        assertEquals(3, stones(1, 2, 3));
        assertEquals(new ChunkApplier.Result(3, 0, 0, Unapplied.Report.NONE), result.get(1, TimeUnit.SECONDS));

        // Each effect is counted apart: items in a block that is no container, a removed entity, a missing one.
        world.getBlockAt(5, 64, 0).setType(Material.JUKEBOX);
        Zombie zombie = world.spawn(new Location(world, 40.5, 64, 40.5), Zombie.class);
        CompletableFuture<ChunkApplier.Result> mixed = applier.apply(plan(new ChunkPlan("world", 0, 0, List.of(
                new PlannedChange.AdjustItems(BlockPositions.pack(5, 64, 0), "minecraft:music_disc_cat", new byte[0],
                        List.of(new PlannedChange.ItemEvent(1, 1)), false),
                new PlannedChange.RemoveEntity(BlockPositions.pack(1, 64, 0), zombie.getUniqueId(), 2),
                new PlannedChange.RemoveEntity(BlockPositions.pack(1, 64, 0), UUID.randomUUID(), 3)))), 10, 1,
                NOTHING, new UndoLimits());
        server.getScheduler().performOneTick();
        assertEquals(new ChunkApplier.Result(0, 1, 1, Unapplied.Report.NONE), mixed.get(1, TimeUnit.SECONDS));
        assertEquals(Material.MUSIC_DISC_CAT, ((Jukebox) world.getBlockAt(5, 64, 0).getState()).getRecord().getType());
        assertFalse(zombie.isValid());
    }

    @Test
    public void onlyTheConfiguredNumberOfChunksIsInFlight() throws Exception {
        RollbackPlan plan = plan(
                new ChunkPlan("world", 0, 0, List.of(stone(1))),
                new ChunkPlan("world", 1, 0, List.of(stone(17))),
                new ChunkPlan("world", 2, 0, List.of(stone(33))));
        List<String> progress = new CopyOnWriteArrayList<>();

        CompletableFuture<ChunkApplier.Result> result = applier.apply(plan, 100, 1,
                new ChunkApplier.Progress() {
                    @Override
                    public void settled(List<Long> events) {
                        events.forEach(event -> progress.add("event " + event));
                    }

                    @Override
                    public void chunkDone(int done, int total) {
                        progress.add(done + "/" + total);
                    }
                }, new UndoLimits());

        server.getScheduler().performOneTick();
        assertEquals(1, stones(1, 17, 33));
        server.getScheduler().performOneTick();
        server.getScheduler().performOneTick();
        assertEquals(3, stones(1, 17, 33));
        assertEquals(List.of("event 1", "1/3", "event 17", "2/3", "event 33", "3/3"), progress);
        assertEquals(new ChunkApplier.Result(3, 0, 0, Unapplied.Report.NONE), result.get(1, TimeUnit.SECONDS));
    }

    private static RollbackPlan plan(ChunkPlan... chunks) {
        return new RollbackPlan(RollbackMode.ROLLBACK, List.of(chunks));
    }

    private static PlannedChange stone(int x) {
        return new PlannedChange.SetBlock(BlockPositions.pack(x, 64, 0), "minecraft:stone", new byte[0], SignPatch.NONE,
                ContainerSwap.NONE, true, List.of((long) x));
    }

    private int stones(int... xs) {
        int count = 0;
        for (int x : xs) {
            if (world.getBlockAt(x, 64, 0).getType() == Material.STONE) {
                count++;
            }
        }
        return count;
    }
}
