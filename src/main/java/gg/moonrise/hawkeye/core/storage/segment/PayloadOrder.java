package gg.moonrise.hawkeye.core.storage.segment;

import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.util.Arrays;
import org.jetbrains.annotations.NotNull;

/**
 * Where each row's payload lies in a format 3 unit's payload frame: the payloads are grouped by (action code,
 * subject column value), groups in ascending order of that pair, rows in stored order within a group. Payloads
 * of one kind (a mob's snapshot, a hopper's item, a chest's contents) are then next to each other, where zstd
 * finds what they share; the order is derived from columns every reader has, so it costs no stored byte.
 */
final class PayloadOrder {

    private PayloadOrder() {
    }

    /**
     * Each row's payload offset in the frame.
     *
     * @param actions  per row: the action code
     * @param subjects per row: the subject column value
     * @param lengths  per row: the payload length, -1 for none
     * @return per row its offset (0 for a row without a payload), then the frame's total length
     * @throws CodecException when the lengths add up past 2 GiB
     */
    static int @NotNull [] starts(int @NotNull [] actions, int @NotNull [] subjects, int @NotNull [] lengths) {
        int rows = lengths.length;
        Groups groups = new Groups(rows);
        int[] rowGroups = new int[rows];
        for (int i = 0; i < rows; i++) {
            if (lengths[i] >= 0) {
                rowGroups[i] = groups.of((long) actions[i] << 32 | subjects[i] & 0xFFFFFFFFL);
            }
        }
        return place(groups, rowGroups, lengths);
    }

    /**
     * {@link #starts} for a unit with a tuple table: the same offsets, with one lookup per tuple instead of per row.
     *
     * @param tupleIds       per row: its tuple
     * @param tupleActions   per tuple: the action code
     * @param tupleSubjects  per tuple: the subject column value
     * @param lengths        per row: the payload length, -1 for none
     * @return per row its offset (0 for a row without a payload), then the frame's total length
     * @throws CodecException when the lengths add up past 2 GiB
     */
    static int @NotNull [] startsByTuple(int @NotNull [] tupleIds, int @NotNull [] tupleActions,
            int @NotNull [] tupleSubjects, int @NotNull [] lengths) {
        Groups groups = new Groups(tupleActions.length);
        int[] tupleGroups = new int[tupleActions.length];
        for (int t = 0; t < tupleActions.length; t++) {
            tupleGroups[t] = groups.of((long) tupleActions[t] << 32 | tupleSubjects[t] & 0xFFFFFFFFL);
        }
        int[] rowGroups = new int[lengths.length];
        for (int i = 0; i < lengths.length; i++) {
            rowGroups[i] = tupleGroups[tupleIds[i]];
        }
        return place(groups, rowGroups, lengths);
    }

    /** The offsets of rows whose (action, subject) group is known: groups in ascending key order. */
    private static int @NotNull [] place(@NotNull Groups groups, int @NotNull [] rowGroups, int @NotNull [] lengths) {
        int rows = lengths.length;
        int count = groups.size;
        long[] groupBytes = new long[count];
        for (int i = 0; i < rows; i++) {
            if (lengths[i] >= 0) {
                groupBytes[rowGroups[i]] += lengths[i];
            }
        }
        // Group offsets in ascending key order (the keys are distinct and not negative).
        long[] sorted = Arrays.copyOf(groups.keys, count);
        Arrays.sort(sorted);
        long[] cursor = new long[count];
        long at = 0;
        for (long key : sorted) {
            int group = groups.of(key);
            cursor[group] = at;
            at += groupBytes[group];
        }
        if (at > Integer.MAX_VALUE - 8) {
            throw new CodecException("payloads of a unit above 2 GiB");
        }
        int[] starts = new int[rows + 1];
        for (int i = 0; i < rows; i++) {
            if (lengths[i] >= 0) {
                int group = rowGroups[i];
                starts[i] = (int) cursor[group];
                cursor[group] += lengths[i];
            }
        }
        starts[rows] = (int) at;
        return starts;
    }

    /** Distinct (action, subject) keys numbered in order of first appearance: an open-addressing table. */
    private static final class Groups {

        private final long[] slotKeys;
        private final int[] slotGroups;
        private final long[] keys;
        private final int mask;
        private int size;

        Groups(int most) {
            int capacity = Integer.highestOneBit(Math.max(16, most * 2) - 1) << 1;
            slotKeys = new long[capacity];
            slotGroups = new int[capacity];
            Arrays.fill(slotGroups, -1);
            keys = new long[Math.max(1, most)];
            mask = capacity - 1;
        }

        int of(long key) {
            int slot = (int) mix(key) & mask;
            while (slotGroups[slot] >= 0 && slotKeys[slot] != key) {
                slot = (slot + 1) & mask;
            }
            if (slotGroups[slot] < 0) {
                slotKeys[slot] = key;
                slotGroups[slot] = size;
                keys[size++] = key;
            }
            return slotGroups[slot];
        }
    }

    private static long mix(long key) {
        long h = key * 0x9E3779B97F4A7C15L;
        return h ^ (h >>> 29);
    }
}
