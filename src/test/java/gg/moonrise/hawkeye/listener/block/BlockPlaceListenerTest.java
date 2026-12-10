package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.CauseTracker;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.type.Bed;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class BlockPlaceListenerTest {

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
    public void aPlaceIsRecordedWithWhatItReplacedOncePerBlockAndRemembersItsPlayerEvenWhenSwitchedOff() {
        Block block = world.getBlockAt(1, 70, 1);
        block.setType(Material.SHORT_GRASS);
        BlockState replaced = block.getState();
        block.setType(Material.OAK_PLANKS);
        server.getPluginManager().callEvent(new BlockPlaceEvent(block, replaced, block.getRelative(BlockFace.DOWN),
                new ItemStack(Material.OAK_PLANKS), player, true, EquipmentSlot.HAND));
        StoredEvent event = Recorded.only(Action.BLOCK_PLACE);
        assertEquals("Alex", event.actor().name());
        assertEquals("minecraft:oak_planks", event.subject());
        assertEquals("minecraft:short_grass", event.secondary());
        assertEquals(70, event.y());

        Block foot = world.getBlockAt(10, 64, 0);
        Block head = world.getBlockAt(11, 64, 0);
        List<BlockState> replacedBed = List.of(foot.getState(), head.getState());
        foot.setBlockData(bed(Bed.Part.FOOT));
        head.setBlockData(bed(Bed.Part.HEAD));
        server.getPluginManager().callEvent(new BlockMultiPlaceEvent(replacedBed, foot.getRelative(BlockFace.DOWN),
                new ItemStack(Material.RED_BED), player, true, EquipmentSlot.HAND));
        StoredEvent footPlace = Recorded.onlyAt(10, Action.BLOCK_PLACE);
        StoredEvent headPlace = Recorded.onlyAt(11, Action.BLOCK_PLACE);
        assertEquals(bed(Bed.Part.FOOT).getAsString(), footPlace.subject());
        assertEquals(bed(Bed.Part.HEAD).getAsString(), headPlace.subject());
        assertEquals("minecraft:air", footPlace.secondary());
        assertEquals("minecraft:air", headPlace.secondary());

        Block refused = world.getBlockAt(20, 64, 0);
        BlockState before = refused.getState();
        refused.setType(Material.STONE);
        server.getPluginManager().callEvent(new BlockPlaceEvent(refused, before, refused.getRelative(BlockFace.DOWN),
                new ItemStack(Material.STONE), player, false, EquipmentSlot.HAND));
        assertTrue(Recorded.at(20, Action.BLOCK_PLACE).isEmpty(), "a place that cannot build");

        Block sponge = world.getBlockAt(30, 64, 0);
        BlockState air = sponge.getState();
        sponge.setType(Material.SPONGE);
        place(sponge, air, Material.SPONGE);
        Block tnt = world.getBlockAt(32, 64, 0);
        BlockState beforeTnt = tnt.getState();
        tnt.setType(Material.TNT);
        place(tnt, beforeTnt, Material.TNT);
        CauseTracker causes = TestPlugins.bean(CauseTracker.class);
        assertEquals("Alex", causes.recentCause(sponge).orElseThrow().name());
        assertTrue(causes.takeTnt(sponge).isEmpty());
        assertEquals("Alex", causes.takeTnt(tnt).orElseThrow().name());
        assertTrue(causes.takeTnt(tnt).isEmpty(), "taking forgets");

        TestPlugins.writeConfig(plugin, "logging:\n  block-place: false\n");
        TestPlugins.reload();
        Block unrecorded = world.getBlockAt(40, 64, 0);
        BlockState beforeOff = unrecorded.getState();
        unrecorded.setType(Material.TNT);
        place(unrecorded, beforeOff, Material.TNT);
        assertTrue(Recorded.at(40, Action.BLOCK_PLACE).isEmpty());
        assertEquals("Alex", causes.takeTnt(unrecorded).orElseThrow().name(), "remembered with places off");
    }

    private void place(Block block, BlockState replaced, Material item) {
        server.getPluginManager().callEvent(new BlockPlaceEvent(block, replaced, block.getRelative(BlockFace.DOWN),
                new ItemStack(item), player, true, EquipmentSlot.HAND));
    }

    private static Bed bed(Bed.Part part) {
        Bed bed = (Bed) Material.RED_BED.createBlockData();
        bed.setFacing(BlockFace.EAST);
        bed.setPart(part);
        return bed;
    }
}
