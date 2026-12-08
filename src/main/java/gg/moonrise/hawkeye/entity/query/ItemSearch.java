package gg.moonrise.hawkeye.entity.query;

import gg.moonrise.hawkeye.util.serialize.ItemText;
import gg.moonrise.hawkeye.util.text.SearchText;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;

/**
 * An item search ({@code name:}, {@code lore:}): events whose payload holds an item (or an item inside one,
 * such as a shulker box's contents) whose name contains one of {@code names} and whose lore has a line
 * containing one of {@code lore}. Both are case-insensitive "contains" tests on plain text without
 * formatting ({@link SearchText#normalize}); an empty set does not filter. When both are given, one item
 * must pass both.
 *
 * @param names name needles, normalized
 * @param lore  lore needles, normalized
 */
public record ItemSearch(@NotNull Set<String> names, @NotNull Set<String> lore) {

    /** No item search. */
    public static final ItemSearch NONE = new ItemSearch(Set.of(), Set.of());

    /**
     * Normalizes and copies the needles; blank ones are dropped.
     *
     * @param names name needles
     * @param lore  lore needles
     */
    public ItemSearch {
        names = normalized(names);
        lore = normalized(lore);
    }

    /**
     * Whether this searches for nothing.
     *
     * @return {@code true} without needles
     */
    public boolean isEmpty() {
        return names.isEmpty() && lore.isEmpty();
    }

    /**
     * Whether one of some items passes.
     *
     * @param items the texts of an event's items
     * @return {@code true} when an item matches (always {@code true} for an empty search)
     */
    public boolean matches(@NotNull List<ItemText> items) {
        if (isEmpty()) {
            return true;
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
     * @return {@code true} when its names and lore contain the needles
     */
    public boolean matches(@NotNull ItemText item) {
        return (names.isEmpty() || contains(item.names(), names)) && (lore.isEmpty() || contains(item.lore(), lore));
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
}
