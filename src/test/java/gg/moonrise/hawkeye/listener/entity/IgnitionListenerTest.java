package gg.moonrise.hawkeye.listener.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Creeper;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class IgnitionListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private PlayerMock alex;
    private Creeper creeper;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        World world = server.addSimpleWorld("world");
        alex = server.addPlayer("Alex");
        creeper = world.spawn(new Location(world, 3.5, 64, 3.5), Creeper.class);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aCreeperLitWithAnIgniterInEitherHandCountsForThePlayerWhileExplosionsAreRecorded() {
        ignite(creeper, Material.FLINT_AND_STEEL, EquipmentSlot.HAND);
        assertEquals("Alex", Actors.of(creeper).name());

        Creeper offHand = spawnCreeper(13.5);
        ignite(offHand, Material.FIRE_CHARGE, EquipmentSlot.OFF_HAND);
        assertEquals(Actors.of(alex), Actors.taggedCause(offHand).orElseThrow(), "a fire charge in the off hand");

        Creeper poked = spawnCreeper(23.5);
        ignite(poked, Material.STICK, EquipmentSlot.HAND);
        assertEquals("#creeper", Actors.of(poked).name(), "any other item leaves the creeper its own cause");

        TestPlugins.writeConfig(plugin, "logging:\n  explosions: false\n");
        TestPlugins.reload();
        Creeper untagged = spawnCreeper(33.5);
        ignite(untagged, Material.FLINT_AND_STEEL, EquipmentSlot.HAND);
        assertTrue(Actors.taggedCause(untagged).isEmpty(), "explosions off tags nothing");
    }

    private Creeper spawnCreeper(double x) {
        return creeper.getWorld().spawn(new Location(creeper.getWorld(), x, 64, 3.5), Creeper.class);
    }

    private void ignite(Creeper target, Material item, EquipmentSlot hand) {
        alex.getInventory().setItem(hand, new ItemStack(item));
        server.getPluginManager().callEvent(new PlayerInteractEntityEvent(alex, target, hand));
    }
}
