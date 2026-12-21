package gg.moonrise.hawkeye.core.repository.event;

import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.TextSearch;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.serialize.ItemText;
import gg.moonrise.hawkeye.util.serialize.ItemTexts;
import gg.moonrise.hawkeye.util.text.BoundedPattern;
import gg.moonrise.hawkeye.util.text.SearchText;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The payload part of a filter, applied to event payloads during one read: an {@link ItemSearch} over the items a
 * payload holds, or a {@link TextSearch} over a chat message or command line. The same payload is logged again
 * and again (a hopper line moving one named stack, a player dropping and picking it up), so the answer for a
 * payload is remembered by its bytes: a repeat costs a hash and a comparison instead of a walk over its NBT. At
 * most {@link #REMEMBERED} payloads of up to {@link #REMEMBERED_BYTES} bytes are kept. Not thread-safe: one per
 * read.
 */
public final class PayloadRule {

    /** How many payloads' answers are kept. */
    public static final int REMEMBERED = 4_096;

    /** Payloads larger than this are not remembered (inventory snapshots rarely repeat). */
    public static final int REMEMBERED_BYTES = 8_192;

    private final ItemSearch search;
    private final TextSearch text;
    private final @Nullable BoundedPattern pattern;
    private final ItemTexts reader;
    private final Map<Key, Boolean> answers = new HashMap<>();
    private final Key probe = new Key();
    private long tested;
    private long parsed;

    /**
     * A rule for one read.
     *
     * @param search the item search
     * @param text   the text search
     */
    public PayloadRule(@NotNull ItemSearch search, @NotNull TextSearch text) {
        this.search = search;
        this.text = text;
        this.pattern = text.pattern().isEmpty() ? null : BoundedPattern.compile(text.pattern());
        this.reader = new ItemTexts(search.needsDetail());
    }

    /**
     * Whether the rule can drop a row at all.
     *
     * @return {@code false} without an item or text search
     */
    public boolean active() {
        return !search.isEmpty() || !text.isEmpty();
    }

    /**
     * Whether a row without a payload passes: always without a search, and for a search of items without custom
     * metadata (a plain stack has no payload).
     *
     * @return {@code true} when it does
     */
    public boolean acceptsMissing() {
        return !active() || text.isEmpty() && search.matchesPlain();
    }

    /**
     * Whether a row's payload passes.
     *
     * @param data the payload, or {@code null} for a row without one
     * @return {@code true} when it does (always for an empty search)
     * @throws BoundedPattern.TooCostly when a text pattern runs past its budget
     */
    public boolean test(byte @Nullable [] data) {
        if (!active()) {
            return true;
        }
        return data == null ? acceptsMissing() : test(data, 0, data.length);
    }

    /**
     * Whether a payload held in a slice of an array (a unit's payload frame) passes. The slice is read in place;
     * only a payload remembered for the first time is copied.
     *
     * @param bytes  the array
     * @param offset where the payload starts
     * @param length its length
     * @return {@code true} when it does (always for an empty search)
     * @throws BoundedPattern.TooCostly when a text pattern runs past its budget
     */
    public boolean test(byte @NotNull [] bytes, int offset, int length) {
        if (!active()) {
            return true;
        }
        if (text.isEmpty() && !PayloadCodec.holdsItems(bytes, offset, length)) {
            return false;
        }
        tested++;
        if (length > REMEMBERED_BYTES) {
            parsed++;
            return answer(bytes, offset, length);
        }
        probe.point(bytes, offset, length);
        Boolean known = answers.get(probe);
        if (known != null) {
            return known;
        }
        parsed++;
        boolean answer = answer(bytes, offset, length);
        if (answers.size() >= REMEMBERED) {
            answers.clear();
        }
        answers.put(probe.copy(), answer);
        return answer;
    }

    private boolean answer(byte @NotNull [] bytes, int offset, int length) {
        if (!text.isEmpty()) {
            Optional<String> line = PayloadCodec.text(bytes, offset, length);
            return line.isPresent() && search.isEmpty() && textMatches(line.get());
        }
        List<ItemText> items = texts(bytes, offset, length);
        if (items.isEmpty() && PayloadCodec.plainVirtualItem(bytes, offset, length)) {
            return search.matchesPlain();
        }
        return search.matches(items);
    }

    private boolean textMatches(@NotNull String line) {
        if (!text.needles().isEmpty()) {
            String normalized = SearchText.normalize(line);
            for (String needle : text.needles()) {
                if (normalized.contains(needle)) {
                    return true;
                }
            }
        }
        return pattern != null && pattern.find(line);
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
