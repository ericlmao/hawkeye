package gg.moonrise.hawkeye.core.repository.event;

import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.serialize.ItemTexts;
import gg.moonrise.hawkeye.util.serialize.PayloadTexts;
import java.util.Arrays;
import java.util.HashMap;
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
        if (data == null || !PayloadCodec.holdsItems(data)) {
            return false;
        }
        tested++;
        if (data.length > REMEMBERED_BYTES) {
            parsed++;
            return search.matches(PayloadTexts.of(data, reader));
        }
        Key key = new Key(data);
        Boolean known = answers.get(key);
        if (known != null) {
            return known;
        }
        parsed++;
        boolean answer = search.matches(PayloadTexts.of(data, reader));
        if (answers.size() >= REMEMBERED) {
            answers.clear();
        }
        answers.put(key, answer);
        return answer;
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

    /** A payload compared by its bytes. */
    private static final class Key {

        private final byte[] bytes;
        private final int hash;

        private Key(byte @NotNull [] bytes) {
            this.bytes = bytes;
            this.hash = Arrays.hashCode(bytes);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && hash == key.hash && Arrays.equals(bytes, key.bytes);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
