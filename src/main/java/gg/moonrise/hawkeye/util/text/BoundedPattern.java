package gg.moonrise.hawkeye.util.text;

import java.util.Optional;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.jetbrains.annotations.NotNull;

/**
 * A case-insensitive regular expression whose every search has a budget. {@link Pattern} backtracks, and a
 * pattern such as {@code (a+)+b} takes exponential time on a line of {@code a}s; an operator's search must not
 * hold a query thread that long. Each search reads its text through a view that counts character reads and gives
 * up past {@link #budget(int)} of them by throwing {@link TooCostly}: a lookup then fails with that reason rather
 * than silently missing the lines the pattern gave up on.
 */
public final class BoundedPattern {

    /** Character reads every search may take regardless of the text's length. */
    public static final int BASE_STEPS = 20_000;

    /** Further character reads per character of the text. */
    public static final int STEPS_PER_CHAR = 200;

    private final Pattern pattern;

    private BoundedPattern(@NotNull Pattern pattern) {
        this.pattern = pattern;
    }

    /**
     * Compiles a pattern.
     *
     * @param regex the regular expression
     * @return the pattern
     * @throws PatternSyntaxException when it is not a valid expression
     */
    public static @NotNull BoundedPattern compile(@NotNull String regex) {
        return new BoundedPattern(Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
    }

    /**
     * Why a regular expression does not compile.
     *
     * @param regex the expression
     * @return the reason (Java's description), or empty when it compiles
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
     * The character reads a search of a text may take.
     *
     * @param length the text's length
     * @return the budget
     */
    public static long budget(int length) {
        return BASE_STEPS + (long) STEPS_PER_CHAR * length;
    }

    /**
     * Whether the pattern matches somewhere in a text.
     *
     * @param text the text
     * @return {@code true} when it finds a match
     * @throws TooCostly when the search runs past its budget
     */
    public boolean find(@NotNull String text) {
        return pattern.matcher(new Counted(text, budget(text.length()))).find();
    }

    /** Thrown when a search runs past its budget. */
    public static final class TooCostly extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private TooCostly() {
            super("the text: pattern takes too long to search; make it simpler", null, false, false);
        }
    }

    /** A text whose character reads are counted against a budget. */
    private static final class Counted implements CharSequence {

        private final String text;
        private final long[] left;
        private final int start;
        private final int end;

        private Counted(@NotNull String text, long budget) {
            this(text, new long[] {budget}, 0, text.length());
        }

        private Counted(@NotNull String text, long @NotNull [] left, int start, int end) {
            this.text = text;
            this.left = left;
            this.start = start;
            this.end = end;
        }

        @Override
        public int length() {
            return end - start;
        }

        @Override
        public char charAt(int index) {
            if (--left[0] < 0) {
                throw new TooCostly();
            }
            return text.charAt(start + index);
        }

        @Override
        public @NotNull CharSequence subSequence(int from, int to) {
            return new Counted(text, left, start + from, start + to);
        }

        @Override
        public @NotNull String toString() {
            return text.substring(start, end);
        }
    }
}
