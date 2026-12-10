package gg.moonrise.hawkeye.core.storage.segment;

import java.util.Arrays;

/**
 * The rank the next row of a (slot, node) is expected to have, walking a segment in stored order: one
 * more than the last rank met for that pair, 0 for the first. Keys are
 * {@code (slot - base slot) * node count + node index}. A dense {@code int[]} when the key space is
 * small next to the row count, an open-addressing long-to-int table otherwise; neither boxes. Each row
 * costs one lookup: the dense array holds the expected rank itself (0 when the pair was not met, so the
 * array needs no filling), the table finds the key's slot once to read and write it.
 */
public final class RankExpectation {

    private static final int MAX_DENSE_KEYS = 1 << 22;
    private static final long EMPTY = Long.MIN_VALUE;

    private final int[] dense;
    private long[] keys;
    private int[] values;
    private int size;

    /**
     * A tracker for one segment walk.
     *
     * @param slotSpan  the largest slot minus the smallest
     * @param nodeCount how many nodes the segment holds
     * @param rows      how many rows the segment holds
     */
    public RankExpectation(long slotSpan, int nodeCount, int rows) {
        long keySpace = (slotSpan + 1) * nodeCount;
        if (keySpace <= Math.min(MAX_DENSE_KEYS, Math.max(1 << 16, 4L * rows))) {
            dense = new int[(int) keySpace];
        } else {
            dense = null;
            keys = new long[1024];
            values = new int[keys.length];
            Arrays.fill(keys, EMPTY);
        }
    }

    /**
     * Records the rank a row with a key has and returns the rank that was expected for it (the encoder's
     * step: it stores the difference).
     *
     * @param key  the (slot, node) key
     * @param rank the row's rank
     * @return one more than the last rank recorded for the key before, or 0
     */
    public int exchange(long key, int rank) {
        if (dense != null) {
            int expected = dense[(int) key];
            dense[(int) key] = rank + 1;
            return expected;
        }
        int slot = find(key);
        if (keys[slot] == EMPTY) {
            insert(slot, key, rank);
            return 0;
        }
        int expected = values[slot] + 1;
        values[slot] = rank;
        return expected;
    }

    /**
     * The rank of the next row with a key, given its difference from the expected rank, recorded for the
     * key (the decoder's step). The caller checks the result's range; an out-of-range rank is recorded as
     * its low 32 bits.
     *
     * @param key        the (slot, node) key
     * @param difference the stored difference
     * @return the expected rank plus the difference
     */
    public long advance(long key, long difference) {
        if (dense != null) {
            long rank = dense[(int) key] + difference;
            dense[(int) key] = (int) rank + 1;
            return rank;
        }
        int slot = find(key);
        if (keys[slot] == EMPTY) {
            insert(slot, key, (int) difference);
            return difference;
        }
        long rank = values[slot] + 1L + difference;
        values[slot] = (int) rank;
        return rank;
    }

    private void insert(int slot, long key, int rank) {
        keys[slot] = key;
        values[slot] = rank;
        if (++size * 2 > keys.length) {
            grow();
        }
    }

    private int find(long key) {
        int mask = keys.length - 1;
        int slot = (int) (mix(key) & mask);
        while (keys[slot] != EMPTY && keys[slot] != key) {
            slot = (slot + 1) & mask;
        }
        return slot;
    }

    private void grow() {
        long[] oldKeys = keys;
        int[] oldValues = values;
        keys = new long[oldKeys.length * 2];
        values = new int[keys.length];
        Arrays.fill(keys, EMPTY);
        for (int i = 0; i < oldKeys.length; i++) {
            if (oldKeys[i] != EMPTY) {
                int slot = find(oldKeys[i]);
                keys[slot] = oldKeys[i];
                values[slot] = oldValues[i];
            }
        }
    }

    private static long mix(long key) {
        long h = key * 0x9E3779B97F4A7C15L;
        return h ^ (h >>> 32);
    }
}
