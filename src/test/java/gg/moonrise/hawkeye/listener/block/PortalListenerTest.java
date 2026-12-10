package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Entity;
import org.bukkit.event.world.PortalCreateEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class PortalListenerTest {

    private static final Action[] BLOCK_ACTIONS = {Action.BLOCK_BREAK, Action.BLOCK_PLACE, Action.BLOCK_CHANGE};

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        world = server.addSimpleWorld("world");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aPortalIsPlacedByItsPlayerElseThePortalSkippingTheFrameClearingTheWayAndFollowingTheNaturalSwitch() {
        PlayerMock player = server.addPlayer("Alex");
        Block frame = block(0, Material.OBSIDIAN);
        Block inside = block(1, Material.AIR);
        create(player, PortalCreateEvent.CreateReason.FIRE, state(frame, Material.OBSIDIAN),
                state(inside, Material.NETHER_PORTAL));
        StoredEvent event = Recorded.onlyAt(1, Action.BLOCK_PLACE);
        assertEquals("Alex", event.actor().name());
        assertTrue(event.subject().startsWith("minecraft:nether_portal"), event.subject());
        assertEquals(1, Recorded.events(BLOCK_ACTIONS).size(), "the unchanged frame is not recorded");

        Block stone = block(10, Material.STONE);
        Block air = block(11, Material.AIR);
        create(null, PortalCreateEvent.CreateReason.NETHER_PAIR, state(stone, Material.OBSIDIAN),
                state(air, Material.NETHER_PORTAL), state(block(12, Material.DIRT), Material.AIR));
        StoredEvent framed = Recorded.onlyAt(10, Action.BLOCK_CHANGE);
        assertEquals("minecraft:obsidian", framed.subject());
        StoredEvent cleared = Recorded.onlyAt(12, Action.BLOCK_BREAK);
        assertEquals("minecraft:dirt", cleared.subject());
        for (StoredEvent paired : List.of(framed, Recorded.onlyAt(11, Action.BLOCK_PLACE), cleared)) {
            assertEquals("#portal", paired.actor().name());
        }

        TestPlugins.writeConfig(plugin, "logging:\n  natural: false\n");
        TestPlugins.reload();
        create(null, PortalCreateEvent.CreateReason.NETHER_PAIR,
                state(block(21, Material.AIR), Material.NETHER_PORTAL));
        assertTrue(Recorded.at(21, BLOCK_ACTIONS).isEmpty(), "a natural portal follows the natural switch");
    }

    private void create(Entity entity, PortalCreateEvent.CreateReason reason, BlockState... states) {
        server.getPluginManager().callEvent(new PortalCreateEvent(List.of(states), world, entity, reason));
    }

    private static BlockState state(Block block, Material into) {
        BlockState state = block.getState();
        state.setType(into);
        return state;
    }

    private Block block(int x, Material material) {
        Block block = world.getBlockAt(x, 64, 0);
        block.setType(material);
        return block;
    }
}
