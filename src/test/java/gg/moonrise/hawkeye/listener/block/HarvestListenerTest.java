package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import io.papermc.paper.event.block.PlayerShearBlockEvent;
import io.papermc.paper.event.player.PlayerFlowerPotManipulateEvent;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.event.player.PlayerHarvestBlockEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class HarvestListenerTest {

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
    public void harvestingShearingAndPottingAreAChangeByThePlayerNextTickButCaveVinesAndNoChangeAreNot() {
        Block bush = world.getBlockAt(0, 64, 0);
        bush.setBlockData(berries(3));
        server.getPluginManager().callEvent(new PlayerHarvestBlockEvent(player, bush, EquipmentSlot.HAND,
                List.of(new ItemStack(Material.SWEET_BERRIES, 2))));
        assertTrue(Recorded.events(Action.BLOCK_CHANGE).isEmpty(), "nothing is known before the tick");
        bush.setBlockData(berries(1));
        server.getScheduler().performOneTick();
        StoredEvent event = Recorded.onlyAt(0, Action.BLOCK_CHANGE);
        assertEquals("Alex", event.actor().name());
        assertEquals(berries(1).getAsString(), event.subject());
        assertEquals(berries(3).getAsString(), event.secondary());

        Block vines = world.getBlockAt(10, 64, 0);
        vines.setType(Material.CAVE_VINES);
        server.getPluginManager().callEvent(new PlayerHarvestBlockEvent(player, vines, EquipmentSlot.HAND, List.of()));
        vines.setType(Material.CAVE_VINES_PLANT);
        Block unchanged = world.getBlockAt(11, 64, 0);
        unchanged.setBlockData(berries(1));
        server.getPluginManager().callEvent(new PlayerHarvestBlockEvent(player, unchanged, EquipmentSlot.HAND,
                List.of()));
        server.getScheduler().performOneTick();
        assertTrue(Recorded.at(10, Action.BLOCK_CHANGE).isEmpty(), "cave vines are the entity listener's");
        assertTrue(Recorded.at(11, Action.BLOCK_CHANGE).isEmpty(), "nothing changed");

        Block pumpkin = world.getBlockAt(20, 64, 0);
        pumpkin.setType(Material.PUMPKIN);
        server.getPluginManager().callEvent(new PlayerShearBlockEvent(player, pumpkin, new ItemStack(Material.SHEARS),
                EquipmentSlot.HAND, List.of(new ItemStack(Material.PUMPKIN_SEEDS, 4))));
        pumpkin.setType(Material.CARVED_PUMPKIN);
        server.getScheduler().performOneTick();
        StoredEvent sheared = Recorded.onlyAt(20, Action.BLOCK_CHANGE);
        assertEquals("Alex", sheared.actor().name());
        assertEquals("minecraft:pumpkin", sheared.secondary());
        assertTrue(sheared.subject().startsWith("minecraft:carved_pumpkin"), sheared.subject());

        Block pot = world.getBlockAt(30, 64, 0);
        pot.setType(Material.FLOWER_POT);
        pot(pot, true);
        pot.setType(Material.POTTED_POPPY);
        server.getScheduler().performOneTick();
        StoredEvent potted = Recorded.onlyAt(30, Action.BLOCK_CHANGE);
        assertEquals("minecraft:potted_poppy", potted.subject());
        assertEquals("minecraft:flower_pot", potted.secondary());

        TestPlugins.writeConfig(plugin, "logging:\n  block-place: false\n");
        TestPlugins.reload();
        pot(pot, false);
        pot.setType(Material.FLOWER_POT);
        server.getScheduler().performOneTick();
        assertEquals(1, Recorded.at(30, Action.BLOCK_CHANGE).size(), "a flower pot follows the block-place switch");
    }

    private void pot(Block pot, boolean placing) {
        server.getPluginManager().callEvent(new PlayerFlowerPotManipulateEvent(player, pot,
                new ItemStack(Material.POPPY), placing));
    }

    private static Ageable berries(int age) {
        Ageable bush = (Ageable) Material.SWEET_BERRY_BUSH.createBlockData();
        bush.setAge(age);
        return bush;
    }
}
