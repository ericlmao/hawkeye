package gg.moonrise.hawkeye.core.service.capture;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

public class ItemEncoderTest {

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aRememberedItemIsReusedOnlyForASimilarStackOfTheSameAmount() {
        ItemEncoder encoder = new ItemEncoder();
        ItemStack alpha = named("Alpha", 1);
        byte[] first = encoder.serialize(alpha);
        assertArrayEquals(ItemBytes.serialize(alpha), first);

        ItemStack others = named("Beta", 1);
        assertArrayEquals(ItemBytes.serialize(others), encoder.serialize(others), "another name");
        ItemStack three = named("Alpha", 3);
        assertArrayEquals(ItemBytes.serialize(three), encoder.serialize(three), "another amount");
        assertSame(first, encoder.serialize(named("Alpha", 1)), "a similar stack reuses the bytes");

        for (int i = 0; i < ItemEncoder.RECENT; i++) {
            encoder.serialize(named("Filler " + i, 1));
        }
        ItemStack again = named("Alpha", 1);
        byte[] forgotten = encoder.serialize(again);
        assertArrayEquals(first, forgotten);
        assertNotSame(first, forgotten, "only the last " + ItemEncoder.RECENT + " are remembered");
    }

    private static ItemStack named(String name, int amount) {
        ItemStack item = new ItemStack(Material.DIAMOND_SWORD, amount);
        item.editMeta(meta -> meta.displayName(Component.text(name)));
        return item;
    }
}
