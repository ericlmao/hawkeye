package gg.moonrise.hawkeye.core.service.importer.mapping.block;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.DyeColor;
import org.bukkit.FireworkEffect;
import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reads the compact form CoreProtect 25 writes {@code block.meta} in on DuckDB and ClickHouse; the other engines hold a
 * Java object stream. Both describe the same list: a banner's base colour and pattern maps, a shulker box's item maps
 * or a command. The format, version 1:
 *
 * <ul>
 * <li>{@code 'C' 'B'}, the version and the kind of block (1 command, 2 banner, 3 shulker box, 4 any list);</li>
 * <li>lengths and codes are unsigned LEB128 numbers, other whole numbers the same in zigzag form, fixed-width numbers
 * big-endian;</li>
 * <li>a string is a number whose two lowest bits tell what the rest is: 0 a UTF-8 length, 1 an index into
 * {@link #DICTIONARY}, 2 a length of text that follows {@code minecraft:}, 3 an index into the texts read so far;</li>
 * <li>any other value begins with its type, one byte ({@link #value}).</li>
 * </ul>
 *
 * <p>Nothing in a blob can name a class to load beyond an enum of the Bukkit and Paper API; a serialized object is only
 * rebuilt when the server has registered its alias for configuration serialization. A length never exceeds the bytes
 * that are left, so a broken blob cannot ask for memory.
 */
final class CompactBlockMeta {

    private static final int VERSION = 1;
    private static final int MAX_DEPTH = 64;
    private static final String MINECRAFT = "minecraft:";
    private static final String BUKKIT = "org.bukkit.";
    private static final String PAPER = "io.papermc.paper.";

    private static final int HAS_DATA_VERSION = 1;
    private static final int HAS_SCHEMA_VERSION = 1 << 1;
    private static final int HAS_LISTS = 1 << 2;
    private static final int HAS_MORE_OF_ITEM = 1 << 3;
    private static final int HAS_MORE = 1 << 4;

    private static final List<String> COLOURS = List.of("WHITE", "ORANGE", "MAGENTA", "LIGHT_BLUE", "YELLOW", "LIME",
            "PINK", "GRAY", "LIGHT_GRAY", "CYAN", "PURPLE", "BLUE", "BROWN", "GREEN", "RED", "BLACK");
    private static final List<String> FIREWORKS = List.of("BALL", "BALL_LARGE", "STAR", "CREEPER", "BURST");

    /** The texts version 1 has numbers for, in order. */
    private static final List<String> DICTIONARY = List.of("meta-type", "enchants", "repair-cost", "display-name",
            "Damage", "potion-type", "pattern", "stored-enchants", "color", "power", "material", "trim", "ALPHA",
            "BLUE", "GREEN", "RED", "flicker", "trail", "type", "map-id", "internal", "blockMaterial", "item-name",
            "unhandled", "pages", "author", "title", "generation", "lore", "custom-model-data", "unbreakable", "item-flags",
            "attribute-modifiers", "modifiers", "amount", "operation", "key", "slot", "facing", "base-color",
            "minecraft:unbreaking", "minecraft:mending", "minecraft:efficiency", "minecraft:silk_touch",
            "minecraft:protection", "minecraft:fortune", "minecraft:sharpness", "minecraft:looting",
            "minecraft:aqua_affinity", "minecraft:respiration", "minecraft:feather_falling", "minecraft:riptide",
            "minecraft:sweeping_edge", "minecraft:impaling", "minecraft:loyalty", "minecraft:power",
            "minecraft:channeling", "minecraft:smite", "minecraft:depth_strider", "minecraft:flame",
            "minecraft:luck_of_the_sea", "minecraft:lure", "minecraft:punch", "minecraft:thorns");

    private final byte @NotNull [] data;
    private final List<String> texts = new ArrayList<>();
    private final Set<String> known = new HashSet<>();
    private int position;

    private CompactBlockMeta(byte @NotNull [] data) {
        this.data = data;
    }

    /**
     * Whether a blob is in the compact form.
     *
     * @param meta the blob
     * @return {@code true} when it begins like one
     */
    static boolean matches(byte @NotNull [] meta) {
        return meta.length >= 2 && meta[0] == 'C' && meta[1] == 'B';
    }

    /**
     * Reads a blob.
     *
     * @param meta a blob that {@link #matches}
     * @return the list CoreProtect wrote
     * @throws IllegalArgumentException when it is damaged or of a later version
     */
    static @NotNull List<?> read(byte @NotNull [] meta) {
        CompactBlockMeta in = new CompactBlockMeta(meta);
        in.position = 2;
        int version = in.unsignedByte();
        if (version != VERSION) {
            throw new IllegalArgumentException("compact block data of version " + version);
        }
        int kind = in.unsignedByte();
        List<?> values = switch (kind) {
            case 1 -> in.commands();
            case 2 -> in.banner();
            case 3 -> in.items();
            case 4 -> in.value(1) instanceof List<?> list ? list : List.of();
            default -> throw new IllegalArgumentException("compact block data of kind " + kind);
        };
        if (in.position != meta.length) {
            throw new IllegalArgumentException("compact block data goes on after its end");
        }
        return values;
    }

    private @NotNull List<?> commands() {
        int size = length();
        List<String> commands = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            commands.add(text());
        }
        return commands;
    }

    private @NotNull List<?> banner() {
        List<Object> values = new ArrayList<>();
        values.add(colour());
        int size = length();
        for (int i = 0; i < size; i++) {
            Map<Object, Object> pattern = new LinkedHashMap<>();
            pattern.put("color", colour().name());
            pattern.put("pattern", text());
            if (unsignedByte() != 0) {
                pattern.putAll(mapValue(2));
            }
            values.add(pattern);
        }
        return values;
    }

    private @NotNull List<?> items() {
        int size = length();
        List<Object> items = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            items.add(item(0, 1, 1));
        }
        return items;
    }

    /** An item map: the item without its meta under one key, the lists that describe the meta under another. */
    private @NotNull Map<Object, Object> item(@NotNull Object itemKey, @NotNull Object listsKey, int depth) {
        requireDepth(depth);
        Map<Object, Object> item = new LinkedHashMap<>();
        item.put("id", text());
        item.put("count", Math.toIntExact(zigzag()));
        int flags = unsignedByte();
        if ((flags & HAS_DATA_VERSION) != 0) {
            item.put("DataVersion", Math.toIntExact(zigzag()));
        }
        if ((flags & HAS_SCHEMA_VERSION) != 0) {
            item.put("schema_version", Math.toIntExact(zigzag()));
        }
        if ((flags & HAS_MORE_OF_ITEM) != 0) {
            item.putAll(mapValue(depth + 1));
        }
        Map<Object, Object> stored = new LinkedHashMap<>();
        stored.put(itemKey, item);
        if ((flags & HAS_LISTS) != 0) {
            stored.put(listsKey, value(depth + 1));
        }
        if ((flags & HAS_MORE) != 0) {
            stored.putAll(mapValue(depth + 1));
        }
        return stored;
    }

    private @Nullable Object value(int depth) {
        requireDepth(depth);
        int type = unsignedByte();
        return switch (type) {
            case 0 -> null;
            case 1 -> false;
            case 2 -> true;
            case 3 -> Math.toIntExact(zigzag());
            case 4 -> text();
            case 5 -> list(depth);
            case 6 -> map(depth);
            case 7 -> (byte) unsignedByte();
            case 8 -> (short) Math.toIntExact(zigzag());
            case 9 -> zigzag();
            case 10 -> Float.intBitsToFloat((int) fixed(Integer.BYTES));
            case 11 -> Double.longBitsToDouble(fixed(Long.BYTES));
            case 12 -> switch (unsignedByte()) {
                case 0 -> Double.NaN;
                case 1 -> Double.POSITIVE_INFINITY;
                default -> Double.NEGATIVE_INFINITY;
            };
            case 13 -> new UUID(fixed(Long.BYTES), fixed(Long.BYTES));
            case 14 -> bytes(length());
            case 15 -> {
                int[] numbers = new int[length()];
                Arrays.setAll(numbers, i -> Math.toIntExact(zigzag()));
                yield numbers;
            }
            case 16 -> {
                long[] numbers = new long[length()];
                Arrays.setAll(numbers, i -> zigzag());
                yield numbers;
            }
            case 17 -> new LinkedHashSet<>(list(depth));
            case 18 -> colour();
            case 19 -> FireworkEffect.Type.valueOf(named(FIREWORKS));
            case 20 -> configured(text(), textMap(depth));
            case 21 -> constant(text(), text());
            case 22 -> 0.0;
            case 23 -> 1.0;
            case 24 -> (double) zigzag();
            case 25 -> (double) Float.intBitsToFloat((int) fixed(Integer.BYTES));
            case 26 -> item(0, 1, depth);
            case 27 -> item("0", "1", depth);
            default -> throw new IllegalArgumentException("compact block data has no value type " + type);
        };
    }

    private @NotNull List<Object> list(int depth) {
        int size = length();
        // Not made for so many: lists nested in each other could each claim all the bytes that are left.
        List<Object> values = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            values.add(value(depth + 1));
        }
        return values;
    }

    private @NotNull Map<Object, Object> map(int depth) {
        int size = length();
        Map<Object, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < size; i++) {
            Object key = value(depth + 1);
            values.put(key, value(depth + 1));
        }
        return values;
    }

    private @NotNull Map<String, Object> textMap(int depth) {
        int size = length();
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < size; i++) {
            String key = text();
            values.put(key, value(depth + 1));
        }
        return values;
    }

    private @NotNull Map<?, ?> mapValue(int depth) {
        if (value(depth) instanceof Map<?, ?> map) {
            return map;
        }
        throw new IllegalArgumentException("compact block data lacks a map");
    }

    /** A serialized object, or its map when the server does not know it or cannot rebuild it. */
    private static @NotNull Object configured(@NotNull String alias, @NotNull Map<String, Object> values) {
        Class<? extends ConfigurationSerializable> type = ConfigurationSerialization.getClassByAlias(alias);
        if (type == null) {
            return values;
        }
        ConfigurationSerializable object = ConfigurationSerialization.deserializeObject(values, type);
        return object == null ? values : object;
    }

    /** An enum constant of the server's API, or its name when the server has none by it. */
    private static @NotNull Object constant(@NotNull String typeName, @NotNull String name) {
        String qualified = typeName.startsWith(PAPER) ? typeName : BUKKIT + typeName;
        try {
            Class<?> type = Class.forName(qualified, false, ConfigurationSerializable.class.getClassLoader());
            Object[] constants = type.getEnumConstants();
            return constants == null ? name : Arrays.stream(constants)
                    .filter(constant -> ((Enum<?>) constant).name().equals(name)).findFirst().orElse(name);
        } catch (ClassNotFoundException | LinkageError e) {
            return name;
        }
    }

    private @NotNull DyeColor colour() {
        return DyeColor.valueOf(named(COLOURS));
    }

    private @NotNull String named(@NotNull List<String> names) {
        return at(names, unsignedByte());
    }

    private @NotNull String text() {
        long code = unsigned();
        long value = code >>> 2;
        return switch ((int) (code & 3)) {
            case 1 -> at(DICTIONARY, value);
            case 3 -> at(texts, value);
            case 2 -> remember(MINECRAFT + utf8(value));
            default -> remember(utf8(value));
        };
    }

    private @NotNull String remember(@NotNull String text) {
        if (!text.isEmpty() && known.add(text)) {
            texts.add(text);
        }
        return text;
    }

    private @NotNull String utf8(long size) {
        return new String(bytes(within(size)), StandardCharsets.UTF_8);
    }

    private static @NotNull String at(@NotNull List<String> names, long index) {
        if (index < 0 || index >= names.size()) {
            throw new IllegalArgumentException("compact block data names entry " + index + " of " + names.size());
        }
        return names.get((int) index);
    }

    private byte @NotNull [] bytes(int size) {
        byte[] bytes = Arrays.copyOfRange(data, position, position + size);
        position += size;
        return bytes;
    }

    /** A length: of bytes or of values, which take a byte each at least. */
    private int length() {
        return within(unsigned());
    }

    private int within(long size) {
        if (size < 0 || size > data.length - position) {
            throw new IllegalArgumentException("compact block data ends early");
        }
        return (int) size;
    }

    private long zigzag() {
        long value = unsigned();
        return value >>> 1 ^ -(value & 1);
    }

    private long unsigned() {
        long value = 0;
        for (int shift = 0; shift < Long.SIZE; shift += 7) {
            int next = unsignedByte();
            value |= (long) (next & 0x7f) << shift;
            if (next < 0x80) {
                return value;
            }
        }
        throw new IllegalArgumentException("compact block data has a number without an end");
    }

    private long fixed(int size) {
        long value = 0;
        for (int i = 0; i < size; i++) {
            value = value << Byte.SIZE | unsignedByte();
        }
        return value;
    }

    private int unsignedByte() {
        within(1);
        return Byte.toUnsignedInt(data[position++]);
    }

    private static void requireDepth(int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("compact block data is nested too deep");
        }
    }
}
