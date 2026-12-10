package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestPlugins;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.block.state.BlockStateMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class FireListenerTest {

    private ServerMock server;
    private World world;
    private PlayerMock player;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        TestPlugins.load();
        world = server.addSimpleWorld("world");
        player = server.addPlayer("Alex");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void burningIgnitingAndLightingAreRecordedAndASpreadOnceAsASpread() {
        Block planks = world.getBlockAt(0, 64, 0);
        planks.setType(Material.OAK_PLANKS);
        server.getPluginManager().callEvent(new BlockBurnEvent(planks, null));
        StoredEvent burnt = Recorded.onlyAt(0, Action.BLOCK_BREAK);
        assertEquals("#fire", burnt.actor().name());
        assertEquals("minecraft:oak_planks", burnt.subject());

        server.getPluginManager().callEvent(new BlockIgniteEvent(world.getBlockAt(10, 64, 0),
                BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL, player));
        StoredEvent lit = Recorded.onlyAt(10, Action.BLOCK_PLACE);
        assertEquals("Alex", lit.actor().name());
        assertEquals(Material.FIRE.createBlockData().getAsString(), lit.subject());
        assertEquals("minecraft:air", lit.secondary());

        Block soul = world.getBlockAt(20, 64, 0);
        soul.getRelative(BlockFace.DOWN).setType(Material.SOUL_SOIL);
        server.getPluginManager().callEvent(new BlockIgniteEvent(soul, BlockIgniteEvent.IgniteCause.LAVA,
                world.getBlockAt(21, 64, 0)));
        StoredEvent soulFire = Recorded.onlyAt(20, Action.BLOCK_PLACE);
        assertEquals("#lava", soulFire.actor().name());
        assertEquals("minecraft:soul_fire", soulFire.subject());

        Block campfireBlock = world.getBlockAt(30, 64, 0);
        Campfire campfire = (Campfire) Material.CAMPFIRE.createBlockData();
        campfire.setLit(false);
        campfireBlock.setBlockData(campfire);
        server.getPluginManager().callEvent(new BlockIgniteEvent(campfireBlock,
                BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL, player));
        StoredEvent lighting = Recorded.onlyAt(30, Action.BLOCK_CHANGE);
        assertEquals(campfire.getAsString(), lighting.secondary());
        assertTrue(lighting.subject().contains("lit=true"), lighting.subject());

        Block spread = world.getBlockAt(40, 64, 0);
        Block source = world.getBlockAt(41, 64, 0);
        source.setType(Material.FIRE);
        server.getPluginManager().callEvent(new BlockIgniteEvent(spread, BlockIgniteEvent.IgniteCause.SPREAD, source));
        server.getPluginManager().callEvent(new BlockSpreadEvent(spread, source, new BlockStateMock(Material.FIRE)));
        assertEquals("#fire", Recorded.onlyAt(40, Action.BLOCK_PLACE).actor().name());
        assertTrue(Recorded.at(40, Action.BLOCK_CHANGE).isEmpty(), "natural spread ignores fire");
    }
}
