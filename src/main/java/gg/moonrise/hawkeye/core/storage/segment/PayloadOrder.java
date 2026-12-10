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
        int withData = 0;
        for (int length : lengths) {
            withData += length >= 0 ? 1 : 0;
        }
        int[] starts = new int[rows + 1];
        if (withData == 0) {
            return starts;
        }
        int capacity = Integer.highestOneBit(Math.max(16, withData * 2) - 1) << 1;
        long[] keys = new long[capacity];
        int[] slotGroups = new int[capacity];
        Arrays.fill(slotGroups, -1);
        long[] groupKeys = new long[Math.min(withData, rows)];
        long[] groupBytes = new long[groupKeys.length];
        int[] rowGroups = new int[rows];
        int groups = 0;
        int mask = capacity - 1;
        for (int i = 0; i < rows; i++) {
            if (lengths[i] < 0) {
                continue;
            }
            long key = (long) actions[i] << 32 | subjects[i] & 0xFFFFFFFFL;
            int slot = (int) mix(key) & mask;
            while (slotGroups[slot] >= 0 && keys[slot] != key) {
                slot = (slot + 1) & mask;
            }
            if (slotGroups[slot] < 0) {
                keys[slot] = key;
                slotGroups[slot] = groups;
                groupKeys[groups++] = key;
            }
            int group = slotGroups[slot];
            rowGroups[i] = group;
            groupBytes[group] += lengths[i];
        }
        // Group offsets in ascending key order: sort (key, group) pairs by key.
        long[] sorted = Arrays.copyOf(groupKeys, groups);
        Arrays.sort(sorted);
        long[] cursor = new long[groups];
        long at = 0;
        for (long key : sorted) {
            int slot = (int) mix(key) & mask;
            while (keys[slot] != key) {
                slot = (slot + 1) & mask;
            }
            int group = slotGroups[slot];
            cursor[group] = at;
            at += groupBytes[group];
        }
        if (at > Integer.MAX_VALUE - 8) {
            throw new CodecException("payloads of a unit above 2 GiB");
        }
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

    private static long mix(long key) {
        long h = key * 0x9E3779B97F4A7C15L;
        return h ^ (h >>> 29);
    }
}
