package gg.moonrise.hawkeye.entity.query;

import gg.moonrise.hawkeye.util.serialize.ItemText;
import gg.moonrise.hawkeye.util.text.SearchText;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;

/**
 * An item search ({@code name:}, {@code lore:}, {@code ench:}, {@code data:}, {@code custom:}): events whose
 * payload holds an item (or an item inside one, such as a shulker box's contents, or a slot of an inventory
 * snapshot) that passes every part given. Within a part any value may match: {@code names} and {@code lore} are
 * case-insensitive "contains" tests on plain text without formatting ({@link SearchText#normalize}),
 * {@code enchantments} an enchantment within a level range, {@code data} a "contains" test on the keys and values
 * of the item's custom data. One item must pass every part, so {@code name:blade ench:sharpness} finds a blade
 * with sharpness, not a blade next to a sharp sword in the same chest.
 *
 * <p>{@link Custom#WITHOUT} also matches a plain stack, which has no payload at all: {@link #matchesPlain()}. The
 * query builder keeps such a search to the actions that move one item, so a block break without contents never
 * counts as one.
 *
 * @param names        name needles, normalized
 * @param lore         lore needles, normalized
 * @param enchantments enchantments, any of which may match
 * @param data         custom data needles, normalized
 * @param custom       whether the item must have custom metadata, must not, or either
 */
public record ItemSearch(@NotNull Set<String> names, @NotNull Set<String> lore,
        @NotNull Set<Enchantment> enchantments, @NotNull Set<String> data, @NotNull Custom custom) {

    /** No item search. */
    public static final ItemSearch NONE = new ItemSearch(Set.of(), Set.of());

    /**
     * Normalizes and copies the needles; blank ones are dropped.
     *
     * @param names        name needles
     * @param lore         lore needles
     * @param enchantments enchantments
     * @param data         custom data needles
     * @param custom       the custom metadata rule
     */
    public ItemSearch {
        names = normalized(names);
        lore = normalized(lore);
        enchantments = Set.copyOf(enchantments);
        data = normalized(data);
    }

    /**
     * A search of names and lore only.
     *
     * @param names name needles
     * @param lore  lore needles
     */
    public ItemSearch(@NotNull Set<String> names, @NotNull Set<String> lore) {
        this(names, lore, Set.of(), Set.of(), Custom.ANY);
    }

    /**
     * Whether this searches for nothing.
     *
     * @return {@code true} without any part
     */
    public boolean isEmpty() {
        return names.isEmpty() && lore.isEmpty() && !needsDetail();
    }

    /**
     * Whether a part needs more of an item than its names and lore ({@code util.serialize.ItemTexts} in detail).
     *
     * @return {@code true} for enchantments, custom data or the custom metadata rule
     */
    public boolean needsDetail() {
        return !enchantments.isEmpty() || !data.isEmpty() || custom != Custom.ANY;
    }

    /**
     * Whether this search names texts the segment index's trigrams can narrow (names or lore).
     *
     * @return {@code true} when there are name or lore needles
     */
    public boolean hasTexts() {
        return !names.isEmpty() || !lore.isEmpty();
    }

    /**
     * Whether a plain stack (no payload, or a virtual container item without components) passes.
     *
     * @return {@code true} only for a search of items without custom metadata and nothing else
     */
    public boolean matchesPlain() {
        return matches(ItemText.PLAIN);
    }

    /**
     * Whether one of some items passes.
     *
     * @param items the texts of an event's items
     * @return {@code true} when an item matches (always {@code true} for an empty search); without custom metadata
     *         ({@link Custom#WITHOUT}) only when none of them, nested items included, carries any
     */
    public boolean matches(@NotNull List<ItemText> items) {
        if (isEmpty()) {
            return true;
        }
        // Without custom metadata means the whole stack: a plain shulker box holding a named sword is not plain.
        if (custom == Custom.WITHOUT && items.stream().anyMatch(ItemText::custom)) {
            return false;
        }
        for (ItemText item : items) {
            if (matches(item)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether one item passes.
     *
     * @param item the item's texts
     * @return {@code true} when it passes every part
     */
    public boolean matches(@NotNull ItemText item) {
        return (names.isEmpty() || contains(item.names(), names)) && (lore.isEmpty() || contains(item.lore(), lore))
                && (enchantments.isEmpty() || enchanted(item.enchantments()))
                && (data.isEmpty() || contains(item.data(), data))
                && switch (custom) {
                    case ANY -> true;
                    case WITH -> item.custom();
                    case WITHOUT -> !item.custom();
                };
    }

    private boolean enchanted(@NotNull Map<String, Integer> levels) {
        for (Enchantment enchantment : enchantments) {
            Integer level = levels.get(enchantment.key());
            if (level != null && level >= enchantment.minLevel() && level <= enchantment.maxLevel()) {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(@NotNull List<String> texts, @NotNull Set<String> needles) {
        for (String text : texts) {
            for (String needle : needles) {
                if (text.contains(needle)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static @NotNull Set<String> normalized(@NotNull Collection<String> needles) {
        return needles.stream().map(needle -> SearchText.normalize(needle).strip()).filter(needle -> !needle.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Whether an item must carry custom metadata (a name, lore, an enchantment or custom data). */
    public enum Custom {
        /** No rule. */
        ANY,
        /** {@code custom:yes}: only items with custom metadata. */
        WITH,
        /** {@code custom:no}: only items without, plain stacks included. */
        WITHOUT
    }

    /**
     * An enchantment wanted on an item ({@code ench:sharpness}, {@code ench:sharpness=5},
     * {@code ench:sharpness>=3}).
     *
     * @param key      the namespaced key, lower case ({@code minecraft:sharpness})
     * @param minLevel the lowest level accepted
     * @param maxLevel the highest level accepted
     */
    public record Enchantment(@NotNull String key, int minLevel, int maxLevel) {

        /**
         * Validates the range.
         *
         * @param key      the key
         * @param minLevel the lowest level
         * @param maxLevel the highest level
         */
        public Enchantment {
            if (minLevel > maxLevel) {
                throw new IllegalArgumentException("the level range is empty");
            }
        }

        /**
         * An enchantment at any level.
         *
         * @param key the key
         * @return the needle
         */
        public static @NotNull Enchantment any(@NotNull String key) {
            return new Enchantment(key, Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
    }
}
