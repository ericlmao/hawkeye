package gg.moonrise.hawkeye.entity.payload;

import org.jetbrains.annotations.NotNull;

/**
 * How a sign looks beyond its text: the dye colour and glow of each side, and whether it is waxed.
 *
 * @param frontColor   the front's dye colour ({@code black}, {@code light_blue})
 * @param frontGlowing whether the front's text glows
 * @param backColor    the back's dye colour
 * @param backGlowing  whether the back's text glows
 * @param waxed        whether the sign can no longer be edited
 */
public record SignStyle(@NotNull String frontColor, boolean frontGlowing, @NotNull String backColor,
        boolean backGlowing, boolean waxed) {

    private static final String UNDYED = "black";

    /** A sign nobody dyed, made glow or waxed. */
    public static final SignStyle PLAIN = new SignStyle(UNDYED, false, UNDYED, false, false);
}
