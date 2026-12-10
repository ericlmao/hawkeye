package gg.moonrise.hawkeye.core.storage.segment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class RankExpectationTest {

    @Test
    public void aSparseKeySpaceKeepsEveryRankAsItsTableGrows() {
        // A key space far wider than the rows: the open-addressing table, which starts at 1,024 slots.
        RankExpectation expectation = new RankExpectation(1L << 40, 3, 5_000);
        int keys = 5_000;
        for (int i = 0; i < keys; i++) {
            long key = i * 7_919L * 1_000_003L;
            assertEquals(0, expectation.exchange(key, i % 17), "a new key");
        }
        // Several growths later every key still finds its rank, and a repeat replaces it in place.
        for (int i = 0; i < keys; i++) {
            long key = i * 7_919L * 1_000_003L;
            assertEquals(i % 17 + 1, expectation.exchange(key, i % 17), "key " + i);
        }
        // Key 0 (i = 0) is replaced in place.
        expectation.exchange(0, 40);
        assertEquals(41, expectation.exchange(0, 0));
        assertEquals(0, expectation.exchange(1, 0), "a key never recorded");
    }
}
