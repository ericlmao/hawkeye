package gg.moonrise.hawkeye.util.serialize;

import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * The searchable texts of every item an event's payload holds ({@link PayloadCodec#forEachItem}, then
 * {@link ItemTexts}): the item of an item event, each slot of a broken container or a player snapshot, the
 * item of a virtual container, and the items inside any of them.
 */
public final class PayloadTexts {

    private PayloadTexts() {
    }

    /**
     * The texts of a payload's items.
     *
     * @param data the tagged payload bytes
     * @return one entry per item with a name or lore; empty for a payload without items
     */
    public static @NotNull List<ItemText> of(byte @NotNull [] data) {
        return of(data, new ItemTexts());
    }

    /**
     * The texts of a payload's items, read with a reader that remembers string components across calls.
     *
     * @param data   the tagged payload bytes
     * @param reader the reader (one per thread)
     * @return one entry per item with a name or lore; empty for a payload without items
     */
    public static @NotNull List<ItemText> of(byte @NotNull [] data, @NotNull ItemTexts reader) {
        List<ItemText> out = new ArrayList<>(1);
        PayloadCodec.forEachItem(data, (bytes, offset, length) -> out.addAll(reader.read(bytes, offset, length)));
        return out;
    }
}
