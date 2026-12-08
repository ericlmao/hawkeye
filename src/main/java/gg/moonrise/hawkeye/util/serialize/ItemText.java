package gg.moonrise.hawkeye.util.serialize;

import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * The searchable text of one stored item ({@link ItemTexts}): its names and lore lines, each as plain text
 * normalized by {@code util.text.SearchText#normalize}.
 *
 * @param names the custom name and the item name component, when present
 * @param lore  the lore lines, in order (blank lines left out)
 */
public record ItemText(@NotNull List<String> names, @NotNull List<String> lore) {

    /**
     * Copies the lists.
     *
     * @param names the names
     * @param lore  the lore lines
     */
    public ItemText {
        names = List.copyOf(names);
        lore = List.copyOf(lore);
    }

    /**
     * Whether the item has neither a name nor lore.
     *
     * @return {@code true} when there is nothing to search
     */
    public boolean isEmpty() {
        return names.isEmpty() && lore.isEmpty();
    }
}
