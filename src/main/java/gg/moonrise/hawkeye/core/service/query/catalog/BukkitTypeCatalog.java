package gg.moonrise.hawkeye.core.service.query.catalog;

import gg.moonrise.moss.spring.SpringComponent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.jetbrains.annotations.NotNull;

/**
 * {@link TypeCatalog} over the server's block, item, entity and enchantment registries, so {@code i:} and
 * {@code ench:} accept exactly the names this Minecraft version knows, including data-pack and modded ones.
 */
@SpringComponent
public final class BukkitTypeCatalog implements TypeCatalog {

    private volatile List<String> names = List.of();
    private volatile List<String> enchantments = List.of();

    @Override
    public @NotNull Optional<String> resolve(@NotNull String name) {
        NamespacedKey key = NamespacedKey.fromString(name.toLowerCase(Locale.ROOT));
        if (key == null) {
            return Optional.empty();
        }
        boolean known = Registry.BLOCK.get(key) != null || Registry.ITEM.get(key) != null
                || Registry.ENTITY_TYPE.get(key) != null;
        return known ? Optional.of(key.toString()) : Optional.empty();
    }

    @Override
    public @NotNull List<String> names() {
        List<String> cached = names;
        if (cached.isEmpty()) {
            cached = collect();
            names = cached;
        }
        return cached;
    }

    @Override
    public @NotNull Optional<String> resolveEnchantment(@NotNull String name) {
        NamespacedKey key = NamespacedKey.fromString(name.toLowerCase(Locale.ROOT));
        if (key == null) {
            return Optional.empty();
        }
        try {
            return enchantments().get(key) != null ? Optional.of(key.toString()) : Optional.empty();
        } catch (RuntimeException e) {
            // A platform without the registry (MockBukkit): a well-formed key is taken as it is.
            return Optional.of(key.toString());
        }
    }

    @Override
    public @NotNull List<String> enchantmentNames() {
        List<String> cached = enchantments;
        if (cached.isEmpty()) {
            List<String> all = new ArrayList<>();
            addKeys(all, () -> enchantments().stream().map(Keyed::getKey).map(NamespacedKey::toString)
                    .toList());
            cached = withoutVanillaNamespace(all);
            enchantments = cached;
        }
        return cached;
    }

    private static @NotNull Registry<Enchantment> enchantments() {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
    }

    private static @NotNull List<String> withoutVanillaNamespace(@NotNull List<String> keys) {
        return keys.stream().map(key -> key.startsWith("minecraft:") ? key.substring("minecraft:".length()) : key)
                .distinct().sorted().toList();
    }

    private static @NotNull List<String> collect() {
        List<String> all = new ArrayList<>();
        addKeys(all, () -> Registry.BLOCK.stream().map(Keyed::getKey).map(NamespacedKey::toString).toList());
        addKeys(all, () -> Registry.ITEM.stream().map(Keyed::getKey).map(NamespacedKey::toString).toList());
        addKeys(all, () -> Registry.ENTITY_TYPE.stream().map(Keyed::getKey).map(NamespacedKey::toString).toList());
        return withoutVanillaNamespace(all);
    }

    private static void addKeys(@NotNull List<String> into, @NotNull Supplier<List<String>> keys) {
        try {
            into.addAll(keys.get());
        } catch (RuntimeException e) {
            // A registry the platform does not provide (MockBukkit) contributes no suggestions.
        }
    }
}
