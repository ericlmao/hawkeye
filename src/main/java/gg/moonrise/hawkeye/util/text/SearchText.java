package gg.moonrise.hawkeye.util.text;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.LongConsumer;
import org.jetbrains.annotations.NotNull;

/**
 * Text as item name and lore searches compare it: the plain text of a component, without legacy
 * {@code §} formatting codes, in lower case ({@link #normalize}). A search is a case-insensitive
 * "contains" on that form, so colours, gradients (one component per letter) and formatting never
 * hide a match.
 *
 * <p>The segment index narrows such a search by <em>trigrams</em>: every run of three characters of a
 * normalized text, packed into a {@code long} with a bit telling names from lore ({@link #grams}). A
 * text that contains a needle contains every trigram of the needle, so the segments holding all of a
 * needle's trigrams are the only ones that can hold a match. A needle shorter than {@link #GRAM}
 * characters has no trigram and is not narrowed.
 */
public final class SearchText {

    /** Characters per trigram. */
    public static final int GRAM = 3;

    /** The bit that marks a lore trigram (name trigrams leave it clear). */
    public static final long LORE_BIT = 1L << 48;

    private static final char SECTION = '§';

    private SearchText() {
    }

    /**
     * The searchable form of a text: legacy {@code §x} codes removed, lower case.
     *
     * @param text the plain text
     * @return the normalized text
     */
    public static @NotNull String normalize(@NotNull String text) {
        if (text.indexOf(SECTION) < 0) {
            return text.toLowerCase(Locale.ROOT);
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == SECTION) {
                i++;
                continue;
            }
            out.append(c);
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }

    /**
     * One trigram.
     *
     * @param a    the first character
     * @param b    the second character
     * @param c    the third character
     * @param lore {@code true} for a lore trigram
     * @return the packed trigram
     */
    public static long gram(char a, char b, char c, boolean lore) {
        return (lore ? LORE_BIT : 0L) | (long) a << 32 | (long) b << 16 | c;
    }

    /**
     * Every trigram of a normalized text, repeats included.
     *
     * @param normalized the normalized text
     * @param lore       {@code true} for lore
     * @param consumer   receives each trigram
     */
    public static void grams(@NotNull String normalized, boolean lore, @NotNull LongConsumer consumer) {
        for (int i = 0; i + GRAM <= normalized.length(); i++) {
            consumer.accept(gram(normalized.charAt(i), normalized.charAt(i + 1), normalized.charAt(i + 2), lore));
        }
    }

    /**
     * The distinct trigrams of a needle, ascending.
     *
     * @param normalized the normalized needle
     * @param lore       {@code true} for a lore needle
     * @return the trigrams; empty when the needle is shorter than {@link #GRAM}
     */
    public static long @NotNull [] grams(@NotNull String normalized, boolean lore) {
        long[] out = new long[Math.max(0, normalized.length() - GRAM + 1)];
        int[] size = {0};
        grams(normalized, lore, gram -> out[size[0]++] = gram);
        return Arrays.stream(out).sorted().distinct().toArray();
    }
}
