package gg.moonrise.hawkeye.core.storage.index;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.serialize.ItemText;
import gg.moonrise.hawkeye.util.serialize.ItemTexts;
import gg.moonrise.hawkeye.util.serialize.PayloadTexts;
import gg.moonrise.hawkeye.util.text.SearchText;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The item text trigrams of a segment's rows, for the {@link TextIndex}: the distinct names and lore lines of
 * every item in the rows' payloads ({@link PayloadTexts}), each with the units holding it, then their trigrams
 * ({@link SearchText#grams}) with the union of those units. Payloads repeat (the same stack moved again and
 * again), so a payload already read is not read again. Not thread-safe.
 */
public final class TextGrams {

    /** The highest unit bit; it stands for that unit and every later one. */
    public static final int LAST_UNIT_BIT = 62;

    /** Payloads of up to this many bytes are remembered. */
    private static final int REMEMBERED_BYTES = 8_192;

    /** At most this many payloads are remembered. */
    private static final int REMEMBERED = 65_536;

    private final ItemTexts reader = new ItemTexts();
    private final Map<ByteBuffer, List<ItemText>> payloads = new HashMap<>();
    private final Map<String, Long> names = new HashMap<>();
    private final Map<String, Long> lore = new HashMap<>();
    private int unitCount;

    /**
     * The trigrams of an encoded segment's rows.
     *
     * @param rows     the rows, in the order they were encoded in
     * @param rowUnits per row, the unit it is stored in ({@code PackedSegment#rowUnits})
     * @return the trigrams and their units
     */
    public static @NotNull SegmentTexts of(@NotNull List<EventRow> rows, int @NotNull [] rowUnits) {
        if (rows.size() != rowUnits.length) {
            throw new IllegalArgumentException(rows.size() + " rows but " + rowUnits.length + " units");
        }
        TextGrams grams = new TextGrams();
        for (int i = 0; i < rowUnits.length; i++) {
            grams.add(rows.get(i).data(), rowUnits[i]);
        }
        return grams.build();
    }

    /**
     * The bit of a unit in a unit mask: bit {@code min(unit, 62)}, so the highest bit stands for every unit from
     * {@link #LAST_UNIT_BIT} on and a mask is never negative.
     *
     * @param unit the unit
     * @return its bit
     */
    public static long unitBit(int unit) {
        return 1L << Math.min(unit, LAST_UNIT_BIT);
    }

    /**
     * Whether a unit mask names a unit.
     *
     * @param mask the mask
     * @param unit the unit
     * @return {@code true} when the unit's bit is set
     */
    public static boolean names(long mask, int unit) {
        return (mask & unitBit(unit)) != 0;
    }

    /**
     * Sets how many units the segment has, when its last units hold no row that was added.
     *
     * @param count the unit count
     */
    public void units(int count) {
        unitCount = Math.max(unitCount, count);
    }

    /**
     * Adds a row's payload.
     *
     * @param data the payload, or {@code null}
     * @param unit the unit the row is stored in
     */
    public void add(byte @Nullable [] data, int unit) {
        unitCount = Math.max(unitCount, unit + 1);
        if (data == null || !PayloadCodec.holdsItems(data)) {
            return;
        }
        List<ItemText> items;
        if (data.length <= REMEMBERED_BYTES) {
            ByteBuffer key = ByteBuffer.wrap(data);
            items = payloads.get(key);
            if (items == null) {
                items = PayloadTexts.of(data, reader);
                if (payloads.size() >= REMEMBERED) {
                    payloads.clear();
                }
                payloads.put(key, items);
            }
        } else {
            items = PayloadTexts.of(data, reader);
        }
        long bit = unitBit(unit);
        for (ItemText item : items) {
            item.names().forEach(text -> names.merge(text, bit, (a, b) -> a | b));
            item.lore().forEach(text -> lore.merge(text, bit, (a, b) -> a | b));
        }
    }

    /**
     * The trigrams of everything added.
     *
     * @return the distinct trigrams, ascending, with their units
     */
    public @NotNull SegmentTexts build() {
        Map<Long, Long> grams = new HashMap<>();
        names.forEach((text, units) -> SearchText.grams(text, false, gram -> grams.merge(gram, units, (a, b) -> a | b)));
        lore.forEach((text, units) -> SearchText.grams(text, true, gram -> grams.merge(gram, units, (a, b) -> a | b)));
        long[] sorted = grams.keySet().stream().mapToLong(Long::longValue).sorted().toArray();
        long[] units = new long[sorted.length];
        for (int i = 0; i < sorted.length; i++) {
            units[i] = grams.get(sorted[i]);
        }
        return new SegmentTexts(sorted, units, unitCount);
    }
}
