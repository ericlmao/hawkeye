package gg.moonrise.hawkeye.util.text;

import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * A case-insensitive regular expression ({@code text:/.../}) that searches in time linear in the text. An
 * operator's pattern must never hold a query thread: {@code java.util.regex} backtracks, so {@code (a+)+b} or
 * {@code (|)(|)...$} takes exponential time, and a budget on character reads misses the paths that read none. RE2/J
 * never backtracks; it has no backreferences or lookaround, which such a pattern then reports as invalid.
 */
public final class BoundedPattern {

    private final Pattern pattern;

    private BoundedPattern(@NotNull Pattern pattern) {
        this.pattern = pattern;
    }

    /**
     * Compiles a pattern.
     *
     * @param regex the regular expression (RE2 syntax, close to Java's)
     * @return the pattern
     * @throws PatternSyntaxException when it is not a valid expression
     */
    public static @NotNull BoundedPattern compile(@NotNull String regex) {
        return new BoundedPattern(Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
    }

    /**
     * Why a regular expression does not compile.
     *
     * @param regex the expression
     * @return the reason, or empty when it compiles
     */
    public static @NotNull Optional<String> problem(@NotNull String regex) {
        try {
            compile(regex);
            return Optional.empty();
        } catch (PatternSyntaxException e) {
            return Optional.of(e.getDescription());
        }
    }

    /**
     * Whether the pattern matches somewhere in a text.
     *
     * @param text the text
     * @return {@code true} when it finds a match
     */
    public boolean find(@NotNull String text) {
        return pattern.matcher(text).find();
    }
}
