package gg.moonrise.hawkeye.listener.container;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.DecoratedPot;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class BlockItemListenerTest {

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
    public void anItemPutIntoABlockIsADepositNextTickComparedOnceForBothHandsAndNothingElseIsRecorded() {
        Block block = block(4, Material.DECORATED_POT);
        DecoratedPot pot = (DecoratedPot) block.getState();
        rightClick(block, EquipmentSlot.HAND);
        pot.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 1));
        assertTrue(Recorded.events(Action.CONTAINER_DEPOSIT).isEmpty());
        server.getScheduler().performOneTick();
        StoredEvent deposit = Recorded.onlyAt(4, Action.CONTAINER_DEPOSIT);
        assertEquals("Alex", deposit.actor().name());
        assertEquals("minecraft:diamond", deposit.subject());
        assertEquals(1, deposit.amount());
        assertEquals(64, deposit.y());
        assertEquals(0, TestPlugins.bean(BlockItemListener.class).pending());

        Block twice = block(14, Material.DECORATED_POT);
        rightClick(twice, EquipmentSlot.HAND);
        rightClick(twice, EquipmentSlot.OFF_HAND);
        ((DecoratedPot) twice.getState()).getInventory().setItem(0, new ItemStack(Material.EMERALD, 1));
        server.getScheduler().performOneTick();
        assertEquals(1, Recorded.onlyAt(14, Action.CONTAINER_DEPOSIT).amount(), "both hands in one tick");

        Block deniedPot = block(24, Material.DECORATED_POT);
        PlayerInteractEvent denied = interact(deniedPot, EquipmentSlot.HAND);
        denied.setUseInteractedBlock(Event.Result.DENY);
        server.getPluginManager().callEvent(denied);
        ((DecoratedPot) deniedPot.getState()).getInventory().setItem(0, new ItemStack(Material.EMERALD, 1));
        server.getScheduler().performOneTick();
        rightClick(block(25, Material.CHISELED_BOOKSHELF), EquipmentSlot.HAND);
        rightClick(block(26, Material.CHEST), EquipmentSlot.HAND);
        server.getScheduler().performOneTick();
        assertEquals(2, Recorded.events(Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW).size(),
                "a denied use, a click that changes nothing and other blocks record nothing");
        assertEquals(0, TestPlugins.bean(BlockItemListener.class).pending());

        TestPlugins.writeConfig(plugin, "logging:\n  containers: false\n");
        TestPlugins.reload();
        rightClick(block(34, Material.DECORATED_POT), EquipmentSlot.HAND);
        assertEquals(0, TestPlugins.bean(BlockItemListener.class).pending(), "containers off schedules nothing");
    }

    private Block block(int x, Material material) {
        Block block = world.getBlockAt(x, 64, 0);
        block.setType(material);
        return block;
    }

    private void rightClick(Block block, EquipmentSlot hand) {
        server.getPluginManager().callEvent(interact(block, hand));
    }

    private PlayerInteractEvent interact(Block block, EquipmentSlot hand) {
        return new PlayerInteractEvent(player, org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, block,
                BlockFace.NORTH, hand);
    }
}
