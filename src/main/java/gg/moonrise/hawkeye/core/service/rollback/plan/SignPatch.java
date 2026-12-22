package gg.moonrise.hawkeye.core.service.rollback.plan;

import gg.moonrise.hawkeye.entity.payload.SignSides;
import gg.moonrise.hawkeye.entity.payload.SignStyle;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The sign text and style a change writes. Only the flagged sides are written, each line from {@code sides}
 * (Adventure JSON) and missing lines blank; an unflagged side keeps its text.
 *
 * @param sides the text
 * @param front whether the front is written
 * @param back  whether the back is written
 * @param style the dye, glow and wax, or {@code null} to keep the sign's own
 */
public record SignPatch(@NotNull SignSides sides, boolean front, boolean back, @Nullable SignStyle style) {

    /** Writes nothing. */
    public static final SignPatch NONE = new SignPatch(SignSides.EMPTY, false, false, null);

    /**
     * Writes both sides, and the style when one was recorded.
     *
     * @param sides the text
     * @param style the style, or {@code null}
     * @return the patch
     */
    public static @NotNull SignPatch full(@NotNull SignSides sides, @Nullable SignStyle style) {
        return new SignPatch(sides, true, true, style);
    }

    /**
     * Whether nothing is written.
     *
     * @return {@code true} when neither side is flagged and no style is set
     */
    public boolean isEmpty() {
        return !front && !back && style == null;
    }

    /**
     * This patch with the sides another one writes replaced by its text, and the style by its style.
     *
     * @param other the patch that wins where it writes
     * @return the combined patch
     */
    public @NotNull SignPatch overriddenBy(@NotNull SignPatch other) {
        SignSides merged = new SignSides(other.front ? other.sides.front() : sides.front(),
                other.back ? other.sides.back() : sides.back());
        return new SignPatch(merged, front || other.front, back || other.back,
                other.style != null ? other.style : style);
    }
}
