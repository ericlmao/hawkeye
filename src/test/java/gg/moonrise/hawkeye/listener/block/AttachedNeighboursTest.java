package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.event.block.BlockBreakEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Which neighbours of a broken block {@link AttachedBlockListener} reads again a tick later. */
public class AttachedNeighboursTest {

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

    /**
     * Every block that vanishes without an event is thin (a repeater, a comparator, redstone wire; rails are
     * covered elsewhere), and each is still read again, also across a chunk border. Full blocks are not: sand
     * falls two ticks later as a falling block, which has an event of its own.
     */
    @Test
    public void thinNeighboursAreReadAgainAndFullOnesAreNot() {
        Block support = block(15, 64, 0, Material.STONE);
        Block repeater = block(15, 65, 0, Material.REPEATER);
        Block comparator = block(14, 64, 0, Material.COMPARATOR);
        Block wire = block(16, 64, 0, Material.REDSTONE_WIRE);
        Block sand = block(15, 64, 1, Material.SAND);
        block(15, 63, 0, Material.STONE);
        server.getPluginManager().callEvent(new BlockBreakEvent(support, player));
        support.setType(Material.AIR);
        for (Block vanished : List.of(repeater, comparator, wire, sand)) {
            vanished.setType(Material.AIR);
        }
        server.getScheduler().performOneTick();

        List<StoredEvent> breaks = Recorded.byX(Action.BLOCK_BREAK);
        assertEquals(List.of("minecraft:comparator", "minecraft:stone", "minecraft:repeater", "minecraft:redstone_wire"),
                breaks.stream().map(event -> event.subject().replaceAll("\\[.*", "")).toList(), breaks.toString());
        assertEquals(List.of("Alex", "Alex", "Alex", "Alex"), breaks.stream().map(event -> event.actor().name())
                .toList());
    }

    private Block block(int x, int y, int z, Material material) {
        Block block = world.getBlockAt(x, y, z);
        block.setType(material);
        return block;
    }
}
