package gg.moonrise.hawkeye.entity.importer.source;

import org.jetbrains.annotations.Nullable;

/**
 * A row of CoreProtect's {@code skull} table: whose head a placed or broken player head was.
 *
 * @param owner the owner's UUID as text, a player name when the head had no UUID, or {@code null}
 * @param skin  the skin's URL, or {@code profile:} and the profile's {@code textures} property (its signature after
 *              another colon), or {@code null} (always before CoreProtect 23)
 */
public record SourceHead(@Nullable String owner, @Nullable String skin) {

    /**
     * Whether the row says nothing about the head.
     *
     * @return {@code true} without an owner and a skin
     */
    public boolean isEmpty() {
        return blank(owner) && blank(skin);
    }

    /**
     * Whether a column holds nothing.
     *
     * @param value the column
     * @return {@code true} for NULL and blank text
     */
    public static boolean blank(@Nullable String value) {
        return value == null || value.isBlank();
    }
}
