package gg.moonrise.hawkeye.core.service.rollback.apply;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.support.TestPlugins;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Stairs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

/** {@link WorldWriter#blockData} parses each stored state once. */
public class ParsedStatesTest {

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        TestPlugins.load();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    /** A caller changing the data it got (a preview adjusting a state) never changes what the next caller gets. */
    @Test
    public void everyCallerGetsItsOwnCopy() {
        WorldWriter writer = TestPlugins.bean(WorldWriter.class);
        String state = "minecraft:oak_stairs[facing=east]";
        Stairs first = (Stairs) writer.blockData(state).orElseThrow();
        first.setFacing(BlockFace.NORTH);

        BlockData second = writer.blockData(state).orElseThrow();
        assertEquals(BlockFace.EAST, ((Stairs) second).getFacing());
        assertEquals(writer.blockData(state).orElseThrow(), second);
    }
}
