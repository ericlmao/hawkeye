package gg.moonrise.hawkeye.core.service.query.catalog;

import java.util.List;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * Which block, item and entity type names and which enchantments exist, for parsing and suggesting {@code i:},
 * {@code e:}, {@code ct:} and {@code ench:}.
 */
public interface TypeCatalog {

    /**
     * Normalizes a type name.
     *
     * @param name e.g. {@code stone}, {@code minecraft:stone} or {@code ZOMBIE}
     * @return the namespaced key ({@code minecraft:stone}), or empty when no such type exists
     */
    @NotNull Optional<String> resolve(@NotNull String name);

    /**
     * Every type name without its {@code minecraft:} namespace, for suggestions.
     *
     * @return the names
     */
    @NotNull List<String> names();

    /**
     * Normalizes an enchantment name.
     *
     * @param name e.g. {@code sharpness} or {@code minecraft:sharpness}, lower case
     * @return the namespaced key, or empty when no such enchantment exists
     */
    @NotNull Optional<String> resolveEnchantment(@NotNull String name);

    /**
     * Every enchantment name without its {@code minecraft:} namespace, for suggestions.
     *
     * @return the names
     */
    @NotNull List<String> enchantmentNames();
}
