package gg.moonrise.hawkeye.entity.query;

import gg.moonrise.hawkeye.util.text.SearchText;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;

/**
 * A chat and command text search ({@code text:}): events whose recorded text contains one of {@code needles}
 * (case-insensitive, legacy colour codes ignored, {@link SearchText#normalize}) or in which {@code pattern}, a
 * regular expression, finds a match (case-insensitive). Any one of them is enough. Only the stored text is
 * searched: a redacted command was stored as its label alone, so its arguments never match.
 *
 * @param needles literal texts, normalized
 * @param pattern a regular expression, or {@code ""} for none
 */
public record TextSearch(@NotNull Set<String> needles, @NotNull String pattern) {

    /** No text search. */
    public static final TextSearch NONE = new TextSearch(Set.of(), "");

    /** The longest pattern accepted, in characters. */
    public static final int MAX_PATTERN = 256;

    /**
     * Normalizes and copies the needles; blank ones are dropped.
     *
     * @param needles literal texts
     * @param pattern a regular expression, or {@code ""}
     */
    public TextSearch {
        needles = normalized(needles);
    }

    /**
     * Whether this searches for nothing.
     *
     * @return {@code true} without needles and pattern
     */
    public boolean isEmpty() {
        return needles.isEmpty() && pattern.isEmpty();
    }

    private static @NotNull Set<String> normalized(@NotNull Collection<String> needles) {
        return needles.stream().map(needle -> SearchText.normalize(needle).strip()).filter(needle -> !needle.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
