package gg.moonrise.hawkeye.core.storage.index;

import org.jetbrains.annotations.NotNull;

/**
 * The item text trigrams of one segment ({@link TextGrams}), for the {@link TextIndex}: each distinct trigram of
 * its items' names and lore, with the units of the segment whose rows hold it.
 *
 * @param grams the distinct trigrams, ascending (do not modify)
 * @param units per trigram, a bit per unit holding it ({@link TextGrams#unitBit}; do not modify)
 * @param unitCount how many units the segment has
 */
public record SegmentTexts(long @NotNull [] grams, long @NotNull [] units, int unitCount) {

    /** No trigrams (a segment without item texts, or one indexed only for places and actors). */
    public static final SegmentTexts NONE = new SegmentTexts(new long[0], new long[0], 0);

    /**
     * Checks the arrays: as many unit masks as trigrams, and the trigrams distinct and ascending.
     *
     * @param grams     the trigrams
     * @param units     their units
     * @param unitCount the unit count
     */
    public SegmentTexts {
        if (grams.length != units.length) {
            throw new IllegalArgumentException(grams.length + " trigrams but " + units.length + " unit masks");
        }
        // TextIndex walks the trigrams of its segments side by side: out of order, a row would get another's units.
        for (int i = 1; i < grams.length; i++) {
            if (grams[i] <= grams[i - 1]) {
                throw new IllegalArgumentException("trigrams not ascending at " + i);
            }
        }
    }
}
