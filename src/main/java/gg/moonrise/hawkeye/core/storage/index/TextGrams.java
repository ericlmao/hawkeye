package gg.moonrise.hawkeye.core.storage.index;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.serialize.ItemText;
import gg.moonrise.hawkeye.util.serialize.PayloadTexts;
import gg.moonrise.hawkeye.util.text.SearchText;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The item text trigrams of a segment's rows, for the {@link TextIndex}: the distinct names and lore lines of
 * every item in the rows' payloads ({@link PayloadTexts}), then their trigrams ({@link SearchText#grams}).
 * Payloads repeat (the same stack moved again and again), so a payload already seen is not read again.
 */
public final class TextGrams {

    /** Payloads of up to this many bytes are remembered as seen. */
    private static final int SEEN_BYTES = 8_192;

    /** At most this many payloads are remembered. */
    private static final int SEEN_LIMIT = 65_536;

    private final Set<ByteBuffer> seen = new HashSet<>();
    private final Set<String> names = new HashSet<>();
    private final Set<String> lore = new HashSet<>();

    /**
     * The trigrams of some rows.
     *
     * @param rows the rows
     * @return the distinct trigrams, ascending
     */
    public static long @NotNull [] of(@NotNull List<EventRow> rows) {
        TextGrams grams = new TextGrams();
        rows.forEach(row -> grams.add(row.data()));
        return grams.build();
    }

    /**
     * Adds a row's payload.
     *
     * @param data the payload, or {@code null}
     */
    public void add(byte @Nullable [] data) {
        if (data == null || !PayloadCodec.holdsItems(data)) {
            return;
        }
        if (data.length <= SEEN_BYTES && seen.size() < SEEN_LIMIT && !seen.add(ByteBuffer.wrap(data))) {
            return;
        }
        for (ItemText item : PayloadTexts.of(data)) {
            names.addAll(item.names());
            lore.addAll(item.lore());
        }
    }

    /**
     * The trigrams of everything added.
     *
     * @return the distinct trigrams, ascending
     */
    public long @NotNull [] build() {
        long[][] out = {new long[256]};
        int[] size = {0};
        names.forEach(text -> SearchText.grams(text, false, gram -> append(out, size, gram)));
        lore.forEach(text -> SearchText.grams(text, true, gram -> append(out, size, gram)));
        return Arrays.stream(out[0], 0, size[0]).sorted().distinct().toArray();
    }

    private static void append(long @NotNull [] @NotNull [] out, int @NotNull [] size, long gram) {
        if (size[0] == out[0].length) {
            out[0] = Arrays.copyOf(out[0], out[0].length * 2);
        }
        out[0][size[0]++] = gram;
    }
}
