package gg.moonrise.hawkeye.core.service.importer.mapping.item;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.DyeColor;
import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Writes the compact item payload of the {@code ericlmao/CoreProtect} fork the way its
 * {@code BlockMetaCodec.encodeItemData} does, for the values the tests use: a string is a word of the fixed
 * list, a reference to an earlier literal, a literal after {@code minecraft:} or a plain literal.
 */
public final class CompactItemWriter {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final List<String> literals = new ArrayList<>();

    private CompactItemWriter() {
    }

    /**
     * A payload.
     *
     * @param root the tree: lists, maps, strings, integers, longs, doubles, booleans, dye colours, other
     *             {@code org.bukkit} enums, configuration-serializable values and {@link Contained} items
     * @return the bytes
     */
    public static byte @NotNull [] payload(@Nullable Object root) {
        CompactItemWriter writer = new CompactItemWriter();
        writer.out.write('C');
        writer.out.write('I');
        writer.out.write(1);
        writer.value(root);
        return writer.out.toByteArray();
    }

    private void value(@Nullable Object value) {
        switch (value) {
            case null -> out.write(0);
            case Boolean flag -> out.write(flag ? 2 : 1);
            case Integer number -> {
                out.write(3);
                zigzag(number);
            }
            case Long number -> {
                out.write(9);
                zigzag(number);
            }
            case Double number -> {
                out.write(11);
                long bits = Double.doubleToLongBits(number);
                for (int shift = 56; shift >= 0; shift -= 8) {
                    out.write((int) (bits >>> shift));
                }
            }
            case String text -> {
                out.write(4);
                string(text);
            }
            case List<?> list -> {
                out.write(5);
                varint(list.size());
                list.forEach(this::value);
            }
            case Map<?, ?> map -> {
                out.write(6);
                varint(map.size());
                map.forEach((key, entry) -> {
                    value(key);
                    value(entry);
                });
            }
            case DyeColor colour -> {
                out.write(18);
                out.write(colour.ordinal());
            }
            case Enum<?> constant -> {
                out.write(21);
                string(constant.getDeclaringClass().getName().substring("org.bukkit.".length()));
                string(constant.name());
            }
            case ConfigurationSerializable serializable -> {
                out.write(20);
                string(ConfigurationSerialization.getAlias(serializable.getClass()));
                Map<String, Object> serialized = serializable.serialize();
                varint(serialized.size());
                serialized.forEach((key, entry) -> {
                    string(key);
                    value(entry);
                });
            }
            case Contained item -> {
                out.write(27);
                string(item.id());
                zigzag(item.count());
                out.write(1 << 2);
                value(item.lists());
            }
            default -> throw new IllegalArgumentException("no compact form for " + value.getClass());
        }
    }

    private void string(@NotNull String text) {
        int word = CompactItemData.WORDS.indexOf(text);
        int reference = literals.indexOf(text);
        if (word >= 0) {
            varint((long) word << 2 | 1);
            return;
        }
        if (reference >= 0) {
            varint((long) reference << 2 | 3);
            return;
        }
        boolean minecraft = text.startsWith("minecraft:") && text.length() > "minecraft:".length();
        byte[] bytes = (minecraft ? text.substring("minecraft:".length()) : text).getBytes(StandardCharsets.UTF_8);
        varint((long) bytes.length << 2 | (minecraft ? 2 : 0));
        out.writeBytes(bytes);
        if (!text.isEmpty()) {
            literals.add(text);
        }
    }

    private void zigzag(long value) {
        varint((value << 1) ^ (value >> 63));
    }

    private void varint(long value) {
        long rest = value;
        while ((rest & ~0x7FL) != 0) {
            out.write((int) (rest & 0x7F | 0x80));
            rest >>>= 7;
        }
        out.write((int) rest);
    }

    /**
     * An item inside another, in the fork's string-keyed form.
     *
     * @param id    the item id
     * @param count the count
     * @param lists the item's own lists
     */
    public record Contained(@NotNull String id, int count, @NotNull Object lists) {
    }
}
