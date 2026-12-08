package gg.moonrise.hawkeye.util.text;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

public class SearchTextTest {

    @Test
    public void normalizingDropsLegacyCodesAndLowersTheCase() {
        assertEquals("excalibur", SearchText.normalize("§6§lEXCALIBUR"));
        assertEquals("king's blade", SearchText.normalize("King's Blade"));
        assertEquals("trailing", SearchText.normalize("Trailing§"), "a code character at the end is dropped");
        assertEquals("épée", SearchText.normalize("ÉPÉE"));
    }

    @Test
    public void aTextHasOneTrigramPerThreeCharacterRunAndNamesAndLoreDiffer() {
        List<Long> grams = new ArrayList<>();
        SearchText.grams("abcd", false, grams::add);
        assertEquals(List.of(SearchText.gram('a', 'b', 'c', false), SearchText.gram('b', 'c', 'd', false)), grams);
        assertNotEquals(SearchText.gram('a', 'b', 'c', false), SearchText.gram('a', 'b', 'c', true));
        assertArrayEquals(new long[0], SearchText.grams("ab", false), "too short to narrow");
        assertArrayEquals(new long[] {SearchText.gram('a', 'a', 'a', true)}, SearchText.grams("aaaaa", true),
                "distinct");
    }
}
