package gg.moonrise.hawkeye.util.serialize;

import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.compound;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.item;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.list;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.str;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.nbt.NbtGzip;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

public class ItemTextsTest {

    /** A 1.21.1 item: the name and each lore line as the JSON form in a string. */
    private static final byte[] JSON_SHAPES = item("minecraft:diamond_sword", compound(
            "minecraft:custom_name", str("{\"text\":\"\",\"extra\":[{\"text\":\"Ex\",\"color\":\"gold\"},"
                    + "{\"text\":\"calibur\",\"bold\":true}]}"),
            "minecraft:enchantments", compound("levels", compound("minecraft:sharpness", new NbtTag.NbtInt(5))),
            "minecraft:lore", list(NbtTag.STRING, str("{\"text\":\"Forged in \\u00a7cfire\"}"), str("\"\""),
                    str("[Plain] line"))));

    /** A 1.21.5+ item: a gradient name, one component per letter, and lore as components. */
    private static final byte[] NBT_SHAPES = item("minecraft:netherite_axe", compound(
            "minecraft:item_name", str("Frost Axe"),
            "minecraft:custom_name", compound("text", str(""), "extra", list(NbtTag.COMPOUND,
                    compound("text", str("I"), "color", str("#00ffff")),
                    compound("text", str("c"), "color", str("#22eeff")),
                    compound("text", str("e"), "color", str("#44ddff")))),
            "minecraft:lore", list(NbtTag.COMPOUND,
                    compound("", str("Soulbound")),
                    compound("text", str("Owner: "), "extra", list(NbtTag.STRING, str("Alex")),
                            "italic", new NbtTag.NbtByte((byte) 0)))));

    @Test
    public void readsNamesAndLoreInEveryStoredShape() {
        assertEquals(List.of(new ItemText(List.of("excalibur"), List.of("forged in fire", "[plain] line"))),
                ItemTexts.of(JSON_SHAPES), "JSON strings, a blank line left out, text that only looks like JSON");
        assertEquals(List.of(new ItemText(List.of("frost axe", "ice"), List.of("soulbound", "owner: alex"))),
                ItemTexts.of(NBT_SHAPES), "a gradient reads as one word");
        assertEquals(ItemTexts.of(NBT_SHAPES), ItemTexts.of(NbtGzip.gzip(NBT_SHAPES)), "gzip NBT reads the same");
        assertEquals(List.of(), ItemTexts.of(item("minecraft:stone", compound())));
    }

    @Test
    public void readsTheItemsInsideShulkerBoxesAndBundles() {
        byte[] shulker = item("minecraft:shulker_box", compound(
                "minecraft:custom_name", str("Loot"),
                "minecraft:container", list(NbtTag.COMPOUND,
                        compound("slot", new NbtTag.NbtInt(0), "item", compound("id", str("minecraft:stone"),
                                "count", new NbtTag.NbtInt(1))),
                        compound("slot", new NbtTag.NbtInt(3), "item", compound("id", str("minecraft:bundle"),
                                "count", new NbtTag.NbtInt(1), "components", compound(
                                        "minecraft:bundle_contents", list(NbtTag.COMPOUND, compound(
                                                "id", str("minecraft:diamond"), "count", new NbtTag.NbtInt(2),
                                                "components", compound("minecraft:lore",
                                                        list(NbtTag.STRING, str("Stolen")))))))))));
        assertEquals(List.of(new ItemText(List.of("loot"), List.of()), new ItemText(List.of(), List.of("stolen"))),
                ItemTexts.of(shulker));
        assertTrue(new ItemSearch(Set.of(), Set.of("stolen")).matches(ItemTexts.of(shulker)));
        assertFalse(new ItemSearch(Set.of("loot"), Set.of("stolen")).matches(ItemTexts.of(shulker)),
                "name and lore must be on one item");

        // A crafted item nested past MAX_DEPTH stops the scan instead of recursing on: its innermost name is never
        // read (the guard against hostile payloads in searches and the text index).
        NbtTag.NbtCompound inner = compound("id", str("minecraft:diamond"), "count", new NbtTag.NbtInt(1),
                "components", compound("minecraft:custom_name", str("Deepest")));
        for (int level = 0; level < ItemTexts.MAX_DEPTH; level++) {
            inner = compound("id", str("minecraft:shulker_box"), "count", new NbtTag.NbtInt(1), "components",
                    compound("minecraft:container", list(NbtTag.COMPOUND,
                            compound("slot", new NbtTag.NbtInt(0), "item", inner))));
        }
        byte[] deep = item("minecraft:shulker_box", compound("minecraft:container", list(NbtTag.COMPOUND,
                compound("slot", new NbtTag.NbtInt(0), "item", inner))));
        assertFalse(new ItemSearch(Set.of("deepest"), Set.of()).matches(ItemTexts.of(deep)));
    }

    @Test
    public void readsEnchantmentsAndCustomDataInDetailForTheSameItemSearch() {
        byte[] book = item("minecraft:enchanted_book", compound(
                "minecraft:stored_enchantments", compound("minecraft:mending", new NbtTag.NbtInt(1)),
                "minecraft:custom_data", compound("Tier", str("Legendary"), "stats",
                        compound("kills", new NbtTag.NbtInt(12)))));
        byte[] tooltip = item("minecraft:diamond_sword", compound("minecraft:enchantments", compound(
                "levels", compound("sharpness", new NbtTag.NbtInt(3)), "show_in_tooltip", new NbtTag.NbtByte((byte) 0))));
        byte[] plain = item("minecraft:stone", compound("minecraft:damage", new NbtTag.NbtInt(4)));
        ItemTexts detail = new ItemTexts(true);
        assertEquals(List.of(new ItemText(List.of(), List.of(), Map.of("minecraft:mending", 1),
                List.of("tier", "legendary", "stats", "kills", "12"), true)), detail.read(book, 0, book.length),
                "the flat 1.21.5+ form, an enchanted book's stored enchantments, nested custom data");
        assertEquals(Map.of("minecraft:sharpness", 3), detail.read(tooltip, 0, tooltip.length).getFirst()
                .enchantments(), "the {levels:} form up to 1.21.4, its tooltip flag not an enchantment");
        assertEquals(List.of(ItemText.PLAIN), detail.read(plain, 0, plain.length), "every item has an entry");
        assertEquals(List.of(), ItemTexts.of(book), "without detail only names and lore are read");

        List<ItemText> excalibur = detail.read(JSON_SHAPES, 0, JSON_SHAPES.length);
        assertTrue(search(Set.of("excalibur"), Set.of(new ItemSearch.Enchantment("minecraft:sharpness", 5, 5)),
                Set.of(), ItemSearch.Custom.ANY).matches(excalibur));
        assertFalse(search(Set.of("excalibur"), Set.of(new ItemSearch.Enchantment("minecraft:sharpness", 6, 9)),
                Set.of(), ItemSearch.Custom.ANY).matches(excalibur), "a level outside the range");
        assertTrue(search(Set.of(), Set.of(), Set.of("legend"), ItemSearch.Custom.WITH)
                .matches(detail.read(book, 0, book.length)));
        assertTrue(search(Set.of(), Set.of(), Set.of(), ItemSearch.Custom.WITHOUT)
                .matches(detail.read(plain, 0, plain.length)), "a damaged stone has no custom metadata");
        assertFalse(search(Set.of(), Set.of(), Set.of(), ItemSearch.Custom.WITHOUT).matches(excalibur));

        byte[] shulker = item("minecraft:shulker_box", compound("minecraft:custom_name", str("Loot"),
                "minecraft:container", list(NbtTag.COMPOUND, compound("slot", new NbtTag.NbtInt(0), "item",
                        compound("id", str("minecraft:enchanted_book"), "count", new NbtTag.NbtInt(1), "components",
                                compound("minecraft:stored_enchantments",
                                        compound("minecraft:mending", new NbtTag.NbtInt(1))))))));
        List<ItemText> nested = detail.read(shulker, 0, shulker.length);
        assertTrue(search(Set.of(), Set.of(ItemSearch.Enchantment.any("minecraft:mending")), Set.of(),
                ItemSearch.Custom.ANY).matches(nested), "an item inside a shulker box");
        assertFalse(search(Set.of("loot"), Set.of(ItemSearch.Enchantment.any("minecraft:mending")), Set.of(),
                ItemSearch.Custom.ANY).matches(nested), "the name and the enchantment are on different items");
    }

    private static ItemSearch search(Set<String> names, Set<ItemSearch.Enchantment> enchantments, Set<String> data,
            ItemSearch.Custom custom) {
        return new ItemSearch(names, Set.of(), enchantments, data, custom);
    }

    @Test
    public void malformedBytesNeverThrow() {
        for (int cut = 0; cut < NBT_SHAPES.length; cut++) {
            ItemTexts.of(Arrays.copyOf(NBT_SHAPES, cut));
        }
        Random random = new Random(3);
        for (int i = 0; i < 2_000; i++) {
            byte[] noise = new byte[random.nextInt(64)];
            random.nextBytes(noise);
            if (noise.length > 0) {
                noise[0] = NbtTag.COMPOUND;
            }
            ItemTexts.of(noise);
        }
        assertEquals(List.of(), ItemTexts.of("not nbt".getBytes(StandardCharsets.UTF_8)));
        assertEquals(List.of(), ItemTexts.of(new byte[] {0x1f, (byte) 0x8b, 1, 2}), "broken gzip");
    }

    @Test
    public void payloadsHandOverEveryItemTheyHold() {
        byte[] plain = item("minecraft:stone", compound());
        assertEquals(ItemTexts.of(JSON_SHAPES), PayloadTexts.of(PayloadCodec.encode(new Payload.Item(JSON_SHAPES))));
        assertEquals(List.of(ItemTexts.of(JSON_SHAPES).getFirst(), ItemTexts.of(NBT_SHAPES).getFirst()),
                PayloadTexts.of(PayloadCodec.encode(new Payload.Inventory(List.of(new Payload.Slot(0, plain),
                        new Payload.Slot(4, JSON_SHAPES), new Payload.Slot(9, NBT_SHAPES))))));
        assertEquals(ItemTexts.of(NBT_SHAPES), PayloadTexts.of(PayloadCodec.encode(new Payload.Snapshot("died",
                List.of(new Payload.Slot(Payload.Snapshot.CURSOR, NBT_SHAPES))))));
        assertEquals(ItemTexts.of(NBT_SHAPES), PayloadTexts.of(PayloadCodec.encode(new Payload.VirtualItem("Backpack",
                NBT_SHAPES))));
        assertEquals(List.of(), PayloadTexts.of(PayloadCodec.encode(new Payload.VirtualItem("Backpack",
                new byte[0]))));
        byte[] chat = PayloadCodec.encode(new Payload.Text("Excalibur is mine"));
        assertEquals(List.of(), PayloadTexts.of(chat), "only items are searched, never chat");
        assertFalse(PayloadCodec.holdsItems(chat));
        assertTrue(PayloadCodec.holdsItems(PayloadCodec.encode(new Payload.Item(plain))));
    }

    @Test
    public void searchesAreCaseInsensitiveContainsOnPlainText() {
        List<ItemText> axe = ItemTexts.of(NBT_SHAPES);
        assertTrue(new ItemSearch(Set.of("ICE"), Set.of()).matches(axe));
        assertTrue(new ItemSearch(Set.of("rost ax"), Set.of()).matches(axe), "the item name component counts");
        assertTrue(new ItemSearch(Set.of("nothing", "ice"), Set.of("owner: al")).matches(axe), "any needle");
        assertFalse(new ItemSearch(Set.of("excalibur"), Set.of()).matches(axe));
        assertFalse(new ItemSearch(Set.of(), Set.of("ice")).matches(axe), "a name is not lore");
        assertTrue(ItemSearch.NONE.matches(List.of()));
    }
}
