package gg.moonrise.hawkeye.listener.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import io.papermc.paper.event.player.PlayerItemFrameChangeEvent.ItemFrameChangeAction;
import io.papermc.paper.event.player.PlayerItemFrameChangeEvent;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.ItemFrame;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class EntityContainerListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private PlayerMock alex;
    private ItemFrame frame;
    private ArmorStand stand;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        world = server.addSimpleWorld("world");
        alex = server.addPlayer("Alex");
        frame = world.spawn(new Location(world, 3.5, 64.5, 3.97), ItemFrame.class);
        stand = world.spawn(new Location(world, 6.5, 64, 6.5), ArmorStand.class);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void framesAndStandsTradeOneItemAtTheirBlockLikeTheServerDoesUnlessSwitchedOff() {
        call(new PlayerItemFrameChangeEvent(alex, frame, new ItemStack(Material.DIAMOND, 64),
                ItemFrameChangeAction.PLACE));
        StoredEvent put = Recorded.onlyAt(3, Action.CONTAINER_DEPOSIT);
        assertEquals("Alex", put.actor().name());
        assertEquals("minecraft:diamond", put.subject());
        assertEquals(1, put.amount());
        assertEquals(List.of(3, 64, 3), List.of(put.x(), put.y(), put.z()));

        ItemFrame other = world.spawn(new Location(world, 13.5, 64.5, 13.97), ItemFrame.class);
        call(new PlayerItemFrameChangeEvent(alex, other, new ItemStack(Material.MAP), ItemFrameChangeAction.ROTATE));
        call(new PlayerItemFrameChangeEvent(alex, other, new ItemStack(Material.MAP), ItemFrameChangeAction.REMOVE));
        StoredEvent taken = Recorded.onlyAt(13, Action.CONTAINER_WITHDRAW);
        assertEquals("minecraft:map", taken.subject());
        assertEquals(1, taken.amount());
        assertTrue(Recorded.at(13, Action.CONTAINER_DEPOSIT).isEmpty(), "rotating is nothing");

        manipulate(stand, new ItemStack(Material.DIAMOND_HELMET), new ItemStack(Material.IRON_HELMET));
        StoredEvent withdrawn = Recorded.onlyAt(6, Action.CONTAINER_WITHDRAW);
        assertEquals("minecraft:iron_helmet", withdrawn.subject());
        assertEquals(List.of(6, 64, 6), List.of(withdrawn.x(), withdrawn.y(), withdrawn.z()));
        StoredEvent deposited = Recorded.onlyAt(6, Action.CONTAINER_DEPOSIT);
        assertEquals("minecraft:diamond_helmet", deposited.subject());
        assertEquals("Alex", deposited.actor().name());

        ArmorStand partial = world.spawn(new Location(world, 16.5, 64, 6.5), ArmorStand.class);
        manipulate(partial, new ItemStack(Material.AIR), new ItemStack(Material.IRON_SWORD));
        manipulate(partial, new ItemStack(Material.DIAMOND, 5), new ItemStack(Material.AIR));
        assertEquals("minecraft:iron_sword", Recorded.onlyAt(16, Action.CONTAINER_WITHDRAW).subject(),
                "an empty hand only takes");
        StoredEvent one = Recorded.onlyAt(16, Action.CONTAINER_DEPOSIT);
        assertEquals("minecraft:diamond", one.subject());
        assertEquals(1, one.amount(), "an empty slot takes one of a stack");

        ArmorStand occupied = world.spawn(new Location(world, 26.5, 64, 6.5), ArmorStand.class);
        manipulate(occupied, new ItemStack(Material.DIAMOND, 5), new ItemStack(Material.STICK));
        assertTrue(Recorded.at(26, Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW).isEmpty(),
                "a stack is not swapped with an occupied slot");

        TestPlugins.writeConfig(plugin, "logging:\n  containers: false\n");
        TestPlugins.reload();
        call(new PlayerItemFrameChangeEvent(alex, frame, new ItemStack(Material.DIAMOND), ItemFrameChangeAction.PLACE));
        manipulate(stand, new ItemStack(Material.DIAMOND_HELMET), new ItemStack(Material.IRON_HELMET));
        assertEquals(6, Recorded.events(Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW).size(),
                "containers off records nothing");
    }

    private void manipulate(ArmorStand target, ItemStack playerItem, ItemStack standItem) {
        call(new PlayerArmorStandManipulateEvent(alex, target, playerItem, standItem, EquipmentSlot.HEAD,
                EquipmentSlot.HAND));
    }

    private void call(Event event) {
        server.getPluginManager().callEvent(event);
    }
}
