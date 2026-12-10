package gg.moonrise.hawkeye.listener.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Axolotl;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LeashHitch;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.Event;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class EntitySpawnListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private PlayerMock alex;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        world = server.addSimpleWorld("world");
        alex = server.addPlayer("Alex");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aHungOrPlacedEntityIsASpawnWithItsUuidButNotALeashKnotOrOneWithoutAPlayer() {
        ItemFrame frame = world.spawn(new Location(world, 2.5, 64.5, 2.97), ItemFrame.class);
        call(new HangingPlaceEvent(frame, alex, world.getBlockAt(2, 64, 3), BlockFace.NORTH, EquipmentSlot.HAND,
                new ItemStack(Material.ITEM_FRAME)));
        StoredEvent hung = Recorded.onlyAt(2, Action.ENTITY_SPAWN);
        assertEquals("Alex", hung.actor().name());
        assertEquals("minecraft:item_frame", hung.subject());
        assertEquals(new Payload.EntityRef(frame.getUniqueId()), hung.payload().orElseThrow());
        assertEquals(64, hung.y());
        assertEquals(2, hung.z());

        ArmorStand stand = world.spawn(new Location(world, 4.5, 64, 4.5), ArmorStand.class);
        call(new EntityPlaceEvent(stand, alex, world.getBlockAt(4, 63, 4), BlockFace.UP, EquipmentSlot.HAND));
        StoredEvent placed = Recorded.onlyAt(4, Action.ENTITY_SPAWN);
        assertEquals("Alex", placed.actor().name());
        assertEquals("minecraft:armor_stand", placed.subject());
        assertEquals(new Payload.EntityRef(stand.getUniqueId()), placed.payload().orElseThrow());

        LeashHitch knot = world.spawn(new Location(world, 1.5, 64.5, 1.5), LeashHitch.class);
        call(new HangingPlaceEvent(knot, alex, world.getBlockAt(1, 64, 1), BlockFace.SELF, EquipmentSlot.HAND,
                new ItemStack(Material.LEAD)));
        RideableMinecart minecart = world.spawn(new Location(world, 3.5, 64, 3.5), RideableMinecart.class);
        call(new EntityPlaceEvent(minecart, null, world.getBlockAt(3, 63, 3), BlockFace.UP, EquipmentSlot.HAND));
        assertEquals(2, Recorded.events(Action.ENTITY_SPAWN).size(), "a leash knot or a placement without a player");
    }

    @Test
    public void aMobFromAnEggOrBucketIsBlamedOnThePlayerWhoUsedItElseItsSourceButNaturalSpawnsAreNot() {
        Block ground = world.getBlockAt(6, 63, 6);
        ground.setType(Material.STONE);
        call(new PlayerInteractEvent(alex, org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK,
                new ItemStack(Material.ZOMBIE_SPAWN_EGG), ground, BlockFace.UP, EquipmentSlot.HAND));
        Zombie zombie = spawn(new Location(world, 6.5, 64, 6.5), Zombie.class, SpawnReason.SPAWNER_EGG);
        StoredEvent hatched = Recorded.onlyAt(6, Action.ENTITY_SPAWN);
        assertEquals("Alex", hatched.actor().name());
        assertEquals("minecraft:zombie", hatched.subject());
        assertEquals(new Payload.EntityRef(zombie.getUniqueId()), hatched.payload().orElseThrow());

        Cow parent = world.spawn(new Location(world, 8.5, 64, 8.5), Cow.class);
        alex.getInventory().setItemInMainHand(new ItemStack(Material.COW_SPAWN_EGG));
        call(new PlayerInteractEntityEvent(alex, parent, EquipmentSlot.HAND));
        spawn(new Location(world, 8.5, 64, 8.5), Cow.class, SpawnReason.SPAWNER_EGG);
        assertEquals("Alex", Recorded.onlyAt(8, Action.ENTITY_SPAWN).actor().name(), "an egg used on a mob");

        spawn(new Location(world, 20.5, 64, 20.5), Zombie.class, SpawnReason.SPAWNER_EGG);
        assertEquals("#spawn_egg", Recorded.onlyAt(20, Action.ENTITY_SPAWN).actor().name());
        spawn(new Location(world, 30.5, 64, 30.5), Zombie.class, SpawnReason.DISPENSE_EGG);
        assertEquals("#dispenser", Recorded.onlyAt(30, Action.ENTITY_SPAWN).actor().name());

        Block water = world.getBlockAt(10, 64, 10);
        call(new PlayerBucketEmptyEvent(alex, water, world.getBlockAt(10, 63, 10), BlockFace.UP,
                Material.AXOLOTL_BUCKET, new ItemStack(Material.AXOLOTL_BUCKET), EquipmentSlot.HAND));
        spawn(new Location(world, 10.5, 64, 10.5), Axolotl.class, SpawnReason.BUCKET);
        StoredEvent released = Recorded.onlyAt(10, Action.ENTITY_SPAWN);
        assertEquals("Alex", released.actor().name());
        assertEquals("minecraft:axolotl", released.subject());

        Block poured = world.getBlockAt(12, 64, 12);
        call(new PlayerBucketEmptyEvent(alex, poured, world.getBlockAt(12, 63, 12), BlockFace.UP,
                Material.WATER_BUCKET, new ItemStack(Material.WATER_BUCKET), EquipmentSlot.HAND));
        spawn(new Location(world, 12.5, 64, 12.5), Axolotl.class, SpawnReason.BUCKET);
        assertEquals("#dispenser", Recorded.onlyAt(12, Action.ENTITY_SPAWN).actor().name(),
                "a water bucket remembers nobody for a mob");

        spawn(new Location(world, 14.5, 64, 14.5), Zombie.class, SpawnReason.NATURAL);
        spawn(new Location(world, 14.5, 64, 14.5), Zombie.class, SpawnReason.SPAWNER);
        assertTrue(Recorded.at(14, Action.ENTITY_SPAWN).isEmpty(), "natural spawns");

        TestPlugins.writeConfig(plugin, "logging:\n  entities: false\n");
        TestPlugins.reload();
        ArmorStand stand = world.spawn(new Location(world, 44.5, 64, 4.5), ArmorStand.class);
        call(new EntityPlaceEvent(stand, alex, world.getBlockAt(44, 63, 4), BlockFace.UP, EquipmentSlot.HAND));
        spawn(new Location(world, 50.5, 64, 20.5), Zombie.class, SpawnReason.DISPENSE_EGG);
        assertTrue(Recorded.at(44, Action.ENTITY_SPAWN).isEmpty(), "entities off");
        assertTrue(Recorded.at(50, Action.ENTITY_SPAWN).isEmpty());
    }

    private <T extends Entity> T spawn(Location location, Class<T> type, SpawnReason reason) {
        return world.spawn(location, type, entity -> {
        }, reason);
    }

    private void call(Event event) {
        server.getPluginManager().callEvent(event);
    }
}
