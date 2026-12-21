package gg.moonrise.hawkeye.util.serialize;

import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.NotNull;

/**
 * The searchable parts of one stored item ({@link ItemTexts}): its names and lore lines, each as plain text
 * normalized by {@code util.text.SearchText#normalize}, and when read in detail its enchantments and custom data.
 *
 * @param names        the custom name and the item name component, when present
 * @param lore         the lore lines, in order (blank lines left out)
 * @param enchantments the enchantments and stored enchantments (an enchanted book's) by namespaced key, lower
 *                     case, with their levels; empty unless read in detail
 * @param data         the keys and scalar values inside {@code minecraft:custom_data}, normalized; empty unless
 *                     read in detail
 * @param customData   whether the item has a {@code minecraft:custom_data} component; {@code false} unless read in
 *                     detail
 */
public record ItemText(@NotNull List<String> names, @NotNull List<String> lore,
        @NotNull Map<String, Integer> enchantments, @NotNull List<String> data, boolean customData) {

    /** An item without any of the parts searched: a plain stack. */
    public static final ItemText PLAIN = new ItemText(List.of(), List.of());

    /**
     * Copies the collections.
     *
     * @param names        the names
     * @param lore         the lore lines
     * @param enchantments the enchantments
     * @param data         the custom data texts
     * @param customData   whether there is custom data
     */
    public ItemText {
        names = List.copyOf(names);
        lore = List.copyOf(lore);
        enchantments = Map.copyOf(enchantments);
        data = List.copyOf(data);
    }

    /**
     * An item's names and lore only (read without detail).
     *
     * @param names the names
     * @param lore  the lore lines
     */
    public ItemText(@NotNull List<String> names, @NotNull List<String> lore) {
        this(names, lore, Map.of(), List.of(), false);
    }

    /**
     * Whether the item has neither a name nor lore.
     *
     * @return {@code true} when there is no text to search
     */
    public boolean isEmpty() {
        return names.isEmpty() && lore.isEmpty();
    }

    /**
     * Whether the item carries custom metadata: a name, lore, an enchantment or custom data.
     *
     * @return {@code true} when it does
     */
    public boolean custom() {
        return !isEmpty() || !enchantments.isEmpty() || customData;
    }
}
