package gg.moonrise.hawkeye.core.service.capture;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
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
        // 150 times 60 kB: past the 8 MiB it remembers, each below the 64 KiB up to which it remembers an item.
        List<ItemStack> items = IntStream.range(0, 150).mapToObj(i -> filled(60_000, i)).toList();
        List<byte[]> first = items.stream().map(encoder::serialize).toList();
        assertTrue(first.stream().allMatch(bytes -> bytes.length <= 64 * 1024), first.getFirst().length + " bytes");
        assertTrue(first.stream().mapToInt(bytes -> bytes.length).sum() > 8 * 1024 * 1024);

        int remembered = 0;
        for (int i = 0; i < items.size(); i++) {
            byte[] again = encoder.serialize(items.get(i));
            assertArrayEquals(first.get(i), again);
            remembered += again == first.get(i) ? again.length : 0;
        }
        assertTrue(remembered > 0 && remembered <= 8 * 1024 * 1024, remembered + " bytes");

        ItemStack huge = filled(66_000, 0);
        byte[] bytes = encoder.serialize(huge);
        assertTrue(bytes.length > 64 * 1024);
        assertNotSame(bytes, encoder.serialize(huge), "one item never takes the room of many");
    }

    /** An item that holds so many bytes, which differ by the number. */
    private static ItemStack filled(int bytes, int number) {
        byte[] data = new byte[bytes];
        ByteBuffer.wrap(data).putInt(number);
        ItemStack item = new ItemStack(Material.DIAMOND_SWORD);
        item.editMeta(meta -> meta.getPersistentDataContainer()
                .set(new NamespacedKey("test", "data"), PersistentDataType.BYTE_ARRAY, data));
        return item;
    }

    private static ItemStack named(String name, int amount) {
        ItemStack item = new ItemStack(Material.DIAMOND_SWORD, amount);
        item.editMeta(meta -> meta.displayName(Component.text(name)));
        return item;
    }
}
