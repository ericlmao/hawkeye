package gg.moonrise.hawkeye.core.service.capture.block;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.DeferredPayload;
import gg.moonrise.hawkeye.core.service.capture.ItemEncoder;
import gg.moonrise.hawkeye.core.service.capture.container.PlayerContentsTest;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignSides;
import gg.moonrise.hawkeye.entity.payload.SignStyle;
import gg.moonrise.hawkeye.support.WaxableSign;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

public class BlockContentsTest {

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
    public void aContainerKeepsItsNonEmptySlots() {
        Block block = world.getBlockAt(0, 64, 0);
        block.setType(Material.CHEST);
        ItemStack diamonds = new ItemStack(Material.DIAMOND, 5);
        Inventory chest = ((Chest) block.getState()).getInventory();
        chest.setItem(3, diamonds);
        chest.setItem(7, PlayerContentsTest.unserializable());

        byte[] fiveDiamonds = ItemBytes.serialize(diamonds);

        DeferredPayload contents = BlockContents.of(block).orElseThrow();
        // The writer serializes the copies later; the stacks have changed by then.
        diamonds.setAmount(1);
        chest.getItem(3).setAmount(1);
        Payload.Inventory inventory = (Payload.Inventory) built(contents);
        assertEquals(1, inventory.slots().size(), "the slot that cannot be serialized is left out, the rest kept");
        assertEquals(3, inventory.slots().getFirst().index());
        assertArrayEquals(fiveDiamonds, inventory.slots().getFirst().item());

        Block empty = world.getBlockAt(1, 64, 0);
        empty.setType(Material.BARREL);
        assertTrue(BlockContents.of(empty).isEmpty(), "an empty container");
        empty.setType(Material.STONE);
        assertTrue(BlockContents.of(empty).isEmpty(), "a plain block");
    }

    @Test
    public void aSignKeepsItsTextAsJsonBeforeAndNothingAfter() {
        Block block = WaxableSign.at(world.getBlockAt(0, 64, 0), Material.OAK_SIGN);
        assertTrue(BlockContents.of(block).isEmpty(), "a blank sign has no contents");
        Component line = Component.text("Keep out", NamedTextColor.RED);
        ((Sign) block.getState()).getSide(Side.FRONT).line(1, line);

        Payload.Sign sign = (Payload.Sign) built(BlockContents.of(block).orElseThrow());
        String json = GsonComponentSerializer.gson().serialize(line);
        String empty = GsonComponentSerializer.gson().serialize(Component.empty());
        assertEquals(List.of(empty, json, empty, empty), sign.before().front());
        assertEquals(List.of(), sign.before().back());
        assertEquals(SignSides.EMPTY, sign.after());

        Block backOnly = WaxableSign.at(world.getBlockAt(1, 64, 0), Material.OAK_SIGN);
        ((Sign) backOnly.getState()).getSide(Side.BACK).line(0, Component.text("Hello"));
        Payload.Sign back = (Payload.Sign) built(BlockContents.of(backOnly).orElseThrow(() ->
                new AssertionError("a sign with text on its back only has contents")));
        assertEquals(List.of(), back.before().front());
        assertEquals(4, back.before().back().size());
        assertEquals(SignStyle.PLAIN, back.style());

        Block blank = WaxableSign.at(world.getBlockAt(2, 64, 0), Material.OAK_SIGN);
        Sign dyed = (Sign) blank.getState();
        dyed.getSide(Side.FRONT).setColor(DyeColor.LIGHT_BLUE);
        dyed.getSide(Side.BACK).setGlowingText(true);
        dyed.setWaxed(true);
        dyed.update(true, false);
        assertEquals(new Payload.Sign(SignSides.EMPTY, SignSides.EMPTY,
                new SignStyle("light_blue", false, "black", true, true)),
                built(BlockContents.of(blank).orElseThrow(() -> new AssertionError("a dyed sign without text"))));
    }

    private static Payload built(DeferredPayload contents) {
        return PayloadCodec.decode(contents.encoded(new ItemEncoder()));
    }
}
