package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestPlugins;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Slab;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class BucketListenerTest {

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
    public void emptyingPlacesItsFluidOrWaterlogsAndFillingRemovesItButCauldronsAreLeftToTheirOwnEvent() {
        empty(world.getBlockAt(0, 64, 0), Material.LAVA_BUCKET);
        StoredEvent lava = Recorded.onlyAt(0, Action.BLOCK_PLACE);
        assertEquals("Alex", lava.actor().name());
        assertEquals(Material.LAVA.createBlockData().getAsString(), lava.subject());
        assertEquals("minecraft:air", lava.secondary());

        Block slabBlock = world.getBlockAt(10, 64, 0);
        Slab slab = (Slab) Material.OAK_SLAB.createBlockData();
        slabBlock.setBlockData(slab);
        empty(slabBlock, Material.WATER_BUCKET);
        StoredEvent waterlogged = Recorded.only(Action.BLOCK_CHANGE);
        assertEquals(slab.getAsString(), waterlogged.secondary());
        assertTrue(waterlogged.subject().contains("waterlogged=true"), waterlogged.subject());

        Block water = world.getBlockAt(20, 64, 0);
        water.setType(Material.WATER);
        String state = water.getBlockData().getAsString();
        fill(water);
        StoredEvent filled = Recorded.only(Action.BLOCK_BREAK);
        assertEquals(state, filled.subject());
        assertEquals("minecraft:air", filled.secondary());

        Block cauldron = world.getBlockAt(30, 64, 0);
        cauldron.setType(Material.CAULDRON);
        empty(cauldron, Material.WATER_BUCKET);
        cauldron.setType(Material.WATER_CAULDRON);
        fill(cauldron);
        assertTrue(Recorded.at(30, Action.BLOCK_PLACE, Action.BLOCK_BREAK, Action.BLOCK_CHANGE).isEmpty());

        empty(world.getBlockAt(35, 64, 0), Material.SULFUR_CUBE_BUCKET);
        assertTrue(Recorded.at(35, Action.BLOCK_PLACE).isEmpty(), "a bucket with only a mob in it");
        Block campfire = world.getBlockAt(36, 64, 0);
        campfire.setType(Material.CAMPFIRE);
        empty(campfire, Material.COD_BUCKET);
        String doused = Recorded.onlyAt(36, Action.BLOCK_CHANGE).subject();
        assertTrue(doused.contains("lit=false") && doused.contains("waterlogged=true"), doused);

        World nether = new WorldCreator("world_nether").environment(World.Environment.NETHER).createWorld();
        empty(nether.getBlockAt(40, 64, 0), Material.WATER_BUCKET);
        empty(nether.getBlockAt(41, 64, 0), Material.LAVA_BUCKET);
        assertTrue(Recorded.at(40, Action.BLOCK_PLACE).isEmpty(), "water evaporates in the nether");
        assertEquals(1, Recorded.at(41, Action.BLOCK_PLACE).size());
    }

    private void fill(Block block) {
        server.getPluginManager().callEvent(new PlayerBucketFillEvent(player, block, block, BlockFace.UP,
                Material.BUCKET, new ItemStack(Material.BUCKET), EquipmentSlot.HAND));
    }

    private void empty(Block block, Material bucket) {
        server.getPluginManager().callEvent(new PlayerBucketEmptyEvent(player, block,
                block.getRelative(BlockFace.DOWN), BlockFace.UP, bucket, new ItemStack(bucket), EquipmentSlot.HAND));
    }
}
