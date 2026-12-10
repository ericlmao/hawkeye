package gg.moonrise.hawkeye.core.storage.segment;

import java.util.Arrays;
import org.jetbrains.annotations.NotNull;

/**
 * An open-addressing table from non-negative {@code int} keys to {@code int} values, without boxing: the
 * encoder counts actor and type ids with it (a few hundred distinct values among a million rows) and looks up
 * their palette indexes. Not thread-safe.
 */
public final class IntTable {

    private static final int EMPTY = -1;

    private int[] keys;
    private int[] values;
    private int size;

    /** An empty table. */
    public IntTable() {
        keys = new int[64];
        values = new int[keys.length];
        Arrays.fill(keys, EMPTY);
    }

    /**
     * How many keys the table holds.
     *
     * @return the count
     */
    public int size() {
        return size;
    }

    /**
     * Adds one to a key's value (a new key starts at 0).
     *
     * @param key a non-negative key
     */
    public void increment(int key) {
        int slot = slot(key);
        if (keys[slot] == key) {
            values[slot]++;
            return;
        }
        insert(slot, key, 1);
    }

    /**
     * Sets a key's value.
     *
     * @param key   a non-negative key
     * @param value the value
     */
    public void put(int key, int value) {
        int slot = slot(key);
        if (keys[slot] == key) {
            values[slot] = value;
            return;
        }
        insert(slot, key, value);
    }

    /**
     * A key's value.
     *
     * @param key a non-negative key
     * @return the value, or {@code -1} when the key is absent
     */
    public int get(int key) {
        int slot = slot(key);
        return keys[slot] == key ? values[slot] : -1;
    }

    /**
     * Every key with its value, packed as {@code key << 32 | value} in no particular order.
     *
     * @return the entries
     */
    public long @NotNull [] entries() {
        long[] out = new long[size];
        int at = 0;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] != EMPTY) {
                out[at++] = (long) keys[i] << 32 | (values[i] & 0xFFFFFFFFL);
            }
        }
        return out;
    }

    private void insert(int slot, int key, int value) {
        if (key < 0) {
            throw new IllegalArgumentException("negative key: " + key);
        }
        keys[slot] = key;
        values[slot] = value;
        if (++size * 2 > keys.length) {
            grow();
        }
    }

    private int slot(int key) {
        int mask = keys.length - 1;
        int slot = mix(key) & mask;
        while (keys[slot] != EMPTY && keys[slot] != key) {
            slot = (slot + 1) & mask;
        }
        return slot;
    }

    private void grow() {
        int[] oldKeys = keys;
        int[] oldValues = values;
        keys = new int[oldKeys.length * 2];
        values = new int[keys.length];
        Arrays.fill(keys, EMPTY);
        for (int i = 0; i < oldKeys.length; i++) {
            if (oldKeys[i] != EMPTY) {
                int slot = slot(oldKeys[i]);
                keys[slot] = oldKeys[i];
                values[slot] = oldValues[i];
            }
        }
    }

    private static int mix(int key) {
        int h = key * 0x9E3779B9;
        return h ^ (h >>> 16);
    }
}
