package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.event.block.BlockBreakEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class BlockBreakListenerTest {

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
    public void aBreakIsRecordedWithWhatRemainsAndBothHalvesOfADoorUnlessCancelledOrSwitchedOff() {
        Block block = world.getBlockAt(4, 64, -2);
        block.setType(Material.STONE);
        breakBlock(block);

        StoredEvent event = Recorded.only(Action.BLOCK_BREAK);
        assertEquals("Alex", event.actor().name());
        assertEquals("minecraft:stone", event.subject());
        assertEquals(EventRecorder.AIR, event.secondary());
        assertEquals(4, event.x());
        assertEquals(64, event.y());
        assertEquals(-2, event.z());
        assertTrue(event.payload().isEmpty());

        Block bottom = world.getBlockAt(10, 64, 0);
        Door lower = (Door) Material.OAK_DOOR.createBlockData();
        bottom.setBlockData(lower);
        Door upper = (Door) Material.OAK_DOOR.createBlockData();
        upper.setHalf(Bisected.Half.TOP);
        world.getBlockAt(10, 65, 0).setBlockData(upper);
        breakBlock(bottom);
        List<StoredEvent> door = Recorded.events(Action.BLOCK_BREAK).stream().filter(e -> e.x() == 10).toList();
        assertEquals(2, door.size());
        assertEquals(64, door.get(0).y());
        assertEquals(lower.getAsString(), door.get(0).subject());
        assertEquals(65, door.get(1).y());
        assertEquals(upper.getAsString(), door.get(1).subject());

        Block cancelled = world.getBlockAt(20, 64, 0);
        cancelled.setType(Material.STONE);
        BlockBreakEvent refused = new BlockBreakEvent(cancelled, player);
        refused.setCancelled(true);
        server.getPluginManager().callEvent(refused);
        TestPlugins.writeConfig(plugin, "logging:\n  block-break: false\n");
        TestPlugins.reload();
        Block off = world.getBlockAt(21, 64, 0);
        off.setType(Material.STONE);
        breakBlock(off);
        assertEquals(3, Recorded.events(Action.BLOCK_BREAK).size(),
                "a cancelled break or block-break off records nothing");
    }

    private void breakBlock(Block block) {
        server.getPluginManager().callEvent(new BlockBreakEvent(block, player));
        block.setType(Material.AIR);
    }
}
