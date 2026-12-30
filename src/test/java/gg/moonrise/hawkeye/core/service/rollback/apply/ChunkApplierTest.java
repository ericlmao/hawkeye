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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.bukkit.Chunk;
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
import org.mockbukkit.mockbukkit.block.BlockMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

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
        // On a busy machine the first change can take the whole share of a tick.
        assertEquals(new ChunkApplier.Result(0, 1, 1, Unapplied.Report.NONE), tickUntilDone(mixed));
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

    @Test
    public void aTaskEndsWhenItsShareOfTheTickIsSpent() throws Exception {
        AtomicLong spin = new AtomicLong(ChunkApplier.TICK_NANOS / 3);
        WorldMock slow = new WorldMock(Material.AIR, 4) {
            @Override
            public BlockMock getBlockAt(int x, int y, int z) {
                long until = System.nanoTime() + spin.get();
                while (System.nanoTime() < until) {
                    Thread.onSpinWait();
                }
                return super.getBlockAt(x, y, z);
            }
        };
        slow.setName("slow");
        server.addWorld(slow);
        slow.loadChunk(0, 0);
        List<Long> settled = new ArrayList<>();

        CompletableFuture<ChunkApplier.Result> result = applier.apply(plan(new ChunkPlan("slow", 0, 0, List.of(
                stone(1), stone(2), stone(3), stone(4), stone(5), stone(6), stone(7), stone(8)))), 100, 1,
                settling(settled), new UndoLimits());

        server.getScheduler().performOneTick();
        assertTrue(!settled.isEmpty() && settled.size() <= 3, "in one tick: " + settled);
        for (int tick = 0; tick < 8 && !result.isDone(); tick++) {
            server.getScheduler().performOneTick();
        }
        assertEquals(new ChunkApplier.Result(8, 0, 0, Unapplied.Report.NONE), result.get(1, TimeUnit.SECONDS));
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L), settled);

        // However many workers there are, they share the same time: with little for each, one change at a time.
        settled.clear();
        ChunkPlan[] chunks = IntStream.range(0, 64).mapToObj(x -> new ChunkPlan("slow", x, 0,
                List.of(stone(x << 4), stone((x << 4) + 1)))).toArray(ChunkPlan[]::new);
        IntStream.range(0, 64).forEach(x -> slow.loadChunk(x, 0));
        CompletableFuture<ChunkApplier.Result> many = applier.apply(plan(chunks), 100, 64, settling(settled),
                new UndoLimits());
        spin.set(ChunkApplier.TICK_NANOS / 60);
        server.getScheduler().performOneTick();
        assertEquals(64, settled.size());
        server.getScheduler().performOneTick();
        assertEquals(128, many.get(1, TimeUnit.SECONDS).blocks());

        // The chunk that is left when the others are done has their time too, but not before the next tick.
        settled.clear();
        chunks[63] = new ChunkPlan("slow", 63, 0, IntStream.range(0, 40).mapToObj(change -> stone((63 << 4)
                + change % 16)).toList());
        IntStream.range(0, 63).forEach(x -> chunks[x] = new ChunkPlan("slow", x, 0, List.of(stone(x << 4))));
        CompletableFuture<ChunkApplier.Result> uneven = applier.apply(plan(chunks), 100, 64, settling(settled),
                new UndoLimits());
        server.getScheduler().performOneTick();
        assertEquals(64, settled.size());
        int ticks = 0;
        while (!uneven.isDone() && ticks < 40) {
            server.getScheduler().performOneTick();
            ticks++;
        }
        assertTrue(uneven.isDone());
        assertEquals(103, settled.size());
        assertTrue(ticks < 20, "one change a tick would take 39: " + ticks);
    }

    @Test
    public void aChunkThatIsNotLoadedIsNotTouchedUntilTheServerLoadedIt() throws Exception {
        Map<Integer, CompletableFuture<Chunk>> loading = new HashMap<>();
        WorldMock far = new WorldMock(Material.AIR, 4) {
            @Override
            public CompletableFuture<Chunk> getChunkAtAsync(int x, int z, boolean gen, boolean urgent) {
                return loading.computeIfAbsent(x, chunk -> new CompletableFuture<>());
            }
        };
        far.setName("far");
        server.addWorld(far);
        far.loadChunk(1, 0);
        List<Long> settled = new ArrayList<>();
        CompletableFuture<ChunkApplier.Result> result = applier.apply(plan(
                new ChunkPlan("far", 0, 0, List.of(stone(1), stone(2))), new ChunkPlan("far", 1, 0, List.of(stone(17))),
                new ChunkPlan("far", 2, 0, List.of(stone(33)))), 1, 2, settling(settled), new UndoLimits());

        server.getScheduler().performOneTick();
        assertEquals(Set.of(0, 2), loading.keySet(), "the first chunk, and the third ahead of its turn");
        server.getScheduler().performTicks(4);
        assertEquals(List.of(17L), settled);

        far.loadChunk(0, 0);
        loading.get(0).complete(far.getChunkAt(0, 0));
        assertEquals(List.of(17L), settled, "changed in a task of its own, not by the thread that loaded it");
        server.getScheduler().performTicks(2);
        assertEquals(List.of(17L, 1L, 2L), settled);
        // It cannot be loaded ahead: the change itself tries, and its outcome counts.
        loading.get(2).completeExceptionally(new IllegalStateException("no such chunk"));
        server.getScheduler().performOneTick();
        assertEquals(new ChunkApplier.Result(4, 0, 0, Unapplied.Report.NONE), result.get(1, TimeUnit.SECONDS));

        // However many chunks there are, two workers wait for theirs and have the next two loaded, in the plan's order.
        loading.clear();
        CompletableFuture<ChunkApplier.Result> many = applier.apply(plan(IntStream.range(10, 20)
                .mapToObj(x -> new ChunkPlan("far", x, 0, List.of(stone(x << 4)))).toArray(ChunkPlan[]::new)), 1, 2,
                NOTHING, new UndoLimits());
        server.getScheduler().performTicks(5);
        assertEquals(Set.of(10, 11, 12, 13), loading.keySet());
        loading.get(11).complete(null);
        server.getScheduler().performTicks(5);
        assertEquals(Set.of(10, 11, 12, 13, 14), loading.keySet(), "one done, one more on its way");
        for (int x = 10; x < 20; x++) {
            loading.get(x).complete(null);
            server.getScheduler().performTicks(3);
        }
        assertEquals(10, many.get(1, TimeUnit.SECONDS).blocks());

        // The shutdown ends an operation whose chunk never comes.
        CompletableFuture<ChunkApplier.Result> cut = applier.apply(plan(new ChunkPlan("far", 5, 0,
                List.of(stone(81)))), 1, 1, settling(settled), new UndoLimits());
        server.getScheduler().performOneTick();
        applier.stop();
        assertTrue(cut.isCompletedExceptionally());
        int waiting = server.getScheduler().getPendingTasks().size();
        loading.get(5).complete(far.getChunkAt(5, 0));
        assertEquals(waiting, server.getScheduler().getPendingTasks().size(), "no task for a chunk that came late");
        server.getScheduler().performTicks(2);
        assertEquals(List.of(17L, 1L, 2L, 33L), settled, "nothing changes after the shutdown");
    }

    @Test
    public void theTaskThatFinishesAChunkAsksForTheNextOneToLoadAhead() throws Exception {
        Map<Integer, CompletableFuture<Chunk>> loading = new LinkedHashMap<>();
        WorldMock far = new WorldMock(Material.AIR, 4) {
            @Override
            public CompletableFuture<Chunk> getChunkAtAsync(int x, int z, boolean gen, boolean urgent) {
                return loading.computeIfAbsent(x, chunk -> new CompletableFuture<>());
            }
        };
        far.setName("far");
        server.addWorld(far);
        far.loadChunk(0, 0);
        CompletableFuture<ChunkApplier.Result> result = applier.apply(plan(
                new ChunkPlan("far", 0, 0, List.of(stone(1), stone(2))), new ChunkPlan("far", 1, 0, List.of(stone(17))),
                new ChunkPlan("far", 2, 0, List.of(stone(33))), new ChunkPlan("far", 3, 0, List.of(stone(49)))), 1, 1,
                NOTHING, new UndoLimits());
        assertEquals(List.of(), List.copyOf(loading.keySet()), "not on the thread that starts the operation");

        server.getScheduler().performOneTick();
        assertEquals(List.of(1), List.copyOf(loading.keySet()), "the first chunk is not done yet");
        server.getScheduler().performOneTick();
        assertEquals(List.of(1, 2), List.copyOf(loading.keySet()), "asked for in the tick that ends the first chunk");
        server.getScheduler().performTicks(5);
        assertEquals(List.of(1, 2), List.copyOf(loading.keySet()), "two chunks for a worker at most");

        loading.get(1).complete(null);
        assertEquals(List.of(1, 2), List.copyOf(loading.keySet()), "not on the thread that ends a load");
        server.getScheduler().performOneTick();
        assertEquals(List.of(1, 2, 3), List.copyOf(loading.keySet()));
        loading.get(2).complete(null);
        loading.get(3).complete(null);
        server.getScheduler().performTicks(4);
        assertEquals(5, result.get(1, TimeUnit.SECONDS).blocks());
        assertEquals(List.of(1, 2, 3), List.copyOf(loading.keySet()), "nothing after the last chunk");
    }

    /** There can be a million changes for a world that is gone, and the thread that ran into them ticks a region. */
    @Test
    public void theThreadOfARegionDoesNotListWhatAWorldThatIsGoneHeld() throws Exception {
        Thread region = Thread.currentThread();
        List<Integer> listedByRegion = new CopyOnWriteArrayList<>();
        List<Integer> chunks = new CopyOnWriteArrayList<>();
        ChunkApplier.Progress progress = new ChunkApplier.Progress() {
            @Override
            public void settled(List<Long> events) {
            }

            @Override
            public void chunkDone(int done, int total) {
                chunks.add(done);
                if (Thread.currentThread() == region) {
                    listedByRegion.add(done);
                }
            }
        };
        PlannedChange.AdjustItems items = new PlannedChange.AdjustItems(BlockPositions.pack(100, 64, 0),
                "minecraft:diamond", new byte[0], List.of(new PlannedChange.ItemEvent(1, 2),
                        new PlannedChange.ItemEvent(2, 3), new PlannedChange.ItemEvent(3, -1)), false);
        CompletableFuture<ChunkApplier.Result> result = applier.apply(plan(
                new ChunkPlan("world", 0, 0, List.of(stone(1))),
                new ChunkPlan("nowhere", 0, 0, List.of(items, stone(101), stone(102))),
                new ChunkPlan("nowhere", 1, 0, IntStream.range(200, 300).mapToObj(ChunkApplierTest::stone).toList()),
                new ChunkPlan("world", 0, 0, List.of(stone(2)))), 10, 1, progress, new UndoLimits());

        ChunkApplier.Result applied = tickUntilDone(result);

        assertEquals(2, applied.blocks());
        assertEquals(105, applied.unapplied().events());
        assertEquals(103, applied.unapplied().places());
        assertEquals(List.of("100 minecraft:diamond 4 3", "101 minecraft:stone 0 1", "102 minecraft:stone 0 1",
                "200 minecraft:stone 0 1", "201 minecraft:stone 0 1"), applied.unapplied().first().stream()
                .map(left -> left.x() + " " + left.what() + " " + left.amount() + " " + left.events()).toList());
        assertEquals(List.of(1, 2, 3, 4), chunks);
        assertEquals(List.of(1, 4), listedByRegion);
    }

    @Test
    public void anOperationEndsWhenTheServerCannotLoadAChunkOrItsWorldGoes() throws Exception {
        CompletableFuture<Chunk> loading = new CompletableFuture<>();
        WorldMock broken = new WorldMock(Material.AIR, 4) {
            @Override
            public boolean isChunkLoaded(int x, int z) {
                if (x < 2) {
                    throw new IllegalStateException("no chunk system");
                }
                return false;
            }

            @Override
            public CompletableFuture<Chunk> getChunkAtAsync(int x, int z, boolean gen, boolean urgent) {
                return loading;
            }
        };
        broken.setName("broken");
        WorldMock silent = new WorldMock(Material.AIR, 4) {
            @Override
            public CompletableFuture<Chunk> getChunkAtAsync(int x, int z, boolean gen, boolean urgent) {
                return new CompletableFuture<>();
            }
        };
        silent.setName("silent");
        server.addWorld(broken);
        List<Long> settled = new ArrayList<>();

        // Asking the server about the chunk fails, for the chunk itself and for the one ahead: both are still changed.
        CompletableFuture<ChunkApplier.Result> asked = applier.apply(plan(
                new ChunkPlan("broken", 0, 0, List.of(stone(1))), new ChunkPlan("broken", 1, 0, List.of(stone(17)))),
                10, 1, settling(settled), new UndoLimits());
        server.getScheduler().performTicks(2);
        assertEquals(new ChunkApplier.Result(2, 0, 0, Unapplied.Report.NONE), asked.get(1, TimeUnit.SECONDS));

        // The world goes while its chunk loads: its changes are listed, and the next chunk has its turn.
        CompletableFuture<ChunkApplier.Result> left = applier.apply(plan(
                new ChunkPlan("broken", 2, 0, List.of(stone(33), stone(34))), new ChunkPlan("world", 0, 0, List.of()),
                new ChunkPlan("world", 0, 0, List.of(stone(3)))), 10, 1, settling(settled), new UndoLimits());
        server.getScheduler().performOneTick();
        server.removeWorld(broken);
        loading.complete(null);
        assertEquals(1, tickUntilDone(left).blocks());
        assertEquals(2, left.get().unapplied().events());
        assertEquals(List.of(1L, 17L, 3L), settled);

        // A load that is never answered is not waited for for ever, whether its world is there or not.
        server.addWorld(silent);
        applier.tune(20);
        CompletableFuture<ChunkApplier.Result> unanswered = applier.apply(plan(
                new ChunkPlan("silent", 0, 0, List.of(stone(4)))), 10, 1, settling(settled), new UndoLimits());
        assertEquals(1, tickUntilDone(unanswered).blocks());
        CompletableFuture<ChunkApplier.Result> gone = applier.apply(plan(
                new ChunkPlan("silent", 1, 0, List.of(stone(20)))), 10, 1, settling(settled), new UndoLimits());
        server.getScheduler().performOneTick();
        server.removeWorld(silent);
        assertEquals(1, tickUntilDone(gone).unapplied().events());
        assertEquals(List.of(1L, 17L, 3L, 4L), settled);
    }

    /** Ticks as a server does while something else, a time limit, has to happen first. */
    private ChunkApplier.Result tickUntilDone(CompletableFuture<ChunkApplier.Result> result) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!result.isDone() && System.nanoTime() < until) {
            server.getScheduler().performOneTick();
            Thread.onSpinWait();
        }
        return result.get(1, TimeUnit.SECONDS);
    }

    private static ChunkApplier.Progress settling(List<Long> settled) {
        return new ChunkApplier.Progress() {
            @Override
            public void settled(List<Long> events) {
                settled.addAll(events);
            }

            @Override
            public void chunkDone(int done, int total) {
            }
        };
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
