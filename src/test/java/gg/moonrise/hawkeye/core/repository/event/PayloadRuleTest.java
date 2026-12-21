package gg.moonrise.hawkeye.core.repository.event;

import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.compound;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.item;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.list;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.str;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.TextSearch;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

public class PayloadRuleTest {

    private static final byte[] CHAT = PayloadCodec.encode(new Payload.Text("Selling DIAMONDS at /warp shop"));
    /** Long enough to be stored deflated. */
    private static final byte[] LONG_COMMAND = PayloadCodec.encode(new Payload.Text("/msg alex " + "x".repeat(300)
            + " the Secret base"));
    private static final byte[] NAMED = PayloadCodec.encode(new Payload.Item(item("minecraft:diamond_sword",
            compound("minecraft:custom_name", str("Excalibur")))));

    @Test
    public void aTextSearchReadsOnlyChatAndCommandsAsLiteralsOrPatterns() {
        PayloadRule literal = text(Set.of("diamonds at", "nothing"), "");
        assertTrue(literal.test(CHAT), "a case-insensitive contains, any needle");
        assertFalse(literal.test(NAMED), "an item's name is not chat");
        assertFalse(literal.test(null), "a row without text never matches");
        assertTrue(text(Set.of("secret base"), "").test(LONG_COMMAND), "deflated text reads the same");
        assertTrue(text(Set.of(), "/warp\\s+\\w+$").test(CHAT));
        assertTrue(text(Set.of(), "diamonds|emeralds").test(CHAT), "a pattern ignores case");
        assertFalse(text(Set.of(), "^diamonds").test(CHAT));

        // Exponential in a backtracking engine (2^60 paths at every position, most reading no character); linear here.
        PayloadRule backtracking = text(Set.of(), "(|)".repeat(60) + "(x+x+)+y$");
        assertFalse(assertTimeoutPreemptively(Duration.ofSeconds(10), () -> backtracking.test(LONG_COMMAND)));
    }

    @Test
    public void aSearchForItemsWithoutCustomMetadataKeepsPlainStacks() {
        PayloadRule plain = new PayloadRule(new ItemSearch(Set.of(), Set.of(), Set.of(), Set.of(),
                ItemSearch.Custom.WITHOUT), TextSearch.NONE);
        assertTrue(plain.test(null), "a plain stack is stored without a payload");
        assertTrue(plain.test(PayloadCodec.encode(new Payload.VirtualItem("Backpack", new byte[0]))));
        assertTrue(plain.test(PayloadCodec.encode(new Payload.Item(item("minecraft:stone", compound())))));
        assertFalse(plain.test(NAMED));
        assertFalse(plain.test(PayloadCodec.encode(new Payload.Inventory(List.of(new Payload.Slot(0,
                item("minecraft:diamond_sword", compound("minecraft:custom_name", str("Excalibur")))))))),
                "a snapshot's only item is named");
        assertFalse(plain.test(CHAT), "chat holds no item");
        assertFalse(plain.test(PayloadCodec.encode(new Payload.Item(item("minecraft:shulker_box", compound(
                "minecraft:container", list(NbtTag.COMPOUND, compound("slot", new NbtTag.NbtInt(0), "item",
                        compound("id", str("minecraft:diamond_sword"), "count", new NbtTag.NbtInt(1), "components",
                                compound("minecraft:custom_name", str("Excalibur")))))))))),
                "a plain box holding a named sword is not a plain stack");

        PayloadRule named = new PayloadRule(new ItemSearch(Set.of(), Set.of(), Set.of(), Set.of(),
                ItemSearch.Custom.WITH), TextSearch.NONE);
        assertFalse(named.test(null));
        assertTrue(named.test(NAMED));
    }

    private static PayloadRule text(Set<String> needles, String pattern) {
        return new PayloadRule(ItemSearch.NONE, new TextSearch(needles, pattern));
    }
}
