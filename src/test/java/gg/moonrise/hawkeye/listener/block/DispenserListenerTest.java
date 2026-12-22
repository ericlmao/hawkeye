package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.CauseTracker;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.data.Directional;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

public class DispenserListenerTest {

    private ServerMock server;
    private World world;
    private Block dispenser;
    private Block front;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        TestPlugins.load();
        world = server.addSimpleWorld("world");
        dispenser = world.getBlockAt(0, 64, 0);
        Directional facing = (Directional) Material.DISPENSER.createBlockData();
        facing.setFacing(BlockFace.EAST);
        dispenser.setBlockData(facing);
        front = world.getBlockAt(1, 64, 0);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aDispensedBucketIsThePlaceOfTheDispenserOnceAndNothingElseOrADropperIsRecorded() {
        dispense(dispenser, Material.WATER_BUCKET);
        front.setType(Material.WATER);
        server.getScheduler().performOneTick();
        StoredEvent event = Recorded.onlyAt(1, Action.BLOCK_PLACE);
        assertEquals("#dispenser", event.actor().name());
        assertEquals("minecraft:air", event.secondary());
        assertEquals("#dispenser", TestPlugins.bean(CauseTracker.class).fluidCause(front).orElseThrow().name());

        Block second = facingEast(10, 64, Material.DISPENSER);
        Block ahead = world.getBlockAt(11, 64, 0);
        dispense(second, Material.ARROW);
        server.getScheduler().performOneTick();
        dispense(second, Material.FLINT_AND_STEEL);
        server.getPluginManager().callEvent(new BlockIgniteEvent(ahead, BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL,
                second));
        ahead.setType(Material.FIRE);
        server.getScheduler().performOneTick();
        StoredEvent fire = Recorded.onlyAt(11, Action.BLOCK_PLACE);
        assertEquals("#dispenser", fire.actor().name(), "the fire listener's own record");

        Block dropper = facingEast(20, 70, Material.DROPPER);
        dispense(dropper, Material.WATER_BUCKET);
        dropper.getRelative(BlockFace.EAST).setType(Material.WATER);
        server.getScheduler().performOneTick();
        assertTrue(Recorded.at(21).isEmpty(), "a dropper is skipped");
        assertTrue(Recorded.events(Action.BLOCK_BREAK, Action.BLOCK_CHANGE).isEmpty());
    }

    @Test
    public void aDispensedShulkerBoxIsRecordedWithItsItems() {
        dispense(dispenser, Material.SHULKER_BOX);
        front.setType(Material.SHULKER_BOX);
        ((Container) front.getState()).getInventory().setItem(3, new ItemStack(Material.DIAMOND, 2));
        server.getScheduler().performOneTick();

        Payload.Inventory held = assertInstanceOf(Payload.Inventory.class,
                Recorded.onlyAt(1, Action.BLOCK_PLACE).payload().orElseThrow());
        assertEquals(List.of(3), held.slots().stream().map(Payload.Slot::index).toList());
    }

    private Block facingEast(int x, int y, Material material) {
        Block block = world.getBlockAt(x, y, 0);
        Directional facing = (Directional) material.createBlockData();
        facing.setFacing(BlockFace.EAST);
        block.setBlockData(facing);
        return block;
    }

    private void dispense(Block from, Material item) {
        server.getPluginManager().callEvent(new BlockDispenseEvent(from, new ItemStack(item), new Vector()));
    }
}
