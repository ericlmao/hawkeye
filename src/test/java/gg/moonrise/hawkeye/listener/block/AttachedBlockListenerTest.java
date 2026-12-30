package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.support.WaxableSign;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Creeper;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class AttachedBlockListenerTest {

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
    public void aCascadeInheritsThePlayersOrExplodersCauseElsePhysicsAndWhatIsRecordedFireOrUnchangedIsSkipped() {
        Block support = block(0, 64, Material.STONE);
        Block first = block(1, 64, Material.WALL_TORCH);
        Block second = block(2, 64, Material.WHITE_CARPET);
        breakBlock(support);
        destroy(first);
        first.setType(Material.AIR);
        destroy(second);

        List<StoredEvent> breaks = Recorded.events(Action.BLOCK_BREAK);
        assertEquals(3, breaks.size());
        assertEquals("Alex", breaks.get(1).actor().name(), "the torch on the broken block");
        assertEquals("minecraft:wall_torch", breaks.get(1).subject().replaceAll("\\[.*", ""));
        assertEquals("minecraft:air", breaks.get(1).secondary());
        assertEquals(2, breaks.get(2).x());
        assertEquals("Alex", breaks.get(2).actor().name(), "two blocks away, through the torch");

        Block wall = block(11, 64, Material.STONE);
        Block torch = block(12, 64, Material.WALL_TORCH);
        Creeper creeper = world.spawn(new Location(world, 11, 64, 0), Creeper.class);
        server.getPluginManager().callEvent(new EntityExplodeEvent(creeper, creeper.getLocation(),
                new ArrayList<>(List.of(wall)), 1, ExplosionResult.DESTROY));
        destroy(torch);
        assertEquals("#creeper", at(12, Action.BLOCK_BREAK).actor().name());

        Block sign = WaxableSign.at(world.getBlockAt(20, 64, 0), Material.OAK_SIGN);
        ((Sign) sign.getState()).getSide(Side.FRONT).line(0, Component.text("Hello"));
        destroy(sign);
        StoredEvent physics = at(20, Action.BLOCK_BREAK);
        assertEquals("#physics", physics.actor().name());
        assertTrue(physics.payload().orElseThrow() instanceof Payload.Sign);

        Block broken = block(30, 64, Material.TORCH);
        server.getPluginManager().callEvent(new BlockBreakEvent(broken, player));
        destroy(broken);
        destroy(block(31, 64, Material.FIRE));
        Block unchanged = block(32, 64, Material.STONE);
        server.getPluginManager().callEvent(new BlockDestroyEvent(unchanged, unchanged.getBlockData(),
                unchanged.getBlockData(), 0, true));
        assertEquals(List.of(30), between(30, 32, Action.BLOCK_BREAK).stream().map(StoredEvent::x).toList(),
                "a break recorded already, a fire and a block that stays");
        assertTrue(Recorded.events(Action.BLOCK_PLACE, Action.BLOCK_CHANGE).isEmpty());
    }

    @Test
    public void onlyAVanishedNeighbourThatNothingElseRecordedCountsForThePlayerNextTickUnlessSwitchedOff() {
        Block support = block(0, 64, Material.STONE);
        Block rail = block(0, 65, Material.RAIL);
        Block side = block(1, 64, Material.DIRT);
        breakBlock(support);
        rail.setType(Material.AIR);
        assertEquals(1, Recorded.events(Action.BLOCK_BREAK).size(), "nothing is known before the tick");
        server.getScheduler().performOneTick();

        StoredEvent event = breakAt(65);
        assertEquals("Alex", event.actor().name());
        assertTrue(event.subject().startsWith("minecraft:rail"), event.subject());
        assertEquals(Material.DIRT, side.getType());
        assertEquals(2, Recorded.events(Action.BLOCK_BREAK).size(), "the untouched neighbour is not recorded");

        Block stone = block(10, 64, Material.STONE);
        Block torch = block(10, 65, Material.TORCH);
        Block grass = block(11, 64, Material.GRASS_BLOCK);
        Block fire = block(9, 64, Material.FIRE);
        Block moving = block(10, 63, Material.MOVING_PISTON);
        breakBlock(stone);
        destroy(torch);
        torch.setType(Material.AIR);
        grass.setType(Material.DIRT);
        fire.setType(Material.AIR);
        moving.setType(Material.AIR);
        server.getScheduler().performOneTick();
        assertEquals(2, between(9, 11, Action.BLOCK_BREAK).size(), "the break and the torch, nothing next tick");

        // A watched neighbour that turns into another block next tick (not air) is not a break and not logged.
        Block under = block(30, 64, Material.STONE);
        Block reshaped = block(30, 65, Material.RAIL);
        breakBlock(under);
        reshaped.setType(Material.POWERED_RAIL);
        server.getScheduler().performOneTick();
        assertEquals(1, between(30, 30, Action.BLOCK_BREAK).size(), "only the broken block");
        assertTrue(Recorded.events(Action.BLOCK_CHANGE).isEmpty());

        TestPlugins.writeConfig(plugin, "logging:\n  attached-blocks: false\n");
        TestPlugins.reload();
        Block base = block(20, 64, Material.STONE);
        Block off = block(20, 65, Material.TORCH);
        Block offRail = block(21, 64, Material.RAIL);
        breakBlock(base);
        destroy(off);
        offRail.setType(Material.AIR);
        server.getScheduler().performOneTick();
        assertEquals(1, between(20, 21, Action.BLOCK_BREAK).size(), "attached-blocks off records neither");
    }

    private StoredEvent at(int x, Action action) {
        List<StoredEvent> events = between(x, x, action);
        assertEquals(1, events.size(), "one " + action + " at x " + x + ": " + events);
        return events.getFirst();
    }

    private List<StoredEvent> between(int fromX, int toX, Action action) {
        return Recorded.events(action).stream().filter(event -> event.x() >= fromX && event.x() <= toX).toList();
    }

    private StoredEvent breakAt(int y) {
        return Recorded.events(Action.BLOCK_BREAK).stream().filter(event -> event.y() == y).findFirst()
                .orElseThrow(() -> new AssertionError("no break at y " + y + ": " + Recorded.events(Action.BLOCK_BREAK)));
    }

    private void breakBlock(Block block) {
        server.getPluginManager().callEvent(new BlockBreakEvent(block, player));
        block.setType(Material.AIR);
    }

    private void destroy(Block block) {
        server.getPluginManager().callEvent(new BlockDestroyEvent(block, Material.AIR.createBlockData(),
                block.getBlockData(), 0, true));
    }

    private Block block(int x, int y, Material material) {
        Block block = world.getBlockAt(x, y, 0);
        block.setType(material);
        return block;
    }
}
