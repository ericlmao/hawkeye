package gg.moonrise.hawkeye.core.service.importer.mapping.block;

import gg.moonrise.hawkeye.entity.importer.source.SourceHead;
import gg.moonrise.hawkeye.util.nbt.NbtRoot;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;

/**
 * The item of a head CoreProtect logged. Its owner is a UUID, or a name on older versions. Its skin is the address of a
 * texture or, behind {@value #PROPERTY}, the whole texture property with its signature; versions before 23 kept none.
 *
 * <p>The item is written as the NBT the server would store, not built with a {@code SkullMeta}: that asks Mojang for
 * every head without a skin, one request each, and throws the answer away.
 */
final class HeadItem {

    /** Minecraft 1.21.1, the oldest supported server: every supported server upgrades an item of that version. */
    private static final int DATA_VERSION = 3955;

    /** What comes before a whole texture property. */
    private static final String PROPERTY = "profile:";

    private static final int UUID_LENGTH = 36;
    /** The names a server accepts in a profile. */
    private static final Pattern NAME = Pattern.compile("[!-~]{1,16}");
    private static final Pattern SKIN_ADDRESS = Pattern.compile("https?://[\\w.-]+/[\\w./-]+");

    private HeadItem() {
    }

    /**
     * Writes the item. A head with a skin and no owner gets the same made-up UUID each time.
     *
     * <p>A server looks up what is missing once the head stands in a world, but only for a UUID or a name alone: a
     * profile with both, or with a skin, counts as complete. So a UUID with a skin gets its name from here, which the
     * head's item shows, and one without a skin does not, or the head would never get its skin.
     *
     * @param head    the {@code skull} row
     * @param players the names of players by UUID
     * @return the item's raw NBT, or empty when neither its owner nor its skin can be used
     * @throws IllegalArgumentException when the owner has the length of a UUID and is none
     */
    static @NotNull Optional<byte[]> of(@NotNull SourceHead head, @NotNull Function<UUID, Optional<String>> players) {
        String owner = Objects.requireNonNullElse(head.owner(), "").trim();
        String skin = Objects.requireNonNullElse(head.skin(), "").trim();
        Optional<NbtTag> textures = textures(skin);
        Optional<UUID> uuid = Optional.empty();
        Optional<String> name = Optional.of(owner);
        if (owner.length() == UUID_LENGTH) {
            UUID player = UUID.fromString(owner);
            uuid = Optional.of(player);
            name = textures.isPresent() ? players.apply(player) : Optional.empty();
        }
        name = name.filter(known -> NAME.matcher(known).matches());
        if (uuid.isEmpty() && name.isEmpty()) {
            if (textures.isEmpty()) {
                return Optional.empty();
            }
            uuid = Optional.of(UUID.nameUUIDFromBytes(skin.getBytes(StandardCharsets.UTF_8)));
        }
        Map<String, NbtTag> profile = new LinkedHashMap<>();
        name.ifPresent(known -> profile.put("name", new NbtTag.NbtString(known)));
        uuid.ifPresent(known -> profile.put("id", id(known)));
        textures.ifPresent(known -> profile.put("properties", NbtTag.NbtList.of(NbtTag.COMPOUND, known)));
        Map<String, NbtTag> root = new LinkedHashMap<>();
        root.put("id", new NbtTag.NbtString("minecraft:player_head"));
        root.put("count", new NbtTag.NbtInt(1));
        root.put("components", compound(Map.of("minecraft:profile", compound(profile))));
        root.put("DataVersion", new NbtTag.NbtInt(DATA_VERSION));
        return Optional.of(new NbtRoot("", compound(root)).write());
    }

    private static @NotNull NbtTag id(@NotNull UUID uuid) {
        long high = uuid.getMostSignificantBits();
        long low = uuid.getLeastSignificantBits();
        return new NbtTag.NbtIntArray(new int[] {(int) (high >> Integer.SIZE), (int) high,
                (int) (low >> Integer.SIZE), (int) low});
    }

    private static @NotNull Optional<NbtTag> textures(@NotNull String skin) {
        if (skin.startsWith(PROPERTY)) {
            String[] parts = skin.substring(PROPERTY.length()).split(":", 2);
            return isBase64(parts[0]) ? Optional.of(textures(parts[0], parts.length > 1 && isBase64(parts[1])
                    ? Optional.of(parts[1]) : Optional.empty())) : Optional.empty();
        }
        if (!SKIN_ADDRESS.matcher(skin).matches()) {
            return Optional.empty();
        }
        String json = "{\"textures\":{\"SKIN\":{\"url\":\"" + skin + "\"}}}";
        return Optional.of(textures(Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)),
                Optional.empty()));
    }

    private static @NotNull NbtTag textures(@NotNull String value, @NotNull Optional<String> signature) {
        Map<String, NbtTag> property = new LinkedHashMap<>();
        property.put("name", new NbtTag.NbtString("textures"));
        property.put("value", new NbtTag.NbtString(value));
        signature.ifPresent(signed -> property.put("signature", new NbtTag.NbtString(signed)));
        return compound(property);
    }

    private static @NotNull NbtTag.NbtCompound compound(@NotNull Map<String, NbtTag> values) {
        return new NbtTag.NbtCompound(values);
    }

    private static boolean isBase64(@NotNull String text) {
        try {
            return Base64.getDecoder().decode(text).length > 0;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
