package gg.moonrise.hawkeye.core.service.rollback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.rollback.apply.WorldWriter;
import gg.moonrise.hawkeye.core.service.rollback.plan.ChunkPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.ContainerSwap;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.SignPatch;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import io.papermc.paper.math.Position;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** What a player's client is sent for a preview, tick by tick. The world holds glass wherever a plan has a block. */
public class RollbackPreviewsTest {

    private static final int PER_TICK = 100;
    /** Blocks of one chunk: x 0 to 15, z 0 to 15, and two layers. */
    private static final int CHUNK = 512;

    private ServerMock server;
    private World world;
    private Client alex;
    private RollbackPreviews previews;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        TestHawkeyePlugin plugin = TestPlugins.load();
        TestPlugins.writeConfig(plugin, "rollback:\n  blocks-per-tick: " + PER_TICK + "\n");
        TestPlugins.reload();
        world = server.addSimpleWorld("world");
        alex = new Client(server);
        server.addPlayer(alex);
        alex.teleport(new Location(world, 0.5, 64, 0.5));
        previews = TestPlugins.bean(RollbackPreviews.class);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void sendingAndTakingBackAreSpreadOverTicksAndCancellingHalfwayTakesBackOnlyWhatWasSent() {
        ChunkPlan near = chunk(0, Material.STONE);
        ChunkPlan next = chunk(-1, Material.STONE);
        show(near, next);
        assertEquals(2 * CHUNK, sendAll());
        assertEquals(Map.of(Material.STONE, 2 * CHUNK), alex.sees());

        assertTrue(previews.cancel(alex.getUniqueId()));
        assertEquals(2 * CHUNK, sendAll());
        assertEquals(Map.of(Material.GLASS, 2 * CHUNK), alex.sees());

        show(near, next);
        tick();
        tick();
        assertEquals(1, previews.expireDue(Long.MAX_VALUE));
        assertEquals(2 * PER_TICK, sendAll(), "the rest is not sent any more, and what was sent is taken back once");
        assertEquals(Map.of(Material.GLASS, 2 * CHUNK), alex.sees());
    }

    @Test
    public void aPreviewThatReplacesAnotherIsSeenWhole() {
        show(chunk(0, Material.STONE), chunk(1, Material.STONE));
        sendAll();
        // One chunk is in both, the others in only one of them.
        show(chunk(1, Material.DIRT), chunk(2, Material.DIRT));
        assertEquals(3 * CHUNK, sendAll());
        assertEquals(Map.of(Material.DIRT, 2 * CHUNK, Material.GLASS, CHUNK), alex.sees());

        // Replaced while it is still being sent, and then cancelled while the one after it is.
        show(chunk(0, Material.STONE));
        tick();
        show(chunk(1, Material.STONE), chunk(2, Material.STONE));
        tick();
        assertTrue(previews.cancel(alex.getUniqueId()));
        sendAll();
        assertEquals(Map.of(Material.GLASS, 3 * CHUNK), alex.sees());
    }

    @Test
    public void takingAPreviewStopsSendingUntilItIsPutBackOrTakenBack() {
        show(chunk(0, Material.STONE));
        tick();
        RollbackPreviews.Preview preview = previews.take(alex.getUniqueId()).orElseThrow();
        assertEquals(0, sendAll());
        assertFalse(previews.has(alex.getUniqueId()));

        assertTrue(previews.putBack(preview));
        assertEquals(CHUNK - PER_TICK, sendAll());
        assertEquals(Map.of(Material.STONE, CHUNK), alex.sees());

        previews.take(alex.getUniqueId()).orElseThrow();
        show(chunk(0, Material.DIRT));
        sendAll();
        assertFalse(previews.putBack(preview), "there is a newer one");
        previews.revert(preview);
        assertEquals(0, sendAll());
        assertEquals(Map.of(Material.DIRT, CHUNK), alex.sees());

        RollbackPreviews.Preview newer = previews.take(alex.getUniqueId()).orElseThrow();
        previews.revert(newer);
        assertEquals(CHUNK, sendAll());
        assertEquals(Map.of(Material.GLASS, CHUNK), alex.sees());
    }

    @Test
    public void nothingIsSentForChunksThatAreNotLoadedOrAfterThePlayerLeft() {
        ChunkPlan near = chunk(0, Material.STONE);
        ChunkPlan leaves = chunk(1, Material.STONE);
        ChunkPlan far = chunk(2, Material.STONE);
        world.unloadChunk(2, 0);
        show(near, leaves, far);
        assertEquals(2 * CHUNK, sendAll());

        world.unloadChunk(1, 0);
        previews.cancel(alex.getUniqueId());
        assertEquals(CHUNK, sendAll());

        show(near);
        tick();
        alex.disconnect();
        assertEquals(0, sendAll());

        // Back under the same id while a plan of before is still being made.
        Client gone = alex;
        alex = new Client(server);
        server.addPlayer(alex);
        alex.teleport(new Location(world, 0.5, 64, 0.5));
        show(near);
        show(gone, near);
        assertEquals(CHUNK, sendAll());
        assertEquals(0, gone.takeReceived());
        assertTrue(previews.cancel(alex.getUniqueId()));
    }

    @Test
    public void aTickLooksAtALimitedNumberOfChangesThatSendNothing() {
        PlannedChange text = new PlannedChange.SetSignText(BlockPositions.pack(0, 64, 0), SignPatch.NONE, List.of(1L));
        PlannedChange unknown = new PlannedChange.SetBlock(BlockPositions.pack(0, 64, 0), "minecraft:no_such_block",
                new byte[0], SignPatch.NONE, ContainerSwap.NONE, true, List.of(1L));
        List<PlannedChange> changes = new ArrayList<>(Collections.nCopies(5 * PER_TICK, unknown));
        changes.addAll(Collections.nCopies(50 * PER_TICK, text));
        changes.addAll(chunk(0, Material.STONE).changes());

        show(new ChunkPlan("world", 0, 0, changes));
        for (int tick = 0; tick < 10; tick++) {
            assertEquals(0, tick());
        }
        assertEquals(CHUNK, sendAll());
    }

    @Test
    public void realBlocksAreReadWhereTheChunkIsOwnedAndDoNotHideAPreviewThatCameMeanwhile() {
        Regions regions = new Regions();
        previews = new RollbackPreviews(regions, TestPlugins.bean(WorldWriter.class),
                TestPlugins.bean(HawkeyeExecutors.class), TestPlugins.bean(HawkeyeConfigProvider.class),
                Clock.systemUTC());
        ChunkPlan plan = chunk(0, Material.STONE);
        ChunkPlan other = chunk(1, Material.STONE);
        show(plan, other);
        regions.runPlayer(11);
        assertEquals(2 * CHUNK, alex.takeReceived());
        assertEquals(Map.of(Material.STONE, 2 * CHUNK), alex.sees());

        previews.cancel(alex.getUniqueId());
        regions.runPlayer(1);
        assertEquals(0, alex.received, "the player's thread does not read the chunk");
        assertEquals(1, regions.chunk.size());
        regions.runChunk();
        // The real blocks of the first positions are on their way when a new preview shows its own there.
        show(plan);
        Runnable sendReal = regions.player.remove();
        regions.runPlayer(1);
        assertEquals(PER_TICK / 2, alex.takeReceived(), "room is left for the blocks on their way");
        regions.runPlayer(10);
        assertEquals(CHUNK - PER_TICK / 2, alex.takeReceived());
        sendReal.run();
        assertEquals(0, alex.takeReceived());
        regions.runAll();
        assertEquals(Map.of(Material.STONE, CHUNK, Material.GLASS, CHUNK), alex.sees());

        // Real blocks are on their way, late, when another preview is applied that changes some of them.
        alex.takeReceived();
        show(other);
        RollbackPreviews.Preview applied = previews.take(alex.getUniqueId()).orElseThrow();
        regions.runAll();
        assertEquals(0, alex.takeReceived(), "nothing is read while blocks change");
        previews.putBack(applied);
        regions.runPlayer(6);
        regions.runChunk();
        previews.take(alex.getUniqueId()).orElseThrow();
        plan.changes().forEach(change -> world.getBlockAt(change.x(), change.y(), change.z()).setType(Material.SAND));
        alex.takeReceived();
        regions.runAll();
        assertEquals(0, alex.takeReceived(), "what was read before the change is not sent");
        previews.applied(applied);
        regions.runAll();
        assertEquals(Map.of(Material.STONE, CHUNK, Material.SAND, CHUNK), alex.sees());
    }

    @Test
    public void whatCouldNotBeSentIsTriedAgainAFewTimesAndKeepsNothingElseFromBeingSent() {
        ChunkPlan[] plan = {chunk(0, Material.STONE), chunk(1, Material.STONE), chunk(2, Material.STONE)};
        show(plan);
        tick();
        alex.broken = chunkX -> true;
        tick();
        alex.broken = chunkX -> false;
        sendAll();
        assertEquals(Map.of(Material.STONE, 3 * CHUNK), alex.sees());

        // One chunk never gets through: the others do, and it is given up in the end.
        alex.broken = chunkX -> chunkX == 0;
        previews.cancel(alex.getUniqueId());
        assertEquals(2 * CHUNK, sendAll());
        assertEquals(Map.of(Material.STONE, CHUNK, Material.GLASS, 2 * CHUNK), alex.sees());
        alex.attempts = 0;
        sendAll();
        assertEquals(0, alex.attempts);

        // Nothing gets through: the preview stays, to be applied or cancelled.
        alex.broken = chunkX -> true;
        show(plan);
        sendAll();
        sendAll();
        assertEquals(3, alex.attempts);
        assertTrue(previews.has(alex.getUniqueId()));
        alex.broken = chunkX -> false;
        previews.cancel(alex.getUniqueId());
        assertEquals(PER_TICK, sendAll(), "only what may have arrived is taken back");

        // Nor does a chunk that never gets its real blocks back keep the last planned ones of a new preview away.
        show(chunk(0, Material.STONE));
        sendAll();
        alex.broken = chunkX -> chunkX == 0;
        show(chunk(1, Material.DIRT));
        sendAll();
        sendAll();
        assertEquals(CHUNK, alex.sees().get(Material.DIRT));
    }

    @Test
    public void aReplacementThatDoesNotGetThroughHidesNoBlockOfThePreviewBefore() {
        show(chunk(0, Material.STONE));
        sendAll();
        alex.refused = Material.DIRT;
        show(chunk(0, Material.DIRT));
        sendAll();
        assertEquals(Map.of(Material.GLASS, CHUNK), alex.sees(), "given up, and what was there before is taken back");
        // Applied by someone else in between, so nothing changes in the world any more.
        previews.applied(previews.take(alex.getUniqueId()).orElseThrow());
        sendAll();
        assertEquals(Map.of(Material.GLASS, CHUNK), alex.sees());

        alex.refused = null;
        show(chunk(0, Material.STONE));
        sendAll();
        alex.refused = Material.DIRT;
        show(chunk(0, Material.DIRT));
        tick();
        tick();
        alex.refused = null;
        assertEquals(CHUNK, sendAll(), "no real block in between");
        assertEquals(Map.of(Material.DIRT, CHUNK), alex.sees());
    }

    @Test
    public void realBlocksOfAnotherRegionThatCouldNotBeReadOrSentAreReadAgain() {
        Regions regions = new Regions();
        previews = new RollbackPreviews(regions, TestPlugins.bean(WorldWriter.class),
                TestPlugins.bean(HawkeyeExecutors.class), TestPlugins.bean(HawkeyeConfigProvider.class),
                Clock.systemUTC());
        show(chunk(0, Material.STONE), chunk(1, Material.STONE));
        regions.runAll();
        previews.cancel(alex.getUniqueId());
        regions.runPlayer(1);
        regions.runChunk();
        alex.broken = chunkX -> true;
        regions.runPlayer(1);
        alex.broken = chunkX -> false;
        regions.failing = 1;
        regions.runAll();
        assertEquals(Map.of(Material.GLASS, 2 * CHUNK), alex.sees());

        // A new preview fails to cover blocks whose real ones are on their way: those have to arrive.
        show(chunk(0, Material.STONE));
        regions.runAll();
        previews.cancel(alex.getUniqueId());
        regions.runPlayer(1);
        regions.runChunk();
        Runnable sendReal = regions.player.remove();
        alex.refused = Material.DIRT;
        show(chunk(0, Material.DIRT));
        regions.runPlayer(1);
        sendReal.run();
        regions.runAll();
        assertNull(alex.sees().get(Material.STONE));
        alex.refused = null;
        previews.cancel(alex.getUniqueId());
        regions.runAll();
        assertEquals(Map.of(Material.GLASS, 2 * CHUNK), alex.sees());

        show(chunk(0, Material.STONE));
        regions.runAll();
        previews.cancel(alex.getUniqueId());
        regions.failing = Integer.MAX_VALUE;
        regions.runAll();
        assertEquals(3, Integer.MAX_VALUE - regions.failing, "it is given up in the end");
    }

    private void show(@NotNull ChunkPlan... chunks) {
        show(alex, chunks);
    }

    private void show(@NotNull Client player, @NotNull ChunkPlan... chunks) {
        RollbackRequest request = new RollbackRequest(RollbackMode.ROLLBACK, LookupQuery.at(new Area.World("world")),
                RollbackIssuer.of(player), true, RollbackListener.NONE);
        previews.show(request, new RollbackPlan(RollbackMode.ROLLBACK, List.of(chunks)), player, 5);
    }

    /** A plan for a loaded chunk that holds glass, with a change that is no block in between. */
    private @NotNull ChunkPlan chunk(int chunkX, @NotNull Material planned) {
        world.loadChunk(chunkX, 0);
        List<PlannedChange> changes = new ArrayList<>();
        IntStream.range(0, CHUNK).forEach(i -> {
            int x = (chunkX << 4) + i % 16;
            // Both sides of a section border.
            int y = 63 + i / 256;
            int z = i / 16 % 16;
            world.getBlockAt(x, y, z).setType(Material.GLASS);
            changes.add(new PlannedChange.SetBlock(BlockPositions.pack(x, y, z),
                    planned.createBlockData().getAsString(), new byte[0], SignPatch.NONE, ContainerSwap.NONE, true,
                    List.of((long) i)));
        });
        changes.add(1, new PlannedChange.SetSignText(BlockPositions.pack(chunkX << 4, 63, 0), SignPatch.NONE,
                List.of(9_999L)));
        return new ChunkPlan("world", chunkX, 0, changes);
    }

    /** Ticks until everything was sent, checks the limit of each tick and returns how many blocks it were. */
    private int sendAll() {
        int all = 0;
        for (int still = 0; still < 3; still++) {
            int sent = tick();
            if (sent > 0) {
                still = -1;
            }
            all += sent;
        }
        return all;
    }

    private int tick() {
        server.getScheduler().performOneTick();
        int sent = alex.takeReceived();
        assertTrue(sent <= PER_TICK, sent + " blocks in one tick");
        return sent;
    }

    /** A client that remembers the last block it was sent at each position. */
    private static final class Client extends PlayerMock {

        private final Map<Position, Material> blocks = new HashMap<>();
        private int received;
        private int attempts;
        /** Chunks whose blocks do not get through, as when a plugin that looks at packets fails. */
        private IntPredicate broken = chunkX -> false;
        /** Blocks that do not get through, at least not all of them. */
        private @Nullable Material refused;

        private Client(@NotNull ServerMock server) {
            super(server, "Alex", new UUID(0, 1));
        }

        @Override
        public void sendBlockChange(@NotNull Location location, @NotNull BlockData block) {
            receive(Position.block(location), block);
        }

        @Override
        public void sendMultiBlockChange(@NotNull Map<? extends Position, BlockData> changes) {
            attempts++;
            if (changes.keySet().stream().anyMatch(position -> broken.test(position.blockX() >> 4))) {
                throw new IllegalStateException("A packet listener failed");
            }
            boolean fails = changes.values().stream().anyMatch(block -> block.getMaterial() == refused);
            changes.entrySet().stream().limit(fails ? changes.size() / 2 : changes.size())
                    .forEach(change -> receive(change.getKey(), change.getValue()));
            if (fails) {
                throw new IllegalStateException("A packet listener failed halfway");
            }
        }

        private void receive(@NotNull Position position, @NotNull BlockData block) {
            blocks.put(position, block.getMaterial());
            received++;
        }

        private int takeReceived() {
            int taken = received;
            received = 0;
            return taken;
        }

        private @NotNull Map<Material, Integer> sees() {
            Map<Material, Integer> counts = new HashMap<>();
            blocks.values().forEach(material -> counts.merge(material, 1, Integer::sum));
            return counts;
        }
    }

    /** Threads as on Folia, with the player in another region than every chunk. Runs only what it is told to. */
    private static final class Regions implements ServerThreads {

        private final Queue<Runnable> chunk = new ArrayDeque<>();
        private final Queue<Runnable> player = new ArrayDeque<>();
        private boolean onChunk;
        /** How many of the next tasks for a chunk are refused. */
        private int failing;

        @Override
        public void runAtChunk(@NotNull World world, int chunkX, int chunkZ, @NotNull Runnable task) {
            if (failing > 0) {
                failing--;
                throw new IllegalStateException("The region takes no tasks");
            }
            chunk.add(task);
        }

        @Override
        public boolean ownsChunk(@NotNull World world, int chunkX, int chunkZ) {
            return onChunk;
        }

        @Override
        public void runFor(@NotNull CommandSender sender, @NotNull Runnable task) {
            player.add(task);
        }

        @Override
        public void runGlobal(@NotNull Runnable task) {
            throw new UnsupportedOperationException();
        }

        private void runChunk() {
            onChunk = true;
            chunk.remove().run();
            onChunk = false;
        }

        private void runPlayer(int tasks) {
            for (int task = 0; task < tasks; task++) {
                player.remove().run();
            }
        }

        private void runAll() {
            while (!chunk.isEmpty() || !player.isEmpty()) {
                if (chunk.isEmpty()) {
                    runPlayer(1);
                } else {
                    runChunk();
                }
            }
        }
    }
}
