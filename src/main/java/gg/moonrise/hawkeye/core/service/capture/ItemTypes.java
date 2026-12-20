package gg.moonrise.hawkeye.core.service.capture;

import gg.moonrise.moss.spring.SpringComponent;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * Cheap answers about a moved item's type on the event's thread, per material: its namespaced key, and whether a
 * stack has components beyond its type's defaults. {@link ItemStack#hasItemMeta()} answers the latter on a
 * server stack by building the whole {@code ItemMeta} (every component decoded) and dropping it; comparing the
 * stack with a plain one of its type ({@link ItemStack#isSimilar}) compares the component maps and allocates
 * nothing.
 */
@SpringComponent
public final class ItemTypes {

    private final Map<Material, ItemStack> plain = new ConcurrentHashMap<>();
    private final Map<Material, String> keys = new ConcurrentHashMap<>();

    /**
     * Whether a stack has components (a name, enchantments, damage, contents...), so its NBT is worth keeping.
     *
     * @param item a non-empty stack
     * @return {@code true} when it differs from a plain stack of its type in more than its amount
     */
    public boolean hasComponents(@NotNull ItemStack item) {
        if (item.getClass() == ItemStack.class) {
            // A plain API stack (from a plugin or a test): hasItemMeta reads its own meta field.
            return item.hasItemMeta();
        }
        return !item.isSimilar(plain.computeIfAbsent(item.getType(),
                type -> Bukkit.getItemFactory().ensureServerConversions(new ItemStack(type))));
    }

    /**
     * The material's namespaced key as text, built once per material.
     *
     * @param material the material
     * @return e.g. {@code minecraft:diamond_sword}
     */
    public @NotNull String key(@NotNull Material material) {
        return keys.computeIfAbsent(material, type -> type.getKey().toString());
    }
}
