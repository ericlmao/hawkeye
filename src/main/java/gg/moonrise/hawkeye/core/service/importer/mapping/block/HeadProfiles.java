package gg.moonrise.hawkeye.core.service.importer.mapping.block;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import gg.moonrise.hawkeye.entity.importer.source.SourceHead;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;

/**
 * The profile of a head CoreProtect logged. Its owner is a UUID, or a name on older versions. Its skin is the address
 * of a texture or, behind {@value #PROPERTY}, the whole texture property with its signature; versions before 23 kept none.
 * Nothing is looked up here: a server fills in what a profile lacks once the head stands in a world.
 */
final class HeadProfiles {

    /** What comes before a whole texture property. */
    private static final String PROPERTY = "profile:";

    private static final String TEXTURES = "textures";
    private static final int UUID_LENGTH = 36;
    /** The names a server accepts in a profile. */
    private static final Pattern NAME = Pattern.compile("[!-~]{1,16}");
    private static final Pattern SKIN_ADDRESS = Pattern.compile("https?://[\\w.-]+/[\\w./-]+");

    private HeadProfiles() {
    }

    /**
     * Builds the profile. A head with a skin and no owner gets the same made-up UUID each time.
     *
     * @param head    the {@code skull} row
     * @param players the names of players by UUID: a server takes a profile with a UUID and a skin for complete and
     *                never asks for its name, which the head's item shows
     * @return the profile, or empty when neither its owner nor its skin can be used
     * @throws IllegalArgumentException when the owner has the length of a UUID and is none
     */
    static @NotNull Optional<PlayerProfile> of(@NotNull SourceHead head,
            @NotNull Function<UUID, Optional<String>> players) {
        String owner = Objects.requireNonNullElse(head.owner(), "").trim();
        String skin = Objects.requireNonNullElse(head.skin(), "").trim();
        UUID uuid = owner.length() == UUID_LENGTH ? UUID.fromString(owner) : null;
        String name = (uuid == null ? Optional.of(owner) : players.apply(uuid))
                .filter(known -> NAME.matcher(known).matches()).orElse(null);
        Optional<ProfileProperty> textures = textures(skin);
        if (uuid == null && name == null) {
            if (textures.isEmpty()) {
                return Optional.empty();
            }
            uuid = UUID.nameUUIDFromBytes(skin.getBytes(StandardCharsets.UTF_8));
        }
        PlayerProfile profile = Bukkit.createProfileExact(uuid, name);
        textures.ifPresent(profile::setProperty);
        return Optional.of(profile);
    }

    private static @NotNull Optional<ProfileProperty> textures(@NotNull String skin) {
        if (skin.startsWith(PROPERTY)) {
            String[] parts = skin.substring(PROPERTY.length()).split(":", 2);
            return isBase64(parts[0]) ? Optional.of(new ProfileProperty(TEXTURES, parts[0],
                    parts.length > 1 && isBase64(parts[1]) ? parts[1] : null)) : Optional.empty();
        }
        if (!SKIN_ADDRESS.matcher(skin).matches()) {
            return Optional.empty();
        }
        String json = "{\"textures\":{\"SKIN\":{\"url\":\"" + skin + "\"}}}";
        return Optional.of(new ProfileProperty(TEXTURES,
                Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8))));
    }

    private static boolean isBase64(@NotNull String text) {
        try {
            return Base64.getDecoder().decode(text).length > 0;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
