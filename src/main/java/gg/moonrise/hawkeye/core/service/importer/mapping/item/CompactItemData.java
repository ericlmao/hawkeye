package gg.moonrise.hawkeye.core.service.importer.mapping.item;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.FireworkEffect;
import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reads the compact item payload of the {@code ericlmao/CoreProtect} fork ({@code container.metadata},
 * {@code entity_container.metadata} and {@code item.data} on SQLite): the same tree of lists, maps,
 * strings and numbers upstream CoreProtect writes as a Java object stream
 * ({@code ItemMetaHandler.serialize}, read by {@link ItemExtras}), in the fork's own binary form
 * ({@code BlockMetaCodec.encodeItemData}). A payload starts with {@code 'C' 'I'} and a version byte; then
 * one value, each a tag byte and its body. Strings are a varint whose low two bits say what follows: a
 * literal, an entry of a fixed word list, a literal after {@code minecraft:}, or a reference to an earlier
 * literal of this payload.
 *
 * <p>Decode only, and not as strict as the fork: it does not insist on the canonical encoding. A value
 * that was {@code ConfigurationSerializable} is rebuilt by the server, and only as one of the server's own
 * classes (never a plugin's); an enum only as one of {@code org.bukkit}'s.
 */
public final class CompactItemData {

    /** The largest payload read, as in the fork. */
    public static final int MAX_BYTES = 32 * 1024 * 1024;

    private static final int VERSION = 1;
    private static final int MAX_DEPTH = 64;
    private static final int MAX_ENTRIES = 4 * 1024 * 1024;

    private static final int ITEM_DATA_VERSION = 1;
    private static final int ITEM_SCHEMA_VERSION = 1 << 1;
    private static final int ITEM_METADATA = 1 << 2;
    private static final int ITEM_BASE_EXTENSIONS = 1 << 3;
    private static final int ITEM_EXTENSIONS = 1 << 4;

    private static final int STRING_WORD = 1;
    private static final int STRING_MINECRAFT = 2;
    private static final int STRING_REFERENCE = 3;
    private static final String MINECRAFT = "minecraft:";
    private static final String BUKKIT = "org.bukkit.";
    private static final String REMOVED_FOOD_EFFECT = "FoodEffect";

    private static final List<String> DYE_COLORS = List.of("WHITE", "ORANGE", "MAGENTA", "LIGHT_BLUE", "YELLOW",
            "LIME", "PINK", "GRAY", "LIGHT_GRAY", "CYAN", "PURPLE", "BLUE", "BROWN", "GREEN", "RED", "BLACK");
    private static final List<String> FIREWORK_TYPES = List.of("BALL", "BALL_LARGE", "STAR", "CREEPER", "BURST");

    /** The fork's fixed word list ({@code BlockMetaCodec.STRING_DICTIONARY}); the order is the format. */
    public static final List<String> WORDS = List.of("meta-type", "enchants", "repair-cost", "display-name",
            "Damage", "potion-type", "pattern", "stored-enchants", "color", "power", "material", "trim", "ALPHA",
            "BLUE", "GREEN", "RED", "flicker", "trail", "type", "map-id", "internal", "blockMaterial", "item-name",
            "unhandled", "pages", "author", "title", "generation", "lore", "custom-model-data", "unbreakable",
            "item-flags", "attribute-modifiers", "modifiers", "amount", "operation", "key", "slot", "facing",
            "base-color", "minecraft:unbreaking", "minecraft:mending", "minecraft:efficiency",
            "minecraft:silk_touch", "minecraft:protection", "minecraft:fortune", "minecraft:sharpness",
            "minecraft:looting", "minecraft:aqua_affinity", "minecraft:respiration", "minecraft:feather_falling",
            "minecraft:riptide", "minecraft:sweeping_edge", "minecraft:impaling", "minecraft:loyalty",
            "minecraft:power", "minecraft:channeling", "minecraft:smite", "minecraft:depth_strider",
            "minecraft:flame", "minecraft:luck_of_the_sea", "minecraft:lure", "minecraft:punch",
            "minecraft:thorns");
    private static final Set<String> WORD_SET = Set.copyOf(WORDS);

    private CompactItemData() {
    }

    /**
     * Whether a payload is in this format.
     *
     * @param data the payload
     * @return {@code true} when it starts with {@code 'C' 'I'}
     */
    public static boolean encoded(byte @NotNull [] data) {
        return data.length >= 2 && data[0] == 'C' && data[1] == 'I';
    }

    /**
     * Decodes a payload.
     *
     * @param data a payload for which {@link #encoded} holds
     * @return the tree: lists, maps, strings, boxed numbers and what the server rebuilt
     * @throws IllegalArgumentException when the payload is too large, malformed or names a type this
     *                                  server does not have
     */
    public static @Nullable Object decode(byte @NotNull [] data) {
        if (data.length > MAX_BYTES) {
            throw new IllegalArgumentException("a compact item payload of " + data.length + " bytes is too large");
        }
        Input input = new Input(data);
        try {
            if (input.unsigned() != 'C' || input.unsigned() != 'I') {
                throw new IllegalArgumentException("not a compact item payload");
            }
            int version = input.unsigned();
            if (version != VERSION) {
                throw new IllegalArgumentException("unsupported compact item payload version " + version);
            }
            Object value = input.value(1);
            if (input.position != data.length) {
                throw new IllegalArgumentException("a compact item payload has trailing bytes");
            }
            return value;
        } catch (IndexOutOfBoundsException | NegativeArraySizeException e) {
            throw new IllegalArgumentException("a compact item payload ends early", e);
        }
    }

    private static @NotNull Object configuration(@NotNull String alias, @NotNull Map<String, Object> serialized) {
        Class<? extends ConfigurationSerializable> type = ConfigurationSerialization.getClassByAlias(alias);
        if (type == null) {
            if (REMOVED_FOOD_EFFECT.equals(alias)) {
                return serialized;
            }
            throw new IllegalArgumentException("unknown configuration-serializable type " + alias);
        }
        if (!platform(type)) {
            throw new IllegalArgumentException("disallowed configuration-serializable type " + type.getName());
        }
        try {
            Object result = ConfigurationSerialization.deserializeObject(serialized, type);
            if (result == null) {
                throw new IllegalArgumentException("the server cannot rebuild a " + alias);
            }
            return result;
        } catch (RuntimeException | LinkageError e) {
            throw new IllegalArgumentException("the server cannot rebuild a " + alias + ": " + e, e);
        }
    }

    /** Whether a class is the server's own: loaded with the Bukkit API or with the server implementation. */
    private static boolean platform(@NotNull Class<?> type) {
        ClassLoader loader = type.getClassLoader();
        return loader == ConfigurationSerializable.class.getClassLoader()
                || Bukkit.getServer() != null && loader == Bukkit.getServer().getClass().getClassLoader();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static @NotNull Object enumValue(@NotNull String className, @NotNull String name) {
        String qualified = BUKKIT + className;
        try {
            Class<?> type = Class.forName(qualified, false, ConfigurationSerializable.class.getClassLoader());
            if (!type.isEnum() || qualified.startsWith("org.bukkit.craftbukkit.")) {
                throw new IllegalArgumentException("disallowed enum " + qualified);
            }
            return Enum.valueOf((Class<? extends Enum>) type, name);
        } catch (ClassNotFoundException | LinkageError e) {
            throw new IllegalArgumentException("unknown enum " + qualified, e);
        }
    }

    /** A cursor over one payload, with the literals read so far for references to them. */
    private static final class Input {

        private final byte[] data;
        private final List<String> literals = new ArrayList<>();
        private final Set<String> seen = new LinkedHashSet<>();
        private int position;

        private Input(byte @NotNull [] data) {
            this.data = data;
        }

        private @Nullable Object value(int depth) {
            if (depth > MAX_DEPTH) {
                throw new IllegalArgumentException("a compact item payload is nested too deeply");
            }
            int tag = unsigned();
            return switch (tag) {
                case 0 -> null;
                case 1 -> false;
                case 2 -> true;
                case 3 -> Math.toIntExact(zigzag());
                case 4 -> string();
                case 5 -> list(depth);
                case 6 -> map(depth);
                case 7 -> (byte) unsigned();
                case 8 -> (short) zigzag();
                case 9 -> zigzag();
                case 10 -> Float.intBitsToFloat(fixedInt());
                case 11 -> Double.longBitsToDouble(fixedLong());
                case 12 -> specialDouble();
                case 13 -> new UUID(fixedLong(), fixedLong());
                case 14 -> bytes(length(data.length));
                case 15 -> intArray();
                case 16 -> longArray();
                case 17 -> new LinkedHashSet<>(list(depth));
                case 18 -> DyeColor.valueOf(named(DYE_COLORS, "dye colour"));
                case 19 -> FireworkEffect.Type.valueOf(named(FIREWORK_TYPES, "firework type"));
                case 20 -> configuration(string(), stringMap(depth));
                case 21 -> enumValue(string(), string());
                case 22 -> 0.0D;
                case 23 -> 1.0D;
                case 24 -> (double) zigzag();
                case 25 -> (double) Float.intBitsToFloat(fixedInt());
                case 26 -> item(false, depth);
                case 27 -> item(true, depth);
                default -> throw new IllegalArgumentException("unknown compact item value tag " + tag);
            };
        }

        private @NotNull List<Object> list(int depth) {
            int length = length(MAX_ENTRIES);
            List<Object> values = new ArrayList<>(Math.min(length, 1024));
            for (int index = 0; index < length; index++) {
                values.add(value(depth + 1));
            }
            return values;
        }

        private @NotNull Map<Object, Object> map(int depth) {
            int length = length(MAX_ENTRIES);
            Map<Object, Object> values = new LinkedHashMap<>(Math.min(length, 1024));
            for (int index = 0; index < length; index++) {
                Object key = value(depth + 1);
                values.put(key, value(depth + 1));
            }
            return values;
        }

        private @NotNull Map<String, Object> stringMap(int depth) {
            int length = length(MAX_ENTRIES);
            Map<String, Object> values = new LinkedHashMap<>(Math.min(length, 1024));
            for (int index = 0; index < length; index++) {
                String key = string();
                values.put(key, value(depth + 1));
            }
            return values;
        }

        /**
         * An item inside another (a bundle's or a crossbow's): {@code ItemStack#serialize()} without its meta
         * under {@code 0} and its own lists under {@code 1}, keyed by strings or, in the older form, integers.
         */
        private @NotNull Map<Object, Object> item(boolean stringKeys, int depth) {
            if (depth > MAX_DEPTH) {
                throw new IllegalArgumentException("a compact item payload is nested too deeply");
            }
            Map<Object, Object> base = new LinkedHashMap<>();
            base.put("id", string());
            base.put("count", Math.toIntExact(zigzag()));
            int flags = unsigned();
            if ((flags & ITEM_DATA_VERSION) != 0) {
                base.put("DataVersion", Math.toIntExact(zigzag()));
            }
            if ((flags & ITEM_SCHEMA_VERSION) != 0) {
                base.put("schema_version", Math.toIntExact(zigzag()));
            }
            if ((flags & ITEM_BASE_EXTENSIONS) != 0) {
                extensions(depth).forEach(base::putIfAbsent);
            }
            Map<Object, Object> item = new LinkedHashMap<>();
            item.put(stringKeys ? "0" : (Object) 0, base);
            if ((flags & ITEM_METADATA) != 0) {
                item.put(stringKeys ? "1" : (Object) 1, value(depth + 1));
            }
            if ((flags & ITEM_EXTENSIONS) != 0) {
                extensions(depth).forEach(item::putIfAbsent);
            }
            return item;
        }

        private @NotNull Map<?, ?> extensions(int depth) {
            if (!(value(depth + 1) instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("compact item extensions are not a map");
            }
            return map;
        }

        private @NotNull String string() {
            long code = varint();
            int kind = (int) (code & 3);
            long value = code >>> 2;
            if (kind == STRING_WORD) {
                if (value >= WORDS.size()) {
                    throw new IllegalArgumentException("unknown compact item word " + value);
                }
                return WORDS.get((int) value);
            }
            if (kind == STRING_REFERENCE) {
                if (value >= literals.size()) {
                    throw new IllegalArgumentException("unknown compact item string reference " + value);
                }
                return literals.get((int) value);
            }
            if (value > data.length - position) {
                throw new IllegalArgumentException("a compact item string exceeds the payload");
            }
            String text = utf8((int) value);
            String result = kind == STRING_MINECRAFT ? MINECRAFT + text : text;
            // The fork numbers each distinct literal once, in the order they first appear; never a word.
            if (!result.isEmpty() && !WORD_SET.contains(result) && seen.add(result)) {
                literals.add(result);
            }
            return result;
        }

        private @NotNull String utf8(int length) {
            try {
                String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(data, position, length)).toString();
                position += length;
                return text;
            } catch (CharacterCodingException e) {
                throw new IllegalArgumentException("a compact item string is not UTF-8", e);
            }
        }

        private @NotNull String named(@NotNull List<String> names, @NotNull String what) {
            int index = unsigned();
            if (index >= names.size()) {
                throw new IllegalArgumentException("unknown compact item " + what + " " + index);
            }
            return names.get(index);
        }

        private double specialDouble() {
            return switch (unsigned()) {
                case 0 -> Double.NaN;
                case 1 -> Double.POSITIVE_INFINITY;
                case 2 -> Double.NEGATIVE_INFINITY;
                default -> throw new IllegalArgumentException("unknown compact item special double");
            };
        }

        private int @NotNull [] intArray() {
            int[] values = new int[length(MAX_ENTRIES)];
            for (int index = 0; index < values.length; index++) {
                values[index] = Math.toIntExact(zigzag());
            }
            return values;
        }

        private long @NotNull [] longArray() {
            long[] values = new long[length(MAX_ENTRIES)];
            for (int index = 0; index < values.length; index++) {
                values[index] = zigzag();
            }
            return values;
        }

        private byte @NotNull [] bytes(int length) {
            if (length > data.length - position) {
                throw new IllegalArgumentException("a compact item byte array exceeds the payload");
            }
            byte[] value = new byte[length];
            System.arraycopy(data, position, value, 0, length);
            position += length;
            return value;
        }

        private int length(int most) {
            long value = varint();
            if (value < 0 || value > most) {
                throw new IllegalArgumentException("a compact item collection of " + value + " entries is too large");
            }
            return (int) value;
        }

        private int unsigned() {
            return data[position++] & 0xFF;
        }

        private int fixedInt() {
            return unsigned() << 24 | unsigned() << 16 | unsigned() << 8 | unsigned();
        }

        private long fixedLong() {
            return (long) fixedInt() << 32 | fixedInt() & 0xFFFFFFFFL;
        }

        private long zigzag() {
            long value = varint();
            return (value >>> 1) ^ -(value & 1);
        }

        private long varint() {
            long value = 0;
            for (int shift = 0; shift < 70; shift += 7) {
                int current = unsigned();
                value |= (long) (current & 0x7F) << shift;
                if ((current & 0x80) == 0) {
                    return value;
                }
            }
            throw new IllegalArgumentException("a compact item number is too long");
        }
    }
}
