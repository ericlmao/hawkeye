package gg.moonrise.hawkeye.util.serialize;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import gg.moonrise.hawkeye.util.nbt.NbtGzip;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import gg.moonrise.hawkeye.util.text.SearchText;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * The names and lore of a stored item and of the items inside it, read straight from its NBT bytes for item
 * searches ({@code name:}, {@code lore:}). A search reads thousands of items per segment, so this walks the
 * bytes once without building a tag tree: it skips every entry it does not need and decodes only the
 * strings of the components it reads.
 *
 * <p>Read from the item's {@code components} (the raw NBT of {@code ItemStack#serializeAsBytes},
 * {@link ItemBytes}): {@code minecraft:custom_name} and {@code minecraft:item_name} (names),
 * {@code minecraft:lore} (one line per element), and the items inside {@code minecraft:container} (shulker
 * boxes), {@code minecraft:bundle_contents} and {@code minecraft:charged_projectiles}. A text component is a
 * string (plain text from Minecraft 1.21.5, the JSON form before), a list (the elements in order) or a
 * compound ({@code text}, then {@code extra}); its plain text is what the search sees, normalized
 * ({@link SearchText#normalize}). Malformed bytes end the walk: what was read before is kept, nothing is
 * thrown.
 *
 * <p>An instance remembers the plain text of the string components it has read (at most
 * {@link #REMEMBERED} of them): one search reads the same names and lore lines over and over, in items whose
 * other components differ, and reading the JSON form of a line costs more than the rest of the item. An
 * instance is for one thread; {@link #of(byte[])} reads with a fresh one.
 */
public final class ItemTexts {

    /** String components whose plain text an instance remembers. */
    public static final int REMEMBERED = 16_384;

    /** Nested items (a shulker box in a bundle ...) and text components are followed this deep. */
    public static final int MAX_DEPTH = 64;

    /** The most keys and values of one item's custom data read in detail; the rest is skipped. */
    public static final int MAX_DATA_TEXTS = 256;

    private static final byte[] COMPONENTS = ascii("components");
    private static final byte[] CUSTOM_NAME = ascii("minecraft:custom_name");
    private static final byte[] ITEM_NAME = ascii("minecraft:item_name");
    private static final byte[] LORE = ascii("minecraft:lore");
    private static final byte[] CONTAINER = ascii("minecraft:container");
    private static final byte[] BUNDLE = ascii("minecraft:bundle_contents");
    private static final byte[] PROJECTILES = ascii("minecraft:charged_projectiles");
    private static final byte[] ENCHANTMENTS = ascii("minecraft:enchantments");
    private static final byte[] STORED_ENCHANTMENTS = ascii("minecraft:stored_enchantments");
    private static final byte[] CUSTOM_DATA = ascii("minecraft:custom_data");
    private static final byte[] LEVELS = ascii("levels");
    /** The tooltip flag beside {@code levels} up to 1.21.4: a byte, not an enchantment. */
    private static final byte[] SHOW_IN_TOOLTIP = ascii("show_in_tooltip");
    private static final byte[] ITEM = ascii("item");
    private static final byte[] TEXT = ascii("text");
    private static final byte[] EXTRA = ascii("extra");
    /** A heterogeneous NBT list wraps each element that is not a compound under this key. */
    private static final byte[] WRAPPED = new byte[0];

    private final Map<String, String> plainTexts = new HashMap<>();
    private final boolean detailed;

    /** A reader of names and lore that remembers the string components it reads (not thread-safe). */
    public ItemTexts() {
        this(false);
    }

    /**
     * A reader that remembers the string components it reads (not thread-safe).
     *
     * @param detailed also read enchantments and custom data, and give an entry for every item, a plain one
     *                 included ({@link ItemText#PLAIN} when it has nothing to search)
     */
    public ItemTexts(boolean detailed) {
        this.detailed = detailed;
    }

    /**
     * The texts of an item and the items inside it.
     *
     * @param bytes raw or gzip item NBT
     * @return one entry per item that has a name or lore, the outer item first; empty when none has
     */
    public static @NotNull List<ItemText> of(byte @NotNull [] bytes) {
        return new ItemTexts().read(bytes, 0, bytes.length);
    }

    /**
     * The texts of an item stored in a slice of an array.
     *
     * @param bytes  the array
     * @param offset where the item's raw or gzip NBT starts
     * @param length its length
     * @return one entry per item that has a name or lore, the outer item first; empty when none has
     */
    public static @NotNull List<ItemText> of(byte @NotNull [] bytes, int offset, int length) {
        return new ItemTexts().read(bytes, offset, length);
    }

    /**
     * The texts of an item stored in a slice of an array, remembering its string components for later reads.
     *
     * @param bytes  the array
     * @param offset where the item's raw or gzip NBT starts
     * @param length its length
     * @return one entry per item that has a name or lore, the outer item first; empty when none has
     */
    public @NotNull List<ItemText> read(byte @NotNull [] bytes, int offset, int length) {
        if (offset < 0 || length < 0 || offset > bytes.length - length) {
            return List.of();
        }
        byte[] source = bytes;
        int start = offset;
        int end = offset + length;
        if (length >= 2 && bytes[offset] == (byte) 0x1f && bytes[offset + 1] == (byte) 0x8b) {
            try {
                source = NbtGzip.gunzip(Arrays.copyOfRange(bytes, offset, end));
            } catch (CodecException e) {
                return List.of();
            }
            start = 0;
            end = source.length;
        }
        List<ItemText> out = new ArrayList<>(1);
        try {
            new Scan(this, source, start, end).root(out);
        } catch (CodecException e) {
            // Malformed: keep what was read.
        }
        return out;
    }

    /** One walk over the bytes of an item. */
    private static final class Scan {

        private final ItemTexts texts;
        private final byte[] bytes;
        private final int end;
        private int position;

        private Scan(@NotNull ItemTexts texts, byte @NotNull [] bytes, int start, int end) {
            this.texts = texts;
            this.bytes = bytes;
            this.position = start;
            this.end = end;
        }

        private void root(@NotNull List<ItemText> out) {
            if (unsignedByte() != NbtTag.COMPOUND) {
                throw new CodecException("an item's NBT root is not a compound");
            }
            skip(unsignedShort());
            item(out, 0);
        }

        /** An item compound: its own texts, then those of the items inside it. */
        private void item(@NotNull List<ItemText> out, int depth) {
            checkDepth(depth);
            Parts parts = new Parts();
            while (true) {
                int type = unsignedByte();
                if (type == NbtTag.END) {
                    break;
                }
                int keyLength = unsignedShort();
                int key = position;
                skip(keyLength);
                if (type == NbtTag.COMPOUND && is(key, keyLength, COMPONENTS)) {
                    components(parts, depth);
                } else {
                    skipPayload(type, depth);
                }
            }
            if (texts.detailed) {
                out.add(parts.detailed());
            } else if (parts.names != null || parts.lore != null) {
                out.add(new ItemText(parts.names == null ? List.of() : parts.names,
                        parts.lore == null ? List.of() : parts.lore));
            }
            if (parts.inside != null) {
                out.addAll(parts.inside);
            }
        }

        private void components(@NotNull Parts parts, int depth) {
            while (true) {
                int type = unsignedByte();
                if (type == NbtTag.END) {
                    return;
                }
                int keyLength = unsignedShort();
                int key = position;
                skip(keyLength);
                if (is(key, keyLength, CUSTOM_NAME) || is(key, keyLength, ITEM_NAME)) {
                    String name = normalizedText(type, depth);
                    if (!name.isEmpty()) {
                        parts.names().add(name);
                    }
                } else if (type == NbtTag.LIST && is(key, keyLength, LORE)) {
                    int elementType = unsignedByte();
                    int count = count();
                    for (int i = 0; i < count; i++) {
                        String line = normalizedText(elementType, depth + 1);
                        if (!line.isEmpty()) {
                            parts.lore().add(line);
                        }
                    }
                } else if (type == NbtTag.LIST && is(key, keyLength, CONTAINER)) {
                    int elementType = unsignedByte();
                    int count = count();
                    for (int i = 0; i < count; i++) {
                        if (elementType == NbtTag.COMPOUND) {
                            slot(parts.inside(), depth + 1);
                        } else {
                            skipPayload(elementType, depth + 1);
                        }
                    }
                } else if (texts.detailed && type == NbtTag.COMPOUND
                        && (is(key, keyLength, ENCHANTMENTS) || is(key, keyLength, STORED_ENCHANTMENTS))) {
                    enchantments(parts, depth + 1);
                } else if (texts.detailed && type == NbtTag.COMPOUND && is(key, keyLength, CUSTOM_DATA)) {
                    parts.customData = true;
                    data(parts, depth + 1);
                } else if (type == NbtTag.LIST && (is(key, keyLength, BUNDLE) || is(key, keyLength, PROJECTILES))) {
                    int elementType = unsignedByte();
                    int count = count();
                    for (int i = 0; i < count; i++) {
                        if (elementType == NbtTag.COMPOUND) {
                            item(parts.inside(), depth + 1);
                        } else {
                            skipPayload(elementType, depth + 1);
                        }
                    }
                } else {
                    skipPayload(type, depth);
                }
            }
        }

        /**
         * An enchantments component: {@code {levels: {id: level}}} up to Minecraft 1.21.4, {@code {id: level}} from
         * 1.21.5.
         */
        private void enchantments(@NotNull Parts parts, int depth) {
            checkDepth(depth);
            while (true) {
                int type = unsignedByte();
                if (type == NbtTag.END) {
                    return;
                }
                int keyLength = unsignedShort();
                int key = position;
                skip(keyLength);
                if (type == NbtTag.COMPOUND && is(key, keyLength, LEVELS)) {
                    enchantments(parts, depth + 1);
                } else if ((type == NbtTag.BYTE || type == NbtTag.SHORT || type == NbtTag.INT)
                        && !is(key, keyLength, SHOW_IN_TOOLTIP)) {
                    String id = keyText(key, keyLength).toLowerCase(Locale.ROOT);
                    parts.enchantments().merge(id.indexOf(':') < 0 ? "minecraft:" + id : id, integer(type),
                            Math::max);
                } else {
                    skipPayload(type, depth);
                }
            }
        }

        /** Custom data: every key and scalar value inside it, normalized, up to {@link #MAX_DATA_TEXTS}. */
        private void data(@NotNull Parts parts, int depth) {
            checkDepth(depth);
            while (true) {
                int type = unsignedByte();
                if (type == NbtTag.END) {
                    return;
                }
                int keyLength = unsignedShort();
                int key = position;
                skip(keyLength);
                if (parts.data().size() < MAX_DATA_TEXTS && keyLength > 0) {
                    parts.data().add(SearchText.normalize(keyText(key, keyLength)));
                }
                dataValue(type, parts, depth);
            }
        }

        private void dataValue(int type, @NotNull Parts parts, int depth) {
            if (parts.data().size() >= MAX_DATA_TEXTS) {
                skipPayload(type, depth);
                return;
            }
            switch (type) {
                case NbtTag.COMPOUND -> data(parts, depth + 1);
                case NbtTag.STRING -> parts.data().add(SearchText.normalize(string()));
                case NbtTag.BYTE, NbtTag.SHORT, NbtTag.INT -> parts.data().add(Integer.toString(integer(type)));
                case NbtTag.LIST -> {
                    checkDepth(depth + 1);
                    int elementType = unsignedByte();
                    int count = count();
                    for (int i = 0; i < count; i++) {
                        dataValue(elementType, parts, depth + 1);
                    }
                }
                default -> skipPayload(type, depth);
            }
        }

        private int integer(int type) {
            return switch (type) {
                case NbtTag.BYTE -> (byte) unsignedByte();
                case NbtTag.SHORT -> (short) unsignedShort();
                default -> unsignedShort() << 16 | unsignedShort();
            };
        }

        /** A {@code minecraft:container} entry: {@code {slot, item}}. */
        private void slot(@NotNull List<ItemText> inside, int depth) {
            checkDepth(depth);
            while (true) {
                int type = unsignedByte();
                if (type == NbtTag.END) {
                    return;
                }
                int keyLength = unsignedShort();
                int key = position;
                skip(keyLength);
                if (type == NbtTag.COMPOUND && is(key, keyLength, ITEM)) {
                    item(inside, depth + 1);
                } else {
                    skipPayload(type, depth);
                }
            }
        }

        /** The normalized plain text of a text component; empty when it has none. */
        private @NotNull String normalizedText(int type, int depth) {
            if (type == NbtTag.STRING) {
                return texts.normalizedString(string());
            }
            StringBuilder plain = new StringBuilder();
            text(type, plain, depth);
            return SearchText.normalize(plain.toString()).strip();
        }

        /** Appends the plain text of a text component of some tag type. */
        private void text(int type, @NotNull StringBuilder into, int depth) {
            checkDepth(depth);
            switch (type) {
                case NbtTag.STRING -> {
                    String value = string();
                    into.append(NbtText.looksLikeJson(value) ? jsonPlain(value) : value);
                }
                case NbtTag.LIST -> {
                    int elementType = unsignedByte();
                    int count = count();
                    for (int i = 0; i < count; i++) {
                        text(elementType, into, depth + 1);
                    }
                }
                case NbtTag.COMPOUND -> {
                    StringBuilder extra = null;
                    while (true) {
                        int entry = unsignedByte();
                        if (entry == NbtTag.END) {
                            break;
                        }
                        int keyLength = unsignedShort();
                        int key = position;
                        skip(keyLength);
                        if (entry == NbtTag.STRING && is(key, keyLength, TEXT)) {
                            into.append(string());
                        } else if (is(key, keyLength, WRAPPED)) {
                            text(entry, into, depth + 1);
                        } else if (entry == NbtTag.LIST && is(key, keyLength, EXTRA)) {
                            extra = new StringBuilder();
                            text(entry, extra, depth + 1);
                        } else {
                            skipPayload(entry, depth + 1);
                        }
                    }
                    if (extra != null) {
                        into.append(extra);
                    }
                }
                default -> skipPayload(type, depth);
            }
        }

        private void skipPayload(int type, int depth) {
            switch (type) {
                case NbtTag.BYTE -> skip(1);
                case NbtTag.SHORT -> skip(2);
                case NbtTag.INT, NbtTag.FLOAT -> skip(4);
                case NbtTag.LONG, NbtTag.DOUBLE -> skip(8);
                case NbtTag.BYTE_ARRAY -> skip(count());
                case NbtTag.STRING -> skip(unsignedShort());
                case NbtTag.INT_ARRAY -> skipElements(count(), 4);
                case NbtTag.LONG_ARRAY -> skipElements(count(), 8);
                case NbtTag.LIST -> {
                    checkDepth(depth + 1);
                    int elementType = unsignedByte();
                    int count = count();
                    int size = fixedSize(elementType);
                    if (size > 0) {
                        skipElements(count, size);
                    } else {
                        for (int i = 0; i < count; i++) {
                            skipPayload(elementType, depth + 1);
                        }
                    }
                }
                case NbtTag.COMPOUND -> {
                    checkDepth(depth + 1);
                    while (true) {
                        int entry = unsignedByte();
                        if (entry == NbtTag.END) {
                            return;
                        }
                        skip(unsignedShort());
                        skipPayload(entry, depth + 1);
                    }
                }
                default -> throw new CodecException("unknown NBT tag " + type);
            }
        }

        private static int fixedSize(int type) {
            return switch (type) {
                case NbtTag.END -> 0;
                case NbtTag.BYTE -> 1;
                case NbtTag.SHORT -> 2;
                case NbtTag.INT, NbtTag.FLOAT -> 4;
                case NbtTag.LONG, NbtTag.DOUBLE -> 8;
                default -> -1;
            };
        }

        private boolean is(int key, int length, byte @NotNull [] expected) {
            return Arrays.equals(bytes, key, key + length, expected, 0, expected.length);
        }

        private @NotNull String string() {
            int length = unsignedShort();
            require(length);
            int start = position;
            position += length;
            for (int i = start; i < start + length; i++) {
                if (bytes[i] < 0) {
                    return modifiedUtf8(start, length);
                }
            }
            return new String(bytes, start, length, StandardCharsets.ISO_8859_1);
        }

        /** A compound key already skipped over, decoded. */
        private @NotNull String keyText(int key, int length) {
            for (int i = key; i < key + length; i++) {
                if (bytes[i] < 0) {
                    return modifiedUtf8(key, length);
                }
            }
            return new String(bytes, key, length, StandardCharsets.ISO_8859_1);
        }

        /**
         * Modified UTF-8, exactly what {@code DataOutput#writeUTF} wrote, decoded in place by the rules of
         * {@code DataInputStream#readUTF} (which refuses the same input).
         */
        private @NotNull String modifiedUtf8(int start, int length) {
            char[] chars = new char[length];
            int count = 0;
            int at = start;
            int end = start + length;
            while (at < end) {
                int c = bytes[at] & 0xFF;
                switch (c >> 4) {
                    case 0, 1, 2, 3, 4, 5, 6, 7 -> {
                        chars[count++] = (char) c;
                        at++;
                    }
                    case 12, 13 -> {
                        if (at + 2 > end || (bytes[at + 1] & 0xC0) != 0x80) {
                            throw new CodecException("invalid NBT string");
                        }
                        chars[count++] = (char) ((c & 0x1F) << 6 | bytes[at + 1] & 0x3F);
                        at += 2;
                    }
                    case 14 -> {
                        if (at + 3 > end || (bytes[at + 1] & 0xC0) != 0x80 || (bytes[at + 2] & 0xC0) != 0x80) {
                            throw new CodecException("invalid NBT string");
                        }
                        chars[count++] = (char) ((c & 0x0F) << 12 | (bytes[at + 1] & 0x3F) << 6 | bytes[at + 2] & 0x3F);
                        at += 3;
                    }
                    default -> throw new CodecException("invalid NBT string");
                }
            }
            return new String(chars, 0, count);
        }

        private int count() {
            int count = (unsignedByte() << 24) | (unsignedByte() << 16) | (unsignedByte() << 8) | unsignedByte();
            if (count < 0) {
                throw new CodecException("negative NBT length " + count);
            }
            return count;
        }

        private void skipElements(int count, int size) {
            if ((long) count * size > end - position) {
                throw new CodecException("NBT array exceeds the input");
            }
            position += count * size;
        }

        private int unsignedByte() {
            require(1);
            return bytes[position++] & 0xFF;
        }

        private int unsignedShort() {
            require(2);
            int value = (bytes[position] & 0xFF) << 8 | bytes[position + 1] & 0xFF;
            position += 2;
            return value;
        }

        private void skip(int count) {
            require(count);
            position += count;
        }

        private void require(int count) {
            if (count < 0 || count > end - position) {
                throw new CodecException("NBT truncated");
            }
        }

        private static void checkDepth(int depth) {
            if (depth > MAX_DEPTH) {
                throw new CodecException("NBT nested deeper than " + MAX_DEPTH);
            }
        }
    }

    /** What one item compound holds while it is read; each list is made when its first entry arrives. */
    private static final class Parts {

        private List<String> names;
        private List<String> lore;
        private List<ItemText> inside;
        private Map<String, Integer> enchantments;
        private List<String> data;
        private boolean customData;

        private @NotNull Map<String, Integer> enchantments() {
            if (enchantments == null) {
                enchantments = new HashMap<>(4);
            }
            return enchantments;
        }

        private @NotNull List<String> data() {
            if (data == null) {
                data = new ArrayList<>(4);
            }
            return data;
        }

        /** The item read in detail; {@link ItemText#PLAIN} when it has nothing to search. */
        private @NotNull ItemText detailed() {
            if (names == null && lore == null && enchantments == null && data == null && !customData) {
                return ItemText.PLAIN;
            }
            return new ItemText(names == null ? List.of() : names, lore == null ? List.of() : lore,
                    enchantments == null ? Map.of() : enchantments, data == null ? List.of() : data, customData);
        }

        private @NotNull List<String> names() {
            if (names == null) {
                names = new ArrayList<>(1);
            }
            return names;
        }

        private @NotNull List<String> lore() {
            if (lore == null) {
                lore = new ArrayList<>(2);
            }
            return lore;
        }

        private @NotNull List<ItemText> inside() {
            if (inside == null) {
                inside = new ArrayList<>(2);
            }
            return inside;
        }
    }

    /** The normalized plain text of a string component, remembered. */
    private @NotNull String normalizedString(@NotNull String value) {
        String known = plainTexts.get(value);
        if (known != null) {
            return known;
        }
        String normalized = SearchText.normalize(NbtText.looksLikeJson(value) ? jsonPlain(value) : value).strip();
        if (plainTexts.size() >= REMEMBERED) {
            plainTexts.clear();
        }
        plainTexts.put(value, normalized);
        return normalized;
    }

    /**
     * The plain text of the JSON form of a component; the string itself when it is not strict JSON. The
     * common shapes are read by {@link JsonText}; Gson is the fallback for anything it refuses.
     */
    private static @NotNull String jsonPlain(@NotNull String value) {
        Optional<String> fast = JsonText.plain(value);
        if (fast.isPresent()) {
            return fast.get();
        }
        try {
            StringBuilder out = new StringBuilder();
            plain(NbtText.strictJson(value), out, 0);
            return out.toString();
        } catch (IOException | RuntimeException e) {
            return value;
        }
    }

    private static void plain(@NotNull JsonElement element, @NotNull StringBuilder into, int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }
        if (element.isJsonPrimitive()) {
            into.append(element.getAsString());
        } else if (element.isJsonArray()) {
            element.getAsJsonArray().forEach(child -> plain(child, into, depth + 1));
        } else if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            JsonElement text = object.get("text");
            if (text != null && text.isJsonPrimitive()) {
                into.append(text.getAsString());
            }
            JsonElement extra = object.get("extra");
            if (extra != null) {
                plain(extra, into, depth + 1);
            }
        }
    }

    private static byte @NotNull [] ascii(@NotNull String key) {
        return key.getBytes(StandardCharsets.US_ASCII);
    }
}
