package gg.moonrise.hawkeye.core.service.capture;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import java.util.List;
import java.util.stream.IntStream;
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
    public void aStackGetsItsOwnBytesAfterAnotherNameOrAmountAndASimilarOneTheSame() {
        ItemEncoder encoder = new ItemEncoder();
        ItemStack alpha = named("Alpha", 1);
        byte[] first = encoder.serialize(alpha);
        assertArrayEquals(ItemBytes.serialize(alpha), first);

        ItemStack others = named("Beta", 1);
        assertArrayEquals(ItemBytes.serialize(others), encoder.serialize(others), "another name");
        ItemStack three = named("Alpha", 3);
        assertArrayEquals(ItemBytes.serialize(three), encoder.serialize(three), "another amount");
        assertArrayEquals(first, encoder.serialize(named("Alpha", 1)), "a similar stack");
    }

    @Test
    public void itRemembersNoMoreThanItsShareOfMemoryAndForgottenItemsKeepTheirOwnBytes() {
        ItemEncoder encoder = new ItemEncoder();
        // 200 times 60 kB: past the 8 MiB it remembers, each below the 64 KiB up to which it remembers an item.
        List<ItemStack> items = IntStream.range(0, 200).mapToObj(i -> named("x".repeat(60_000) + i, 1)).toList();
        List<byte[]> first = items.stream().map(encoder::serialize).toList();
        assertTrue(first.stream().allMatch(bytes -> bytes.length <= 64 * 1024));
        assertTrue(first.stream().mapToInt(bytes -> bytes.length).sum() > 8 * 1024 * 1024);

        int remembered = 0;
        for (int i = 0; i < items.size(); i++) {
            byte[] again = encoder.serialize(items.get(i));
            assertArrayEquals(first.get(i), again);
            remembered += again == first.get(i) ? again.length : 0;
        }
        assertTrue(remembered > 0 && remembered <= 8 * 1024 * 1024, remembered + " bytes");

        ItemStack huge = named("x".repeat(65_000) + "y".repeat(1_000), 1);
        assertNotSame(encoder.serialize(huge), encoder.serialize(huge), "one item never takes the room of many");
    }

    private static ItemStack named(String name, int amount) {
        ItemStack item = new ItemStack(Material.DIAMOND_SWORD, amount);
        item.editMeta(meta -> meta.displayName(Component.text(name)));
        return item;
    }
}
