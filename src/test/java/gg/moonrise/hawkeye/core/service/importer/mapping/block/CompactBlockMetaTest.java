package gg.moonrise.hawkeye.core.service.importer.mapping.block;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.FireworkEffect;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;

/** The compact form of {@code block.meta}, read from what CoreProtect 25's own {@code BlockMetaCodec} wrote. */
public class CompactBlockMetaTest {

    /** A list with a value of every type, and every way to write a text. */
    private static final byte[] EVERY_TYPE = HexFormat.of().parseHex("434201040525000102030903d804041857c3b6726c6404710416737469636b040304a1010407040005020302047106020304"
            + "040462040461030207fd08d704098080808080400a3fc000000b3fb999999999999a0c000c010c021617180d19402000000d"
            + "0000000000000001800000000000000a0e0201ff0f0201e0c5081002018080808080021101040478120813041414436f6c6f"
            + "72043103fe033503ac013903683d0324155c696e76656e746f72792e45717569706d656e74536c6f74204f46465f48414e44"
            + "1a070607ba4102050105010601047104047a1b07021fba410206010428636f6d706f6e656e7473060104046b040476050006"
            + "010495010308");

    @Test
    public void everyValueReadsBackAsCoreProtectWroteIt() {
        List<?> values = CompactBlockMeta.read(EVERY_TYPE);

        assertEquals(37, values.size());
        assertEquals(Arrays.asList(null, false, true, -5, 300, "Wörld", "lore", "minecraft:stick", "Wörld",
                "minecraft:unbreaking", "minecraft:stick", "", List.of(1, "lore"), Map.of("a", 1, 2, "b"), (byte) -3,
                (short) -300, 1L << 40, 1.5f, 0.1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0,
                1.0, -7.0, 2.5, UUID.fromString("00000000-0000-0001-8000-00000000000a")), values.subList(0, 27));
        assertArrayEquals(new byte[] {1, -1}, (byte[]) values.get(27));
        assertArrayEquals(new int[] {-1, 70_000}, (int[]) values.get(28));
        assertArrayEquals(new long[] {-1, 1L << 35}, (long[]) values.get(29));
        assertEquals(List.of(Set.of("x"), DyeColor.LIGHT_GRAY, FireworkEffect.Type.BURST, Color.fromRGB(0x123456),
                EquipmentSlot.OFF_HAND), values.subList(30, 35));
        Map<String, Object> sticks = Map.of("id", "minecraft:stick", "count", 3, "DataVersion", 4189,
                "schema_version", 1);
        assertEquals(Map.of(0, sticks, 1, List.of(List.of(Map.of("lore", "z")))), values.get(35));
        assertEquals(Map.of("0", Map.of("id", "minecraft:stick", "count", 1, "DataVersion", 4189, "schema_version", 1,
                "components", Map.of("k", "v")), "1", List.of(), "slot", 4), values.get(36));
        assertEquals(List.of("say hello world"), CompactBlockMeta.read(HexFormat.of().parseHex(
                "43420101013c7361792068656c6c6f20776f726c64")));
    }

    @Test
    public void aDamagedBlobFailsInsteadOfReadingOnOrAskingForMemory() {
        for (int length = 4; length < EVERY_TYPE.length; length++) {
            byte[] cut = Arrays.copyOf(EVERY_TYPE, length);
            assertThrows(IllegalArgumentException.class, () -> CompactBlockMeta.read(cut), "cut to " + length);
        }
        byte[] longer = Arrays.copyOf(EVERY_TYPE, EVERY_TYPE.length + 1);
        assertThrows(IllegalArgumentException.class, () -> CompactBlockMeta.read(longer));
        // A long array of two billion entries, and lists inside lists without an end.
        assertThrows(IllegalArgumentException.class, () -> CompactBlockMeta.read(HexFormat.of().parseHex(
                "4342010410ffffffff07")));
        byte[] nested = new byte[10_000];
        for (int i = 4; i < nested.length; i += 2) {
            nested[i] = 5;
            nested[i + 1] = 1;
        }
        System.arraycopy(EVERY_TYPE, 0, nested, 0, 4);
        assertThrows(IllegalArgumentException.class, () -> CompactBlockMeta.read(nested));
    }
}
