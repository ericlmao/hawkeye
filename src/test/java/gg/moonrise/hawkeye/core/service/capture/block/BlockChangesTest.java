package gg.moonrise.hawkeye.core.service.capture.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.entity.action.Action;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Stairs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

public class BlockChangesTest {

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aChangeIsABreakAPlaceAChangeInPlaceOrNothing() {
        BlockData dirt = Material.DIRT.createBlockData();
        BlockData air = Material.AIR.createBlockData();
        BlockChange broken = BlockChanges.classify(dirt, air).orElseThrow();
        assertEquals(Action.BLOCK_BREAK, broken.action(), "a change to air is a break of the old state");
        assertSame(dirt, broken.subject());
        assertSame(air, broken.secondary());

        BlockData sand = Material.SAND.createBlockData();
        for (Material empty : new Material[] {Material.AIR, Material.WATER, Material.LAVA, Material.SHORT_GRASS,
                Material.SNOW}) {
            BlockData before = empty.createBlockData();
            BlockChange change = BlockChanges.classify(before, sand).orElseThrow();
            assertEquals(Action.BLOCK_PLACE, change.action(), empty.name());
            assertSame(sand, change.subject());
            assertSame(before, change.secondary());
        }

        BlockData grass = Material.GRASS_BLOCK.createBlockData();
        BlockChange inPlace = BlockChanges.classify(grass, dirt).orElseThrow();
        assertEquals(Action.BLOCK_CHANGE, inPlace.action());
        assertSame(dirt, inPlace.subject());
        assertSame(grass, inPlace.secondary());

        assertTrue(BlockChanges.classify(Material.STONE.createBlockData(), Material.STONE.createBlockData()).isEmpty());
        assertTrue(BlockChanges.classify(Material.CAVE_AIR.createBlockData(), air).isEmpty());
    }

    @Test
    public void aWaterloggedOrUnderwaterBlockThatBecomesWaterIsABreakAndLeavesWater() {
        Stairs stairs = (Stairs) Material.OAK_STAIRS.createBlockData();
        assertEquals(EventRecorder.AIR, BlockChanges.remains(stairs));
        stairs.setWaterlogged(true);
        BlockData water = Material.WATER.createBlockData();
        assertEquals(Action.BLOCK_BREAK, BlockChanges.classify(stairs, water).orElseThrow().action());
        assertEquals(Action.BLOCK_BREAK, BlockChanges.classify(Material.SEAGRASS.createBlockData(), water)
                .orElseThrow().action());
        assertEquals(Action.BLOCK_PLACE, BlockChanges.classify(Material.SHORT_GRASS.createBlockData(), water)
                .orElseThrow().action(), "a dry plant flooded is water placed");

        assertEquals(BlockChanges.WATER, BlockChanges.remains(stairs));
        assertEquals(BlockChanges.WATER, BlockChanges.remains(Material.KELP_PLANT.createBlockData()));
        assertEquals(EventRecorder.AIR, BlockChanges.remains(Material.STONE.createBlockData()));

        assertTrue(BlockChanges.isFluidForm(Material.LAVA, Material.OBSIDIAN));
        assertTrue(BlockChanges.isFluidForm(Material.LAVA, Material.COBBLESTONE));
        assertTrue(BlockChanges.isFluidForm(Material.WATER, Material.STONE));
        assertTrue(BlockChanges.isFluidForm(Material.LAVA, Material.BASALT));
        assertFalse(BlockChanges.isFluidForm(Material.WATER, Material.BASALT));
        assertFalse(BlockChanges.isFluidForm(Material.WATER, Material.ICE));
        assertFalse(BlockChanges.isFluidForm(Material.AIR, Material.SNOW));
    }
}
