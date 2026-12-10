package gg.moonrise.hawkeye.core.repository.event;

import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.serialize.ItemTexts;
import gg.moonrise.hawkeye.util.serialize.ItemText;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * An {@link ItemSearch} applied to event payloads during one read. The same item is logged again and again
 * (a hopper line moving one named stack, a player dropping and picking it up), so the answer for a payload
 * is remembered by its bytes: a repeat costs a hash and a comparison instead of a walk over its NBT. At most
 * {@link #REMEMBERED} payloads of up to {@link #REMEMBERED_BYTES} bytes are kept. Not thread-safe: one per
 * read.
 */
public final class ItemRule {

    /** How many payloads' answers are kept. */
    public static final int REMEMBERED = 4_096;

    /** Payloads larger than this are not remembered (inventory snapshots rarely repeat). */
    public static final int REMEMBERED_BYTES = 8_192;

    private final ItemSearch search;
    private final ItemTexts reader = new ItemTexts();
    private final Map<Key, Boolean> answers = new HashMap<>();
    private final Key probe = new Key();
    private long tested;
    private long parsed;

    /**
     * A rule for one read.
     *
     * @param search the search
     */
    public ItemRule(@NotNull ItemSearch search) {
        this.search = search;
    }

    /**
     * Whether a row's payload holds an item the search accepts.
     *
     * @param data the payload, or {@code null} for a row without one
     * @return {@code true} when it does (always for an empty search)
     */
    public boolean test(byte @Nullable [] data) {
        if (search.isEmpty()) {
            return true;
        }
        return data != null && test(data, 0, data.length);
    }

    /**
     * Whether a payload held in a slice of an array (a unit's payload frame) holds an item the search accepts.
     * The slice is read in place; only a payload remembered for the first time is copied.
     *
     * @param bytes  the array
     * @param offset where the payload starts
     * @param length its length
     * @return {@code true} when it does (always for an empty search)
     */
    public boolean test(byte @NotNull [] bytes, int offset, int length) {
        if (search.isEmpty()) {
            return true;
        }
        if (!PayloadCodec.holdsItems(bytes, offset, length)) {
            return false;
        }
        tested++;
        if (length > REMEMBERED_BYTES) {
            parsed++;
            return search.matches(texts(bytes, offset, length));
        }
        probe.point(bytes, offset, length);
        Boolean known = answers.get(probe);
        if (known != null) {
            return known;
        }
        parsed++;
        boolean answer = search.matches(texts(bytes, offset, length));
        if (answers.size() >= REMEMBERED) {
            answers.clear();
        }
        answers.put(probe.copy(), answer);
        return answer;
    }

    /** The texts of a payload's items ({@code PayloadTexts.of} over a slice). */
    private @NotNull List<ItemText> texts(byte @NotNull [] bytes, int offset, int length) {
        List<ItemText> out = new ArrayList<>(1);
        PayloadCodec.forEachItem(bytes, offset, length, (array, from, size) -> out.addAll(reader.read(array, from,
                size)));
        return out;
    }

    /**
     * How many payloads were tested.
     *
     * @return the count
     */
    public long tested() {
        return tested;
    }

    /**
     * How many of them had to be read (not remembered).
     *
     * @return the count
     */
    public long parsed() {
        return parsed;
    }

    /**
     * A payload compared by its bytes, as a slice of an array. The map's keys own a copy; the probe points into
     * the array being read and is copied only when its answer is remembered.
     */
    private static final class Key {

        private static final VarHandle LONGS = MethodHandles.byteArrayViewVarHandle(long[].class,
                ByteOrder.LITTLE_ENDIAN);

        private byte[] bytes;
        private int offset;
        private int length;
        private int hash;

        private Key() {
            this.bytes = new byte[0];
        }

        private Key(byte @NotNull [] bytes, int hash) {
            this.bytes = bytes;
            this.length = bytes.length;
            this.hash = hash;
        }

        /** Points the key at a slice and hashes it eight bytes a step (payloads are up to 8 KB). */
        private void point(byte @NotNull [] array, int from, int size) {
            bytes = array;
            offset = from;
            length = size;
            long h = size;
            int at = from;
            int end = from + size;
            for (; at <= end - Long.BYTES; at += Long.BYTES) {
                h = h * 0x9E3779B97F4A7C15L + (long) LONGS.get(array, at);
            }
            for (; at < end; at++) {
                h = h * 31 + array[at];
            }
            hash = (int) (h ^ (h >>> 32));
        }

        private @NotNull Key copy() {
            return new Key(Arrays.copyOfRange(bytes, offset, offset + length), hash);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && hash == key.hash && Arrays.equals(bytes, offset, offset + length,
                    key.bytes, key.offset, key.offset + key.length);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
