package gg.moonrise.hawkeye.core.service.query.syntax;

import java.util.Locale;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/** A {@code #flag} in a parameter list. */
public enum QueryFlag {

    /** {@code #preview}: show a rollback or restore to the sender only, then apply or cancel. */
    PREVIEW,
    /**
     * {@code #count} (or CoreProtect's {@code #sum}): report how many events match a lookup instead of listing them;
     * a rollback or restore with it is refused.
     */
    COUNT,
    /** {@code #oldest} (or {@code #asc}): list a lookup's events oldest first. */
    OLDEST,
    /** {@code #worldedit} (or {@code #we}): the sender's WorldEdit selection is the area. */
    WORLDEDIT;

    /**
     * The token that sets this flag.
     *
     * @return e.g. {@code #preview}
     */
    public @NotNull String token() {
        return "#" + name().toLowerCase(Locale.ROOT);
    }

    /**
     * The flag a token sets.
     *
     * @param token e.g. {@code #preview}, any case; {@code #sum} is CoreProtect's name for {@code #count},
     *              {@code #asc} and {@code #we} short for {@code #oldest} and {@code #worldedit}
     * @return the flag, or empty when the token is not a flag
     */
    public static @NotNull Optional<QueryFlag> of(@NotNull String token) {
        if ("#sum".equalsIgnoreCase(token)) {
            return Optional.of(COUNT);
        }
        if ("#asc".equalsIgnoreCase(token)) {
            return Optional.of(OLDEST);
        }
        if ("#we".equalsIgnoreCase(token)) {
            return Optional.of(WORLDEDIT);
        }
        for (QueryFlag flag : values()) {
            if (flag.token().equalsIgnoreCase(token)) {
                return Optional.of(flag);
            }
        }
        return Optional.empty();
    }
}
