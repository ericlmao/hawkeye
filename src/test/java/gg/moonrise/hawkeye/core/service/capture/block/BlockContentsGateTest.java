package gg.moonrise.hawkeye.core.service.capture.block;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.inventory.BlockInventoryHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** {@link BlockContents#canHoldContents}, which lets a break skip reading the state of most blocks. */
public class BlockContentsGateTest {

    private ServerMock server;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    /** No placed block whose state holds items or sign text is ever skipped, for any block material. */
    @Test
    public void everyMaterialWhosePlacedStateHoldsContentsCanHoldThem() {
        World world = server.addSimpleWorld("world");
        Block block = world.getBlockAt(0, 64, 0);
        List<Material> skipped = new ArrayList<>();
        int holding = 0;
        for (Material material : Material.values()) {
            if (material.isLegacy() || !material.isBlock() || material.isAir()) {
                continue;
            }
            block.setType(material);
            BlockState state = block.getState(false);
            if (state instanceof Sign || state instanceof BlockInventoryHolder) {
                holding++;
                if (!BlockContents.canHoldContents(material)) {
                    skipped.add(material);
                }
            }
        }
        assertTrue(skipped.isEmpty(), "skipped " + skipped);
        assertTrue(holding > 50, holding + " materials hold contents");
        assertTrue(!BlockContents.canHoldContents(Material.STONE) && !BlockContents.canHoldContents(Material.DIRT));
    }
}
