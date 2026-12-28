package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.Comparator;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Snowman;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.block.state.BlockStateMock;

public class NaturalListenerTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        TestPlugins.load();
        world = server.addSimpleWorld("world");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void decayFadeFormAndSpreadAreNatureOrTheGolemAndBurntOutFireIsIgnored() {
        Block leaves = block(0, 64, Material.OAK_LEAVES);
        String state = leaves.getBlockData().getAsString();
        server.getPluginManager().callEvent(new LeavesDecayEvent(leaves));
        StoredEvent decay = Recorded.onlyAt(0, Action.BLOCK_BREAK);
        assertEquals("#decay", decay.actor().name());
        assertEquals(state, decay.subject());

        Block ice = block(10, 64, Material.ICE);
        server.getPluginManager().callEvent(new BlockFadeEvent(ice, new BlockStateMock(Material.WATER)));
        Block fire = block(11, 64, Material.FIRE);
        server.getPluginManager().callEvent(new BlockFadeEvent(fire, new BlockStateMock(Material.AIR)));
        StoredEvent melt = Recorded.onlyAt(10, Action.BLOCK_CHANGE);
        assertEquals("#nature", melt.actor().name());
        assertEquals("minecraft:ice", melt.secondary());
        assertTrue(Recorded.at(11).isEmpty(), "fire burning out");

        // Ice cracking under an entity, as 26.4 reports it, and then on its own.
        Block cracking = block(12, 64, Material.FROSTED_ICE);
        Ageable cracked = (Ageable) Material.FROSTED_ICE.createBlockData();
        cracked.setAge(1);
        Snowman walker = world.spawn(new Location(world, 12, 65, 0), Snowman.class);
        server.getPluginManager().callEvent(new EntityChangeBlockEvent(walker, cracking, cracked));
        fade(cracking, cracked);
        cracking.setBlockData(cracked);
        Ageable further = (Ageable) cracked.clone();
        further.setAge(2);
        fade(cracking, further);
        assertEquals(List.of("#snow_golem", "#nature"),
                Recorded.at(12, Action.BLOCK_CHANGE).stream().map(event -> event.actor().name()).sorted(
                        Comparator.reverseOrder()).toList());

        // Farmland trampled before 1.21.4.
        Block farmland = block(13, 64, Material.FARMLAND);
        BlockData dirtState = Material.DIRT.createBlockData();
        server.getPluginManager().callEvent(new EntityChangeBlockEvent(walker, farmland, dirtState));
        fade(farmland, dirtState);
        assertEquals("#snow_golem", Recorded.onlyAt(13, Action.BLOCK_CHANGE).actor().name());

        server.getPluginManager().callEvent(new BlockFormEvent(block(20, 64, Material.AIR),
                new BlockStateMock(Material.SNOW)));
        Snowman golem = world.spawn(new Location(world, 21, 64, 0), Snowman.class);
        server.getPluginManager().callEvent(new EntityBlockFormEvent(golem, block(21, 64, Material.AIR),
                new BlockStateMock(Material.SNOW)));
        assertEquals("#nature", Recorded.onlyAt(20, Action.BLOCK_PLACE).actor().name());
        assertEquals("#snow_golem", Recorded.onlyAt(21, Action.BLOCK_PLACE).actor().name());

        Block dirt = block(30, 64, Material.DIRT);
        Block grass = block(31, 64, Material.GRASS_BLOCK);
        server.getPluginManager().callEvent(new BlockSpreadEvent(dirt, grass,
                new BlockStateMock(Material.GRASS_BLOCK)));
        StoredEvent spread = Recorded.onlyAt(30, Action.BLOCK_CHANGE);
        assertEquals("#nature", spread.actor().name());
        assertEquals("minecraft:dirt", spread.secondary());
    }

    private void fade(Block block, BlockData after) {
        BlockStateMock faded = new BlockStateMock(after.getMaterial());
        faded.setBlockData(after);
        server.getPluginManager().callEvent(new BlockFadeEvent(block, faded));
    }

    private Block block(int x, int y, Material material) {
        Block block = world.getBlockAt(x, y, 0);
        block.setType(material);
        return block;
    }
}
