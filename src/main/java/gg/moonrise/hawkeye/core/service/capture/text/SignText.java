package gg.moonrise.hawkeye.core.service.capture.text;

import gg.moonrise.hawkeye.entity.payload.SignSides;
import gg.moonrise.hawkeye.entity.payload.SignStyle;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.DyeColor;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.persistence.PersistentDataContainer;
import org.jetbrains.annotations.NotNull;

/**
 * Converts sign text to the stored {@link SignSides}: every line of a side as Adventure JSON, so
 * colours and formatting survive a rollback, and a side without any text as no lines at all; and reads its
 * {@link SignStyle} and what plugins stored on it.
 */
@Slf4j
public final class SignText {

    private SignText() {
    }

    /**
     * Both sides of a sign.
     *
     * @param sign the sign state
     * @return its text
     */
    public static @NotNull SignSides sides(@NotNull Sign sign) {
        return new SignSides(lines(sign.getSide(Side.FRONT).lines()), lines(sign.getSide(Side.BACK).lines()));
    }

    /**
     * A sign's dye, glow and wax.
     *
     * @param sign the sign state
     * @return its style
     */
    public static @NotNull SignStyle style(@NotNull Sign sign) {
        SignSide front = sign.getSide(Side.FRONT);
        SignSide back = sign.getSide(Side.BACK);
        return new SignStyle(color(front), front.isGlowingText(), color(back), back.isGlowingText(), sign.isWaxed());
    }

    /**
     * What plugins stored on a sign (a shop's owner and price).
     *
     * @param sign the sign state
     * @return the NBT, or empty for none
     */
    public static byte @NotNull [] pluginData(@NotNull Sign sign) {
        PersistentDataContainer data = sign.getPersistentDataContainer();
        try {
            return data.isEmpty() ? new byte[0] : data.serializeToBytes();
        } catch (IOException e) {
            log.warn("Could not read what plugins stored on the sign at {}; it is recorded without it",
                    sign.getLocation(), e);
            return new byte[0];
        }
    }

    private static @NotNull String color(@NotNull SignSide side) {
        DyeColor color = side.getColor();
        return color == null ? SignStyle.PLAIN.frontColor() : color.name().toLowerCase(Locale.ROOT);
    }

    /**
     * One side's lines in the stored form.
     *
     * @param lines the lines as shown
     * @return one JSON string per line, or no lines when the side has no text
     */
    public static @NotNull List<String> lines(@NotNull List<Component> lines) {
        PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
        if (lines.stream().allMatch(line -> plain.serialize(line).isEmpty())) {
            return List.of();
        }
        GsonComponentSerializer json = GsonComponentSerializer.gson();
        return lines.stream().map(json::serialize).toList();
    }

    /**
     * The sides with one side replaced.
     *
     * @param sides the current sides
     * @param side  the side to replace
     * @param lines its new lines, in the stored form
     * @return the edited sides
     */
    public static @NotNull SignSides with(@NotNull SignSides sides, @NotNull Side side, @NotNull List<String> lines) {
        return switch (side) {
            case FRONT -> new SignSides(lines, sides.back());
            case BACK -> new SignSides(sides.front(), lines);
        };
    }
}
