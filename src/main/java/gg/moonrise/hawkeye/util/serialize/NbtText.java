package gg.moonrise.hawkeye.util.serialize;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import java.io.IOException;
import java.io.StringReader;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Text components stored in NBT (item names, book pages, entity custom names), read without a server. A
 * component is a string (plain text, or the JSON form in data from before Minecraft 1.21.5), a list (the
 * first element with the rest as its siblings) or a compound with the keys of the JSON form ({@code text},
 * {@code extra}, {@code color}, {@code bold} as a byte, ...). Click events are dropped from everything that is
 * shown: the staff member who looks an event up must never run a command hidden in one. Only
 * {@link #textWithClicks} keeps them.
 */
public final class NbtText {

    /** A heterogeneous NBT list wraps each element that is not a compound in a compound under this key. */
    private static final String WRAPPED = "";
    private static final Set<String> CLICK_KEYS = Set.of("click_event", "clickEvent");
    private static final TypeAdapter<JsonElement> JSON = new Gson().getAdapter(JsonElement.class);

    private NbtText() {
    }

    /**
     * A text component stored in NBT: a string (plain text, or JSON in items from before 1.21.5), a list or
     * a compound. A component Adventure cannot read falls back to its plain text.
     *
     * @param value the tag, or {@code null}
     * @return the component, or empty when the tag is not a text component
     */
    public static @NotNull Optional<Component> text(@Nullable NbtTag value) {
        return component(value, false);
    }

    /**
     * {@link #text} with its click events, for text that goes back where it was (a sign that runs a command).
     * Never show it to anyone.
     *
     * @param value the tag, or {@code null}
     * @return the component, or empty when the tag is not a text component
     */
    public static @NotNull Optional<Component> textWithClicks(@Nullable NbtTag value) {
        return component(value, true);
    }

    private static @NotNull Optional<Component> component(@Nullable NbtTag value, boolean clicks) {
        NbtTag tag = unwrap(value);
        return switch (tag) {
            case NbtTag.NbtString string -> Optional.of(fromString(string.value(), clicks));
            case NbtTag.NbtCompound compound -> Optional.of(fromTree(json(compound, clicks), compound));
            case NbtTag.NbtList list -> Optional.of(fromTree(json(list, clicks), list));
            case null, default -> Optional.empty();
        };
    }

    /**
     * Whether a string component may hold the JSON form (items from before Minecraft 1.21.5) rather than
     * plain text: it starts like an object, an array or a JSON string.
     *
     * @param value the string
     * @return {@code true} when it is worth a strict JSON parse
     */
    public static boolean looksLikeJson(@NotNull String value) {
        String trimmed = value.strip();
        return trimmed.startsWith("{") || trimmed.startsWith("[")
                || trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"");
    }

    private static @NotNull Component fromString(@NotNull String value, boolean clicks) {
        if (looksLikeJson(value)) {
            try {
                JsonElement tree = strictJson(value);
                return GsonComponentSerializer.gson().deserializeFromTree(clicks ? tree : withoutClicks(tree));
            } catch (IOException | RuntimeException e) {
                // Plain text that only looks like JSON ("[Chapter 1]").
            }
        }
        return Component.text(value);
    }

    /**
     * Parses a whole string as strict JSON: a lenient parse would read {@code [Chapter]} as an array of an
     * unquoted string and lose the brackets of a plain page. {@code setLenient(false)} rather than Gson 2.11's
     * {@code Strictness}, which Paper 1.21.1 does not ship.
     *
     * @param value the text
     * @return the JSON tree
     * @throws IOException when the text is not one strict JSON value
     */
    public static @NotNull JsonElement strictJson(@NotNull String value) throws IOException {
        JsonReader reader = new JsonReader(new StringReader(value));
        reader.setLenient(false);
        JsonElement tree = JSON.read(reader);
        if (reader.peek() != JsonToken.END_DOCUMENT) {
            throw new IOException("text after the JSON value");
        }
        return tree;
    }

    private static @NotNull Component fromTree(@NotNull JsonElement tree, @NotNull NbtTag original) {
        try {
            return GsonComponentSerializer.gson().deserializeFromTree(tree);
        } catch (RuntimeException e) {
            StringBuilder plain = new StringBuilder();
            plain(original, plain);
            return Component.text(plain.toString());
        }
    }

    /** The NBT form of a component as its JSON form, with or without click events. */
    private static @NotNull JsonElement json(@NotNull NbtTag tag, boolean clicks) {
        return switch (tag) {
            case NbtTag.NbtByte value -> value.value() == 0 || value.value() == 1
                    ? new JsonPrimitive(value.value() == 1) : new JsonPrimitive(value.value());
            case NbtTag.NbtShort value -> new JsonPrimitive(value.value());
            case NbtTag.NbtInt value -> new JsonPrimitive(value.value());
            case NbtTag.NbtLong value -> new JsonPrimitive(value.value());
            case NbtTag.NbtFloat value -> new JsonPrimitive(value.value());
            case NbtTag.NbtDouble value -> new JsonPrimitive(value.value());
            case NbtTag.NbtString value -> new JsonPrimitive(value.value());
            case NbtTag.NbtByteArray value -> {
                JsonArray array = new JsonArray();
                for (byte element : value.values()) {
                    array.add(element);
                }
                yield array;
            }
            case NbtTag.NbtIntArray value -> {
                JsonArray array = new JsonArray();
                for (int element : value.values()) {
                    array.add(element);
                }
                yield array;
            }
            case NbtTag.NbtLongArray value -> {
                JsonArray array = new JsonArray();
                for (long element : value.values()) {
                    array.add(element);
                }
                yield array;
            }
            case NbtTag.NbtList list -> {
                JsonArray array = new JsonArray();
                list.values().forEach(element -> array.add(json(Objects.requireNonNull(unwrap(element)),
                        clicks)));
                yield array;
            }
            case NbtTag.NbtCompound compound -> {
                JsonObject object = new JsonObject();
                compound.values().forEach((key, value) -> {
                    if (clicks || !CLICK_KEYS.contains(key)) {
                        object.add(key, json(value, clicks));
                    }
                });
                yield object;
            }
        };
    }

    private static @NotNull JsonElement withoutClicks(@NotNull JsonElement tree) {
        if (tree instanceof JsonObject object) {
            JsonObject copy = new JsonObject();
            object.entrySet().forEach(entry -> {
                if (!CLICK_KEYS.contains(entry.getKey())) {
                    copy.add(entry.getKey(), withoutClicks(entry.getValue()));
                }
            });
            return copy;
        }
        if (tree instanceof JsonArray array) {
            JsonArray copy = new JsonArray();
            array.forEach(element -> copy.add(withoutClicks(element)));
            return copy;
        }
        return tree;
    }

    /** The plain text of a component Adventure could not read: its {@code text} entries in order. */
    private static void plain(@Nullable NbtTag tag, @NotNull StringBuilder into) {
        switch (unwrap(tag)) {
            case NbtTag.NbtString string -> into.append(string.value());
            case NbtTag.NbtList list -> list.values().forEach(element -> plain(element, into));
            case NbtTag.NbtCompound compound -> {
                compound.get("text").ifPresent(text -> plain(text, into));
                compound.get("extra").ifPresent(extra -> plain(extra, into));
            }
            case null, default -> {
            }
        }
    }

    /**
     * The element of a heterogeneous list's wrapper compound ({@code {"": value}}), or the value.
     *
     * @param value a tag, or {@code null}
     * @return the wrapped element, the value itself, or {@code null} for {@code null}
     */
    public static @Nullable NbtTag unwrap(@Nullable NbtTag value) {
        if (value instanceof NbtTag.NbtCompound compound && compound.values().size() == 1
                && compound.get(WRAPPED).isPresent()) {
            return compound.get(WRAPPED).get();
        }
        return value;
    }
}
