package gg.moonrise.hawkeye.listener.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.base.Function;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.CauseTracker;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import io.papermc.paper.event.entity.EntityBreakByEntityEvent;
import io.papermc.paper.event.entity.EntityBreakEvent;
import java.util.EnumMap;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Axolotl;
import org.bukkit.entity.Cushion;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LeashHitch;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.Event;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent.RemoveCause;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/**
 * Removed entities. MockBukkit cannot serialize entities, so the events carry no rollback payload here;
 * {@code RollbackPlannerTest} covers the payload's way back.
 */
public class EntityRemoveListenerTest {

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

    /** Paper fires the entity break event after the hanging break event for the same frame. */
    @Test
    public void aHangingEntityIsRemovedOnceByItsBreakerWhoeverRemovedItsWallOrItsCauseButALeashKnotIsNot() {
        ItemFrame frame = frame(2, 64, 2);
        call(new HangingBreakByEntityEvent(frame, alex, damage(DamageType.PLAYER_ATTACK)));
        call(new EntityBreakByEntityEvent(frame, alex, damage(DamageType.PLAYER_ATTACK),
                EntityBreakEvent.RemoveCause.ENTITY));
        StoredEvent broken = Recorded.onlyAt(2, Action.ENTITY_REMOVE);
        assertEquals("Alex", broken.actor().name(), "recorded once though both break events fire");
        assertEquals("minecraft:item_frame", broken.subject());
        assertEquals(64, broken.y());
        assertEquals(2, broken.z());

        ItemFrame walled = frame(12, 64, 2);
        Block wall = walled.getLocation().getBlock().getRelative(walled.getAttachedFace());
        TestPlugins.bean(CauseTracker.class).rememberAround(wall, Actors.of(alex));
        call(new HangingBreakEvent(walled, RemoveCause.PHYSICS));
        assertEquals("Alex", Recorded.onlyAt(12, Action.ENTITY_REMOVE).actor().name(), "whoever removed the wall");

        call(new HangingBreakEvent(frame(22, 64, 2), RemoveCause.PHYSICS));
        assertEquals("#physics", Recorded.onlyAt(22, Action.ENTITY_REMOVE).actor().name());

        Painting painting = world.spawn(new Location(world, 34.5, 64.5, 4.97), Painting.class);
        call(new HangingBreakEvent(painting, RemoveCause.EXPLOSION));
        call(new HangingBreakEvent(frame(36, 64, 6), RemoveCause.DEFAULT));
        StoredEvent exploded = Recorded.onlyAt(34, Action.ENTITY_REMOVE);
        assertEquals("#explosion", exploded.actor().name());
        assertEquals("minecraft:painting", exploded.subject());
        assertEquals("#unknown", Recorded.onlyAt(36, Action.ENTITY_REMOVE).actor().name());

        LeashHitch knot = world.spawn(new Location(world, 41.5, 64.5, 1.5), LeashHitch.class);
        call(new HangingBreakByEntityEvent(knot, alex, damage(DamageType.PLAYER_ATTACK)));
        assertTrue(Recorded.at(41, Action.ENTITY_REMOVE).isEmpty(), "a leash knot");
    }

    @Test
    public void aCushionIsRemovedByTheEntityBehindTheDamageWhoeverRemovedItsSupportOrItsCauseUnlessCancelled() {
        Cushion hit = cushion(3, 64, 3);
        call(new EntityBreakByEntityEvent(hit, alex, damage(DamageType.PLAYER_ATTACK),
                EntityBreakEvent.RemoveCause.ENTITY));
        StoredEvent broken = Recorded.onlyAt(3, Action.ENTITY_REMOVE);
        assertEquals("Alex", broken.actor().name());
        assertEquals("minecraft:cushion", broken.subject());
        assertEquals(64, broken.y());
        assertEquals(3, broken.z());

        Cushion shotAt = cushion(13, 64, 3);
        Arrow arrow = world.spawn(new Location(world, 13.5, 65, 1.5), Arrow.class);
        DamageSource shot = DamageSource.builder(DamageType.ARROW).withCausingEntity(alex).withDirectEntity(arrow)
                .build();
        call(new EntityBreakByEntityEvent(shotAt, arrow, shot, EntityBreakEvent.RemoveCause.ENTITY));
        assertEquals("Alex", Recorded.onlyAt(13, Action.ENTITY_REMOVE).actor().name(),
                "the entity behind the damage over the direct remover");

        Cushion supported = cushion(23, 64, 3);
        TestPlugins.bean(CauseTracker.class).rememberAround(world.getBlockAt(23, 63, 3), Actors.of(alex));
        Cushion loose = cushion(40, 64, 20);
        call(new EntityBreakEvent(supported, EntityBreakEvent.RemoveCause.PHYSICS));
        call(new EntityBreakEvent(loose, EntityBreakEvent.RemoveCause.OBSTRUCTION));
        assertEquals("Alex", Recorded.onlyAt(23, Action.ENTITY_REMOVE).actor().name());
        assertEquals("#physics", Recorded.onlyAt(40, Action.ENTITY_REMOVE).actor().name());

        call(new EntityBreakEvent(cushion(53, 64, 5), EntityBreakEvent.RemoveCause.EXPLOSION));
        call(new EntityBreakEvent(cushion(55, 64, 5), EntityBreakEvent.RemoveCause.DEFAULT));
        assertEquals("#explosion", Recorded.onlyAt(53, Action.ENTITY_REMOVE).actor().name());
        assertEquals("#unknown", Recorded.onlyAt(55, Action.ENTITY_REMOVE).actor().name());

        EntityBreakEvent cancelled = new EntityBreakEvent(cushion(63, 64, 3), EntityBreakEvent.RemoveCause.PHYSICS);
        cancelled.setCancelled(true);
        call(cancelled);
        assertTrue(Recorded.at(63, Action.ENTITY_REMOVE).isEmpty(), "a cancelled cushion break");
    }

    @Test
    public void vehiclesBucketedMobsAndHitCrystalsAreRemovedAndACrystalIsTaggedPerSwitch() {
        RideableMinecart attacked = world.spawn(new Location(world, 8.5, 64, 8.5), RideableMinecart.class);
        RideableMinecart burnt = world.spawn(new Location(world, 9.5, 64, 8.5), RideableMinecart.class);
        call(new VehicleDestroyEvent(attacked, damage(DamageType.PLAYER_ATTACK), alex));
        call(new VehicleDestroyEvent(burnt, damage(DamageType.LAVA), null));
        StoredEvent vehicle = Recorded.onlyAt(8, Action.ENTITY_REMOVE);
        assertEquals("Alex", vehicle.actor().name());
        assertEquals("minecraft:minecart", vehicle.subject());
        assertEquals("#lava", Recorded.onlyAt(9, Action.ENTITY_REMOVE).actor().name(), "else by the damage");
        assertEquals(EntityRemoveListener.UNKNOWN, new UnknownVehicleDamage().cause(new VehicleDestroyEvent(burnt,
                damage(DamageType.LAVA), null)), "servers before Paper 26.1.2 name no damage");

        Axolotl axolotl = world.spawn(new Location(world, 10.5, 64, 10.5), Axolotl.class);
        call(new PlayerBucketEntityEvent(alex, axolotl, new ItemStack(Material.WATER_BUCKET),
                new ItemStack(Material.AXOLOTL_BUCKET), EquipmentSlot.HAND));
        StoredEvent bucketed = Recorded.onlyAt(10, Action.ENTITY_REMOVE);
        assertEquals("Alex", bucketed.actor().name());
        assertEquals("minecraft:axolotl", bucketed.subject());

        EnderCrystal crystal = world.spawn(new Location(world, 12.5, 64, 12.5), EnderCrystal.class);
        Arrow arrow = world.spawn(new Location(world, 12.5, 65, 10.5), Arrow.class);
        arrow.setShooter(alex);
        hit(arrow, crystal, DamageCause.PROJECTILE, DamageType.ARROW);
        StoredEvent shot = Recorded.onlyAt(12, Action.ENTITY_REMOVE);
        assertEquals("Alex", shot.actor().name());
        assertEquals("minecraft:end_crystal", shot.subject());
        assertEquals("Alex", Actors.of(crystal).name());

        Zombie zombie = world.spawn(new Location(world, 30.5, 64, 12.5), Zombie.class);
        hit(alex, zombie, DamageCause.ENTITY_ATTACK, DamageType.PLAYER_ATTACK);
        assertTrue(Recorded.at(30, Action.ENTITY_REMOVE).isEmpty(), "other entities hit");
        assertTrue(Actors.taggedCause(zombie).isEmpty());

        TestPlugins.writeConfig(plugin, "logging:\n  entities: false\n");
        TestPlugins.reload();
        EnderCrystal untracked = world.spawn(new Location(world, 50.5, 64, 12.5), EnderCrystal.class);
        call(new HangingBreakByEntityEvent(frame(52, 64, 2), alex, damage(DamageType.PLAYER_ATTACK)));
        hit(alex, untracked, DamageCause.ENTITY_ATTACK, DamageType.PLAYER_ATTACK);
        assertTrue(Recorded.at(50, Action.ENTITY_REMOVE).isEmpty(), "entities off records nothing");
        assertTrue(Recorded.at(52, Action.ENTITY_REMOVE).isEmpty());
        assertEquals("Alex", Actors.of(untracked).name(), "but the crystal is still tagged for its explosion");

        TestPlugins.writeConfig(plugin, "logging:\n  explosions: false\n");
        TestPlugins.reload();
        EnderCrystal untagged = world.spawn(new Location(world, 70.5, 64, 12.5), EnderCrystal.class);
        hit(alex, untagged, DamageCause.ENTITY_ATTACK, DamageType.PLAYER_ATTACK);
        assertEquals("Alex", Recorded.onlyAt(70, Action.ENTITY_REMOVE).actor().name());
        assertTrue(Actors.taggedCause(untagged).isEmpty(), "explosions off tags nothing");
    }

    /** A frame in the block at x, y, z, hanging on the wall to its south. */
    private ItemFrame frame(int x, int y, int z) {
        ItemFrame frame = world.spawn(new Location(world, x + 0.5, y + 0.5, z + 0.97), ItemFrame.class);
        frame.setFacingDirection(BlockFace.NORTH, true);
        return frame;
    }

    private Cushion cushion(int x, int y, int z) {
        return world.spawn(new Location(world, x + 0.5, y, z + 0.5), Cushion.class);
    }

    /** Paper has no damage event constructor without the deprecated damage modifiers. */
    @SuppressWarnings("deprecation")
    private void hit(Entity damager, Entity victim, DamageCause cause, DamageType type) {
        Map<DamageModifier, Double> modifiers = new EnumMap<>(DamageModifier.class);
        modifiers.put(DamageModifier.BASE, 1.0);
        Map<DamageModifier, Function<? super Double, Double>> functions = new EnumMap<>(DamageModifier.class);
        functions.put(DamageModifier.BASE, damage -> 0.0);
        call(new EntityDamageByEntityEvent(damager, victim, cause, damage(type), modifiers, functions, false));
    }

    private static DamageSource damage(DamageType type) {
        return DamageSource.builder(type).build();
    }

    private void call(Event event) {
        server.getPluginManager().callEvent(event);
    }
}
