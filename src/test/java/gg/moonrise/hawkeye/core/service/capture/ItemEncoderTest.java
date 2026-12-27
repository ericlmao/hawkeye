package gg.moonrise.hawkeye.core.service.capture;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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
    public void moreItemsThanItRemembersKeepTheirOwnBytes() {
        ItemEncoder encoder = new ItemEncoder();
        // 200 times 60 kB: past the 8 MiB it remembers, each below the 64 KiB up to which it remembers an item.
        List<ItemStack> items = IntStream.range(0, 200).mapToObj(i -> named("x".repeat(60_000) + i, 1)).toList();
        int bytes = items.stream().mapToInt(item -> encoder.serialize(item).length).peek(length ->
                assertTrue(length <= 64 * 1024)).sum();
        assertTrue(bytes > 8 * 1024 * 1024);

        for (ItemStack item : List.of(items.getFirst(), items.getLast(), items.getFirst())) {
            assertArrayEquals(ItemBytes.serialize(item), encoder.serialize(item));
        }
    }

    private static ItemStack named(String name, int amount) {
        ItemStack item = new ItemStack(Material.DIAMOND_SWORD, amount);
        item.editMeta(meta -> meta.displayName(Component.text(name)));
        return item;
    }
}
