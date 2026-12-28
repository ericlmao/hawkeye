package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class TntListenerTest {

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
    public void primedTntIsABreakByItsIgniterElseTheTntAndADispenserPrimingNothingBreaksNothing() {
        prime(tnt(0), TNTPrimeEvent.PrimeCause.PLAYER, player);
        StoredEvent lit = Recorded.onlyAt(0, Action.BLOCK_BREAK);
        assertEquals("Alex", lit.actor().name());
        assertTrue(lit.subject().startsWith("minecraft:tnt"), lit.subject());

        Block unplaced = tnt(10);
        prime(unplaced, TNTPrimeEvent.PrimeCause.FIRE, null);
        unplaced.setType(Material.AIR);
        TNTPrimed primed = spawnPrimed(unplaced);
        assertEquals("#tnt", Recorded.onlyAt(10, Action.BLOCK_BREAK).actor().name());
        assertTrue(Actors.taggedCause(primed).isEmpty());

        Block front = world.getBlockAt(20, 64, 0);
        front.setType(Material.SHORT_GRASS);
        prime(front, TNTPrimeEvent.PrimeCause.DISPENSER, null);
        assertTrue(Recorded.at(20, Action.BLOCK_BREAK).isEmpty());

        // The server reports a burning arrow's hit as an entity change first.
        shoot(tnt(30), false);
        assertEquals("Alex", Recorded.onlyAt(30, Action.BLOCK_BREAK).actor().name());
        shoot(tnt(31), true);
        assertTrue(Recorded.at(31, Action.BLOCK_BREAK).isEmpty(), "a plugin kept the TNT");
        TestPlugins.writeConfig(plugin, "logging:\n  explosions: false\n");
        TestPlugins.reload();
        shoot(tnt(32), false);
        assertEquals("Alex", Recorded.onlyAt(32, Action.BLOCK_BREAK).actor().name(), "as an entity change");
    }

    @Test
    public void tntLitByRedstoneOrATaggedExplosionCountsForThePlayerBehindItOnce() {
        Block tnt = world.getBlockAt(0, 64, 0);
        BlockState replaced = tnt.getState();
        tnt.setType(Material.TNT);
        server.getPluginManager().callEvent(new BlockPlaceEvent(tnt, replaced, tnt.getRelative(BlockFace.DOWN),
                new ItemStack(Material.TNT), player, true, EquipmentSlot.HAND));
        prime(tnt, TNTPrimeEvent.PrimeCause.REDSTONE, null);
        tnt.setType(Material.AIR);
        TNTPrimed primed = spawnPrimed(tnt);
        assertEquals("Alex", Actors.taggedCause(primed).orElseThrow().name());
        Block stone = world.getBlockAt(3, 64, 0);
        stone.setType(Material.STONE);
        server.getPluginManager().callEvent(new EntityExplodeEvent(primed, primed.getLocation(),
                new ArrayList<>(List.of(stone)), 1, ExplosionResult.DESTROY));
        assertTrue(Recorded.onlyAt(0, Action.BLOCK_BREAK).subject().startsWith("minecraft:tnt"));
        assertEquals("Alex", Recorded.onlyAt(0, Action.BLOCK_BREAK).actor().name());
        assertEquals("Alex", Recorded.onlyAt(3, Action.BLOCK_BREAK).actor().name(), "and so does its explosion");

        Block first = tnt(20);
        Block second = tnt(24);
        TNTPrimed taggedTnt = world.spawn(new Location(world, 20.5, 64, 0.5), TNTPrimed.class);
        Actors.tag(taggedTnt, Actors.of(player));
        server.getPluginManager().callEvent(new EntityExplodeEvent(taggedTnt, taggedTnt.getLocation(),
                new ArrayList<>(List.of(second)), 1, ExplosionResult.DESTROY));
        prime(second, TNTPrimeEvent.PrimeCause.EXPLOSION, taggedTnt);
        second.setType(Material.AIR);
        TNTPrimed chained = spawnPrimed(second);
        assertEquals("Alex", Recorded.onlyAt(24, Action.BLOCK_BREAK).actor().name(), "recorded once");
        assertTrue(Recorded.at(20, Action.BLOCK_BREAK).isEmpty());
        assertEquals("Alex", Actors.taggedCause(chained).orElseThrow().name());
        assertEquals(Material.TNT, first.getType(), "the first block was never touched");
    }

    private void shoot(Block block, boolean kept) {
        Arrow arrow = world.spawn(block.getLocation(), Arrow.class);
        arrow.setShooter(player);
        server.getPluginManager().callEvent(new EntityChangeBlockEvent(arrow, block, Material.AIR.createBlockData()));
        TNTPrimeEvent prime = new TNTPrimeEvent(block, TNTPrimeEvent.PrimeCause.PROJECTILE, arrow, null);
        prime.setCancelled(kept);
        server.getPluginManager().callEvent(prime);
    }

    private void prime(Block block, TNTPrimeEvent.PrimeCause cause, Entity igniter) {
        server.getPluginManager().callEvent(new TNTPrimeEvent(block, cause, igniter, null));
    }

    private TNTPrimed spawnPrimed(Block block) {
        TNTPrimed primed = world.spawn(block.getLocation().add(0.5, 0, 0.5), TNTPrimed.class);
        server.getPluginManager().callEvent(new EntitySpawnEvent(primed));
        return primed;
    }

    private Block tnt(int x) {
        Block block = world.getBlockAt(x, 64, 0);
        block.setType(Material.TNT);
        return block;
    }
}
