package gg.moonrise.hawkeye.util.serialize;

import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import gg.moonrise.hawkeye.util.nbt.NbtGzip;
import gg.moonrise.hawkeye.util.nbt.NbtRoot;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What a stored entity snapshot shows beyond its type, read from its NBT without a server: the custom name
 * ({@code CustomName}, a text component in {@link NbtText}'s shapes) and the base maximum health. The
 * attribute list is {@code attributes} with {@code id} and {@code base} since Minecraft 1.20.5 (the id is
 * {@code minecraft:generic.max_health} until 1.21.2, {@code minecraft:max_health} after), and
 * {@code Attributes} with {@code Name} and {@code Base} before. Anything malformed is left out, never thrown.
 *
 * @param customName the custom name as plain text, or {@code null}
 * @param maxHealth  the base maximum health, or 0 when the snapshot does not hold it
 */
public record EntityDetails(@Nullable String customName, double maxHealth) {

    private static final String CUSTOM_NAME = "CustomName";
    private static final Set<String> MAX_HEALTH = Set.of("minecraft:max_health", "minecraft:generic.max_health",
            "generic.max_health", "generic.maxHealth");

    /**
     * Reads what an entity snapshot shows.
     *
     * @param bytes raw or gzip entity NBT
     * @return the details, or empty when the bytes are not entity NBT
     */
    public static @NotNull Optional<EntityDetails> of(byte @NotNull [] bytes) {
        NbtTag.NbtCompound entity;
        try {
            entity = NbtRoot.read(NbtGzip.raw(bytes)).compound();
        } catch (CodecException e) {
            return Optional.empty();
        }
        String name = entity.get(CUSTOM_NAME).flatMap(NbtText::text)
                .map(component -> PlainTextComponentSerializer.plainText().serialize(component))
                .filter(plain -> !plain.isBlank())
                .orElse(null);
        return Optional.of(new EntityDetails(name, maxHealth(entity)));
    }

    /**
     * The custom name.
     *
     * @return the name as plain text, or empty when the entity has none
     */
    public @NotNull Optional<String> name() {
        return Optional.ofNullable(customName);
    }

    private static double maxHealth(@NotNull NbtTag.NbtCompound entity) {
        for (NbtTag tag : attributes(entity)) {
            if (tag instanceof NbtTag.NbtCompound attribute
                    && (isMaxHealth(attribute.get("id").orElse(null))
                    || isMaxHealth(attribute.get("Name").orElse(null)))) {
                return number(attribute.get("base").or(() -> attribute.get("Base")).orElse(null));
            }
        }
        return 0;
    }

    private static @NotNull List<NbtTag> attributes(@NotNull NbtTag.NbtCompound entity) {
        return entity.get("attributes").or(() -> entity.get("Attributes")).orElse(null) instanceof NbtTag.NbtList list
                ? list.values() : List.of();
    }

    private static boolean isMaxHealth(@Nullable NbtTag id) {
        return id instanceof NbtTag.NbtString string && MAX_HEALTH.contains(string.value());
    }

    private static double number(@Nullable NbtTag value) {
        double number = switch (value) {
            case NbtTag.NbtDouble tag -> tag.value();
            case NbtTag.NbtFloat tag -> tag.value();
            case NbtTag.NbtInt tag -> tag.value();
            case null, default -> 0;
        };
        return Double.isFinite(number) && number > 0 ? number : 0;
    }
}
