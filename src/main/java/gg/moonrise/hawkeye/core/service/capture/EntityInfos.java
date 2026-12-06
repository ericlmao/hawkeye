package gg.moonrise.hawkeye.core.service.capture;

import gg.moonrise.hawkeye.entity.payload.Payload;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * The {@link Payload.EntityInfo} of an entity an event is about, so a lookup can show who it was: a player
 * by their name, any other entity only when it has a custom name (an unnamed zombie is just a zombie, and
 * keeping its UUID would cost bytes for nothing to show).
 */
public final class EntityInfos {

    private EntityInfos() {
    }

    /**
     * Who an entity is.
     *
     * @param entity the entity, still in the world
     * @return its name, UUID and maximum health, or empty for an entity without a name
     */
    public static @NotNull Optional<Payload.EntityInfo> of(@NotNull Entity entity) {
        return name(entity).map(name -> new Payload.EntityInfo(entity.getUniqueId(), name, maxHealth(entity)));
    }

    private static @NotNull Optional<String> name(@NotNull Entity entity) {
        if (entity instanceof Player player) {
            return Optional.of(player.getName());
        }
        Component custom = entity.customName();
        return Optional.ofNullable(custom).map(name -> PlainTextComponentSerializer.plainText().serialize(name))
                .filter(name -> !name.isBlank());
    }

    /**
     * The current maximum health. {@code getMaxHealth} is deprecated in favour of the attribute, but the
     * attribute constant is {@code GENERIC_MAX_HEALTH} on 1.21.1 and {@code MAX_HEALTH} from 1.21.3 (when
     * {@code Attribute} also stopped being an enum), so this is the one call every supported server has.
     */
    @SuppressWarnings("deprecation")
    private static double maxHealth(@NotNull Entity entity) {
        return entity instanceof LivingEntity living ? living.getMaxHealth() : 0;
    }
}
