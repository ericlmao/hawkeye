package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SpongeAbsorbEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.block.state.BlockStateMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class FluidListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private PlayerMock player;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        world = server.addSimpleWorld("world");
        player = server.addPlayer("Alex");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aFlowIsAPlaceOfFlowingFluidByTheFluidOrThePlayerWhoPouredItWhileLiquidTrackingIsOn() {
        Block source = block(0, Material.WATER);
        Block torch = block(1, Material.TORCH);
        server.getPluginManager().callEvent(new BlockFromToEvent(source, torch));
        StoredEvent event = Recorded.onlyAt(1, Action.BLOCK_PLACE);
        assertEquals("#water", event.actor().name());
        assertEquals(level(Material.WATER, 1), event.subject(), "a flow never records a source");
        assertEquals("minecraft:torch", event.secondary());

        server.getPluginManager().callEvent(new BlockFromToEvent(block(10, Material.WATER), block(11, Material.WATER)));
        server.getPluginManager().callEvent(new BlockFromToEvent(block(12, Material.STONE), block(13, Material.AIR)));
        assertTrue(Recorded.at(11, Action.BLOCK_PLACE).isEmpty(), "within the same fluid");
        assertTrue(Recorded.at(13, Action.BLOCK_PLACE).isEmpty(), "of a block without fluid");

        Block falling = block(14, Material.WATER);
        server.getPluginManager().callEvent(new BlockFromToEvent(falling, falling.getRelative(BlockFace.DOWN)));
        StoredEvent down = Recorded.onlyAt(14, Action.BLOCK_PLACE);
        assertEquals(63, down.y());
        assertEquals(level(Material.WATER, 8), down.subject(), "a flow down is falling water");
        server.getPluginManager().callEvent(new BlockFromToEvent(block(15, Material.LAVA), block(16, Material.AIR)));
        StoredEvent lava = Recorded.onlyAt(16, Action.BLOCK_PLACE);
        assertEquals("#lava", lava.actor().name());
        assertEquals(level(Material.LAVA, 2), lava.subject(), "lava drops two levels outside the nether");

        Block lavaAbove = block(17, Material.LAVA);
        lavaAbove.getRelative(BlockFace.DOWN).setType(Material.WATER);
        server.getPluginManager().callEvent(new BlockFromToEvent(lavaAbove, lavaAbove.getRelative(BlockFace.DOWN)));
        assertTrue(Recorded.at(17, Action.BLOCK_PLACE).isEmpty(), "lava onto water only forms stone");
        Block slab = block(18, Material.OAK_SLAB);
        server.getPluginManager().callEvent(new BlockFromToEvent(block(19, Material.WATER), slab));
        assertTrue(Recorded.at(18, Action.BLOCK_PLACE).isEmpty(), "the slab stays");
        StoredEvent wet = Recorded.onlyAt(18, Action.BLOCK_CHANGE);
        assertEquals(slab.getBlockData().getAsString(), wet.secondary());
        assertTrue(wet.subject().contains("waterlogged=true"), wet.subject());

        Block poured = pour(20, Material.WATER_BUCKET, Material.WATER);
        Block first = block(21, Material.AIR);
        server.getPluginManager().callEvent(new BlockFromToEvent(poured, first));
        first.setBlockData(Material.WATER.createBlockData());
        server.getPluginManager().callEvent(new BlockFromToEvent(first, block(22, Material.AIR)));
        assertEquals("Alex", Recorded.onlyAt(21, Action.BLOCK_PLACE).actor().name());
        assertEquals("Alex", Recorded.onlyAt(22, Action.BLOCK_PLACE).actor().name(), "passed on");

        TestPlugins.writeConfig(plugin, "logging:\n  liquid-tracking: false\n");
        TestPlugins.reload();
        Block untracked = pour(40, Material.WATER_BUCKET, Material.WATER);
        server.getPluginManager().callEvent(new BlockFromToEvent(untracked, block(41, Material.AIR)));
        assertEquals("#water", Recorded.onlyAt(41, Action.BLOCK_PLACE).actor().name());
    }

    @Test
    public void aFluidFormIsAChangeByTheOtherFluidOrThePlayerWhoPouredItAndNotNatural() {
        Block lava = block(0, Material.LAVA);
        BlockData before = lava.getBlockData();
        server.getPluginManager().callEvent(new BlockFormEvent(lava, new BlockStateMock(Material.OBSIDIAN)));
        StoredEvent obsidian = Recorded.onlyAt(0, Action.BLOCK_CHANGE);
        assertEquals("#water", obsidian.actor().name());
        assertEquals("minecraft:obsidian", obsidian.subject());
        assertEquals(before.getAsString(), obsidian.secondary());

        server.getPluginManager().callEvent(new BlockFormEvent(block(10, Material.WATER),
                new BlockStateMock(Material.STONE)));
        assertEquals("#lava", Recorded.onlyAt(10, Action.BLOCK_CHANGE).actor().name());

        Block basaltLava = block(20, Material.LAVA);
        BlockData basaltBefore = basaltLava.getBlockData();
        server.getPluginManager().callEvent(new BlockFormEvent(basaltLava, new BlockStateMock(Material.BASALT)));
        StoredEvent basalt = Recorded.onlyAt(20, Action.BLOCK_CHANGE);
        assertEquals("#lava", basalt.actor().name());
        assertEquals("minecraft:basalt[axis=y]", basalt.subject());
        assertEquals(basaltBefore.getAsString(), basalt.secondary());
        assertTrue(Recorded.events(Action.BLOCK_PLACE).isEmpty(), "the natural listener leaves fluid forms alone");

        Block pouredLava = pour(30, Material.LAVA_BUCKET, Material.LAVA);
        server.getPluginManager().callEvent(new BlockFormEvent(pouredLava, new BlockStateMock(Material.BASALT)));
        assertEquals("Alex", Recorded.onlyAt(30, Action.BLOCK_CHANGE).actor().name());

        pour(41, Material.WATER_BUCKET, Material.WATER);
        server.getPluginManager().callEvent(new BlockFormEvent(block(40, Material.LAVA),
                new BlockStateMock(Material.OBSIDIAN)));
        assertEquals("Alex", Recorded.onlyAt(40, Action.BLOCK_CHANGE).actor().name(), "poured on a touching block");

        Block water = pour(50, Material.WATER_BUCKET, Material.WATER);
        Block above = water.getRelative(BlockFace.UP);
        server.getPluginManager().callEvent(new PlayerBucketEmptyEvent(server.addPlayer("Steve"), above, water,
                BlockFace.UP, Material.LAVA_BUCKET, new ItemStack(Material.LAVA_BUCKET), EquipmentSlot.HAND));
        above.setType(Material.LAVA);
        server.getPluginManager().callEvent(new BlockFromToEvent(above, water));
        server.getPluginManager().callEvent(new BlockFormEvent(water, new BlockStateMock(Material.STONE)));
        assertEquals("Steve", Recorded.onlyAt(50, Action.BLOCK_CHANGE).actor().name(), "lava poured onto water");
    }

    @Test
    public void aPlacedSpongeSoaksUpWaterForItsPlayerAndAnyOtherForItself() {
        Block sponge = block(0, Material.AIR);
        BlockState replaced = sponge.getState();
        sponge.setType(Material.SPONGE);
        server.getPluginManager().callEvent(new BlockPlaceEvent(sponge, replaced, sponge.getRelative(BlockFace.DOWN),
                new ItemStack(Material.SPONGE), player, true, EquipmentSlot.HAND));
        Block water = block(1, Material.WATER);
        String waterState = water.getBlockData().getAsString();
        Block stairs = world.getBlockAt(2, 64, 0);
        Stairs wet = (Stairs) Material.OAK_STAIRS.createBlockData();
        wet.setWaterlogged(true);
        stairs.setBlockData(wet);
        absorb(sponge, water, stairs);

        StoredEvent broken = Recorded.onlyAt(1, Action.BLOCK_BREAK);
        assertEquals("Alex", broken.actor().name());
        assertEquals(waterState, broken.subject());
        assertEquals(EventRecorder.AIR, broken.secondary());
        StoredEvent drained = Recorded.only(Action.BLOCK_CHANGE);
        assertEquals("Alex", drained.actor().name());
        assertEquals(wet.getAsString(), drained.secondary());
        assertTrue(drained.subject().contains("waterlogged=false"), drained.subject());

        absorb(block(10, Material.SPONGE), block(11, Material.WATER));
        assertEquals("#sponge", Recorded.onlyAt(11, Action.BLOCK_BREAK).actor().name());
    }

    private Block pour(int x, Material bucket, Material fluid) {
        Block poured = block(x, Material.AIR);
        server.getPluginManager().callEvent(new PlayerBucketEmptyEvent(player, poured,
                poured.getRelative(BlockFace.DOWN), BlockFace.UP, bucket, new ItemStack(bucket), EquipmentSlot.HAND));
        poured.setType(fluid);
        return poured;
    }

    private void absorb(Block sponge, Block... wet) {
        List<BlockState> drained = new ArrayList<>();
        for (Block block : wet) {
            BlockState state = block.getState();
            if (block.getBlockData() instanceof Stairs stairs) {
                Stairs dry = (Stairs) stairs.clone();
                dry.setWaterlogged(false);
                state.setBlockData(dry);
            } else {
                state.setType(Material.AIR);
            }
            drained.add(state);
        }
        server.getPluginManager().callEvent(new SpongeAbsorbEvent(sponge, drained));
    }

    private Block block(int x, Material material) {
        Block block = world.getBlockAt(x, 64, 0);
        block.setType(material);
        return block;
    }

    private static String level(Material fluid, int level) {
        Levelled state = (Levelled) fluid.createBlockData();
        state.setLevel(level);
        return state.getAsString();
    }
}
