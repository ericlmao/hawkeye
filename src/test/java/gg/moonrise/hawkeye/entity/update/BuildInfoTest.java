package gg.moonrise.hawkeye.entity.update;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class BuildInfoTest {

    /** Commit times are in days here: only their order matters. */
    @ParameterizedTest
    @CsvSource({
            // Releases go by version, whatever their commits say.
            "26.4.1,        9, 26.4,         1, true",
            "26.4.1,        9, 27.1,         5, false",
            "27.1,          1, 26.4.10,      9, true",
            "26.4.10,       1, 26.4.9,       1, true",
            "27.1,          5, 27.1.0-rc.2,  5, true",
            "27.1.0-rc.2,   5, 27.1,         5, false",
            "27.1.0-rc.10,  5, 27.1.0-rc.9,  5, true",
            "26.4,          1, 26.4,         1, false",
            // A development build and anything else go by how far they are on main, not by the quarter in their name.
            "26.4.B70,      6, 27.1,         5, true",
            "27.1,          5, 26.4.B70,     6, false",
            "26.4.1,        3, 26.4.B70,     6, false",
            "26.4.B64,      6, 26.4.B63,     5, true",
            "26.4.B9,       6, 26.4.B63,     5, true",
            "26.4.B64,      5, 26.4.B63,     5, false",
            "27.1,          5, 26.4.B70,     5, false",
            "26.4.B63,      5, 26.4-SNAPSHOT, 6, false"})
    public void aBuildReplacesOnlyAnOlderOne(String version, long committed, String other, long otherCommitted,
            boolean newer) {
        assertEquals(newer, new BuildInfo(version, committed, "1.21.1", 21)
                .isNewerThan(new BuildInfo(other, otherCommitted, "1.21.1", 21)));
    }
}
