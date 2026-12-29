package gg.moonrise.hawkeye.core.service.rollback.apply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import io.papermc.paper.block.TileStateInventoryHolder;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Jukebox;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/**
 * Recorded contents put back into blocks that hold items. Called directly: MockBukkit's
 * {@code setBlockData} keeps the old block state object, so the contents of a block a {@code SetBlock}
 * change puts back cannot be seen there.
 */
public class BlockInventoriesTest {

    private World world;

    @BeforeEach
    public void setUp() {
        ServerMock server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void recordedSlotsComeBackAndOtherItemsKeepTheirPlaceWhereItIsFree() {
        Block block = block(1, Material.CHISELED_BOOKSHELF);
        inventory(block).setItem(3, new ItemStack(Material.KNOWLEDGE_BOOK));
        inventory(block).setItem(5, new ItemStack(Material.BOOK));

        Map<Integer, ItemStack> others = BlockInventories.empty(block);
        assertTrue(inventory(block).isEmpty());
        assertEquals(List.of(), BlockInventories.fill(block, List.of(slot(0, Material.ENCHANTED_BOOK),
                slot(3, Material.WRITTEN_BOOK), slot(3, Material.WRITABLE_BOOK)), others));

        Inventory inventory = inventory(block);
        assertEquals(Material.ENCHANTED_BOOK, inventory.getItem(0).getType());
        assertEquals(Material.WRITTEN_BOOK, inventory.getItem(3).getType());
        assertEquals(Material.BOOK, inventory.getItem(5).getType());
        assertTrue(inventory.contains(Material.KNOWLEDGE_BOOK), "moved to a free slot");
        assertTrue(inventory.contains(Material.WRITABLE_BOOK), "from the same slot of another container");

        Block jukebox = block(2, Material.JUKEBOX);
        ItemStack cat = new ItemStack(Material.MUSIC_DISC_CAT);
        assertEquals(List.of(cat), BlockInventories.fill(jukebox, List.of(slot(0, Material.MUSIC_DISC_PIGSTEP)),
                Map.of(0, cat)), "one record fits");
        assertEquals(Material.MUSIC_DISC_PIGSTEP, ((Jukebox) jukebox.getState()).getRecord().getType());

        Block lectern = block(4, Material.LECTERN);
        assertEquals(List.of(new ItemStack(Material.DIAMOND)), BlockInventories.fill(lectern,
                List.of(slot(0, Material.DIAMOND)), Map.of()), "from a barrel that stood there in between");

        Block stone = block(3, Material.STONE);
        assertEquals(List.of(new ItemStack(Material.BOOK)),
                BlockInventories.fill(stone, List.of(slot(0, Material.BOOK)), Map.of()), "nothing holds it");
    }

    @Test
    public void whatFindsNoRoomKeepsNoOtherKindFromFindingIt() {
        Block barrel = block(5, Material.BARREL);
        for (int slot = 0; slot < 26; slot++) {
            inventory(barrel).setItem(slot, new ItemStack(Material.STONE, 64));
        }
        inventory(barrel).setItem(26, new ItemStack(Material.EMERALD, 60));

        List<ItemStack> rest = BlockInventories.add(barrel, List.of(new ItemStack(Material.EMERALD, 3),
                new ItemStack(Material.STONE, 10), new ItemStack(Material.EMERALD, 5),
                new ItemStack(Material.STONE, 4), new ItemStack(Material.EMERALD, 2)));

        assertEquals(List.of(new ItemStack(Material.STONE, 10), new ItemStack(Material.EMERALD, 4),
                new ItemStack(Material.STONE, 4), new ItemStack(Material.EMERALD, 2)), rest);
        assertEquals(64, inventory(barrel).getItem(26).getAmount());
    }

    private Block block(int x, Material material) {
        Block block = world.getBlockAt(x, 64, 0);
        block.setType(material);
        return block;
    }

    private static Inventory inventory(Block block) {
        return ((TileStateInventoryHolder) block.getState()).getInventory();
    }

    private static Payload.Slot slot(int index, Material material) {
        return new Payload.Slot(index, ItemBytes.serialize(new ItemStack(material)));
    }
}
