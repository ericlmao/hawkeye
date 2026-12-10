package gg.moonrise.hawkeye.listener.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.TurtleEgg;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class EntityChangeListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private Location location;
    private PlayerMock alex;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        world = server.addSimpleWorld("world");
        location = new Location(world, 0, 64, 0);
        alex = server.addPlayer("Alex");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void anEndermanTakingABlockIsABreakAndACrackedTurtleEggIsAChangeOrBreakNextTickRecordedOnce() {
        Block taken = block(0, Material.DIRT);
        change(world.spawn(location, Enderman.class), taken, Material.AIR);
        StoredEvent take = Recorded.onlyAt(0, Action.BLOCK_BREAK);
        assertEquals("#enderman", take.actor().name());
        assertEquals("minecraft:dirt", take.subject());
        assertEquals("minecraft:air", take.secondary());

        Block cracked = eggs(10, 3);
        String before = cracked.getBlockData().getAsString();
        stepOn(cracked);
        cracked.setBlockData(egg(2));
        assertTrue(Recorded.events(Action.BLOCK_CHANGE).isEmpty(), "nothing is known before the tick");
        server.getScheduler().performOneTick();
        StoredEvent crack = Recorded.onlyAt(10, Action.BLOCK_CHANGE);
        assertEquals("Alex", crack.actor().name());
        assertEquals(egg(2).getAsString(), crack.subject());
        assertEquals(before, crack.secondary());

        Block last = eggs(20, 1);
        call(new EntityInteractEvent(world.spawn(location, Zombie.class), last));
        last.setType(Material.AIR);
        server.getScheduler().performOneTick();
        StoredEvent trampled = Recorded.onlyAt(20, Action.BLOCK_BREAK);
        assertEquals("#zombie", trampled.actor().name(), "a mob cracking the last egg");
        assertEquals(egg(1).getAsString(), trampled.subject());

        // The server removes the last egg with a block destroy, which the attached-block listener records.
        Block destroyed = eggs(30, 1);
        stepOn(destroyed);
        call(new BlockDestroyEvent(destroyed, Material.AIR.createBlockData(), destroyed.getBlockData(), 0, false));
        destroyed.setType(Material.AIR);
        server.getScheduler().performOneTick();
        assertEquals("Alex", Recorded.onlyAt(30, Action.BLOCK_BREAK).actor().name(), "recorded once for the player");

        Block whole = eggs(40, 2);
        Block farmland = block(41, Material.FARMLAND);
        stepOn(whole);
        stepOn(farmland);
        farmland.setType(Material.DIRT);
        Block denied = eggs(50, 2);
        PlayerInteractEvent refused = new PlayerInteractEvent(alex, org.bukkit.event.block.Action.PHYSICAL, null,
                denied, null);
        refused.setUseInteractedBlock(Event.Result.DENY);
        call(refused);
        denied.setBlockData(egg(1));
        server.getScheduler().performOneTick();
        for (int x : new int[] {40, 41, 50}) {
            assertTrue(Recorded.at(x, Action.BLOCK_BREAK, Action.BLOCK_PLACE, Action.BLOCK_CHANGE).isEmpty(),
                    "no crack, another physical use or a denied one at " + x);
        }

        TestPlugins.writeConfig(plugin, "logging:\n  entity-changes: false\n");
        TestPlugins.reload();
        Block off = eggs(60, 2);
        stepOn(off);
        off.setBlockData(egg(1));
        server.getScheduler().performOneTick();
        assertTrue(Recorded.at(60, Action.BLOCK_CHANGE).isEmpty(), "entity-changes off");
    }

    private Block eggs(int x, int count) {
        Block block = world.getBlockAt(x, 64, 0);
        block.setBlockData(egg(count));
        return block;
    }

    private static TurtleEgg egg(int count) {
        TurtleEgg egg = (TurtleEgg) Material.TURTLE_EGG.createBlockData();
        egg.setEggs(count);
        return egg;
    }

    private void stepOn(Block block) {
        call(new PlayerInteractEvent(alex, org.bukkit.event.block.Action.PHYSICAL, null, block, null));
    }

    private void call(Event event) {
        server.getPluginManager().callEvent(event);
    }

    private Block block(int x, Material material) {
        Block block = world.getBlockAt(x, 64, 0);
        block.setType(material);
        return block;
    }

    private void change(Entity entity, Block block, Material to) {
        server.getPluginManager().callEvent(new EntityChangeBlockEvent(entity, block, to.createBlockData()));
    }
}
