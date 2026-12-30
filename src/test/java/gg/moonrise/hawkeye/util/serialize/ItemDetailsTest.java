package gg.moonrise.hawkeye.util.serialize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.util.nbt.NbtGzip;
import gg.moonrise.hawkeye.util.nbt.NbtRoot;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

public class ItemDetailsTest {

    private static final String WRITTEN_BOOK = "minecraft:written_book";
    private static final String WRITTEN_CONTENT = "minecraft:written_book_content";

    @Test
    public void aBookHasItsTitleAuthorAndPagesInEveryStoredForm() {
        byte[] bytes = item(WRITTEN_BOOK, compound(WRITTEN_CONTENT, compound(
                "pages", list(NbtTag.COMPOUND,
                        compound("raw", compound("text", str("Chapter one"), "color", str("red"),
                                "bold", new NbtTag.NbtByte((byte) 1))),
                        compound("raw", str("Plain [two]"), "filtered", str("****")),
                        compound("text", str("Bare compound"), "extra", list(NbtTag.STRING, str("!"))),
                        compound("", str("Wrapped string"))),
                "title", compound("raw", str("Diary")),
                "author", str("Alex"),
                "generation", new NbtTag.NbtInt(0),
                "resolved", new NbtTag.NbtByte((byte) 1))));
        ItemDetails details = ItemDetails.of(bytes).orElseThrow();
        ItemDetails.BookContent book = details.book().orElseThrow();
        assertTrue(book.signed());
        assertEquals("Diary", book.title());
        assertEquals("Alex", book.author());
        assertEquals(List.of("Chapter one", "Plain [two]", "Bare compound!", "Wrapped string"), plainPages(book));
        Component first = book.pages().getFirst();
        assertEquals(NamedTextColor.RED, first.color());
        assertEquals(TextDecoration.State.TRUE, first.decoration(TextDecoration.BOLD));
        assertFalse(details.isEmpty());
        assertEquals(details, ItemDetails.of(NbtGzip.gzip(bytes)).orElseThrow(), "gzip NBT reads the same");

        ItemDetails.BookContent strings = book(WRITTEN_BOOK, WRITTEN_CONTENT, compound(
                "pages", list(NbtTag.STRING, str("first"), str("{\"text\":\"json\",\"italic\":true}")),
                "title", str("Notes"),
                "author", str("Steve")));
        assertEquals("Notes", strings.title(), "a bare title");
        assertEquals(List.of("first", "json"), plainPages(strings));
        assertEquals(TextDecoration.State.TRUE, strings.pages().get(1).decoration(TextDecoration.ITALIC));

        ItemDetails.BookContent draft = book("minecraft:writable_book", "minecraft:writable_book_content", compound(
                "pages", list(NbtTag.COMPOUND, compound("raw", str("draft {not json")),
                        compound("", str("[Chapter]")))));
        assertFalse(draft.signed(), "a book and quill");
        assertEquals("", draft.title());
        assertEquals("", draft.author());
        assertEquals(List.of(Component.text("draft {not json"), Component.text("[Chapter]")), draft.pages());
    }

    @Test
    public void clickEventsInPagesAreDropped() {
        ItemDetails.BookContent book = book(WRITTEN_BOOK, WRITTEN_CONTENT, compound(
                "pages", list(NbtTag.COMPOUND,
                        compound("text", str("click me"), "click_event",
                                compound("action", str("run_command"), "command", str("/op Griefer"))),
                        compound("raw", str("{\"text\":\"old\",\"clickEvent\":{\"action\":\"run_command\","
                                + "\"value\":\"/op Griefer\"}}"))),
                "title", str("Trap"),
                "author", str("Griefer")));
        assertEquals(List.of("click me", "old"), plainPages(book));
        book.pages().forEach(page -> assertNull(page.clickEvent(), page.toString()));
    }

    @Test
    public void aCustomNameIsATextComponent() {
        Component compound = name(compound("text", str("Excalibur"), "color", str("gold")));
        assertEquals("Excalibur", plain(compound));
        assertEquals(NamedTextColor.GOLD, compound.color());
        assertEquals(Component.text("Wand"), name(str("Wand")));
        assertEquals("Big Stick", plain(name(list(NbtTag.STRING, str("Big "), str("Stick")))));
        Component legacy = name(str("{\"text\":\"Old\",\"color\":\"aqua\"}"));
        assertEquals("Old", plain(legacy));
        assertEquals(NamedTextColor.AQUA, legacy.color());
    }

    @Test
    public void enchantmentsAndStoredEnchantmentsAreReadInTheNewAndTheOldForm() {
        assertEquals(List.of(new ItemDetails.Enchantment("minecraft:sharpness", 5),
                new ItemDetails.Enchantment("minecraft:unbreaking", 3)),
                details("minecraft:diamond_sword", "minecraft:enchantments", compound("minecraft:sharpness",
                        new NbtTag.NbtInt(5), "minecraft:unbreaking", new NbtTag.NbtInt(3))).enchantments());
        assertEquals(List.of(new ItemDetails.Enchantment("minecraft:power", 4)),
                details("minecraft:bow", "minecraft:enchantments", compound("levels", compound("minecraft:power",
                        new NbtTag.NbtInt(4)), "show_in_tooltip", new NbtTag.NbtByte((byte) 0))).enchantments());

        ItemDetails book = details("minecraft:enchanted_book", "minecraft:stored_enchantments",
                compound("minecraft:mending", new NbtTag.NbtInt(1)));
        assertEquals(List.of(new ItemDetails.Enchantment("minecraft:mending", 1)), book.enchantments());
        assertTrue(book.book().isEmpty(), "an enchanted book is not a written book");
    }

    @Test
    public void malformedComponentsDegradeAndBytesThatAreNotItemNbtHaveNoDetails() {
        ItemDetails details = details(WRITTEN_BOOK,
                "minecraft:custom_name", new NbtTag.NbtInt(7),
                "minecraft:enchantments", compound("minecraft:sharpness", str("five")),
                WRITTEN_CONTENT, compound(
                        "pages", list(NbtTag.INT, new NbtTag.NbtInt(1)),
                        "title", new NbtTag.NbtInt(3)));
        assertTrue(details.name().isEmpty());
        assertTrue(details.enchantments().isEmpty());
        ItemDetails.BookContent book = details.book().orElseThrow();
        assertEquals("", book.title());
        assertEquals(List.of(Component.empty()), book.pages());
        assertEquals(List.of("kept"), plainPages(book(WRITTEN_BOOK, WRITTEN_CONTENT, compound("pages",
                list(NbtTag.COMPOUND, compound("text", str("kept"), "color", new NbtTag.NbtInt(-1),
                        "hover_event", compound("action", str("nonsense"))))))), "an unreadable style");

        assertTrue(ItemDetails.of(ItemSummaryTest.item("minecraft:stone", 64)).orElseThrow().isEmpty());
        assertTrue(details("minecraft:leather_helmet", "minecraft:dyed_color", new NbtTag.NbtInt(0xff0000)).isEmpty(),
                "components that show nothing here");
        assertTrue(ItemDetails.of(new byte[] {(byte) 0xac, (byte) 0xed, 0, 5}).isEmpty(), "Java serialization");
        assertTrue(ItemDetails.of(new byte[] {10, 0}).isEmpty(), "truncated NBT");
        assertTrue(ItemDetails.of(new byte[0]).isEmpty(), "no bytes");
        assertTrue(ItemDetails.of(new byte[] {1, 2, 3, 4, 5, 6}).isEmpty(), "garbage");
    }

    private static @NotNull ItemDetails details(@NotNull String id, @NotNull Object... components) {
        return ItemDetails.of(item(id, compound(components))).orElseThrow();
    }

    private static @NotNull ItemDetails.BookContent book(@NotNull String id, @NotNull String component,
            @NotNull NbtTag.NbtCompound content) {
        return details(id, component, content).book().orElseThrow();
    }

    private static @NotNull Component name(@NotNull NbtTag stored) {
        return details("minecraft:stick", "minecraft:custom_name", stored).name().orElseThrow();
    }

    private static @NotNull List<String> plainPages(@NotNull ItemDetails.BookContent book) {
        return book.pages().stream().map(ItemDetailsTest::plain).toList();
    }

    /**
     * The raw NBT of an item with data components, as Paper writes it.
     *
     * @param id         the material
     * @param components the {@code components} compound
     * @return the bytes
     */
    public static byte @NotNull [] item(@NotNull String id, @NotNull NbtTag.NbtCompound components) {
        return new NbtRoot("", compound("id", str(id), "count", new NbtTag.NbtInt(1),
                "components", components, "DataVersion", new NbtTag.NbtInt(4800))).write();
    }

    /**
     * A compound from alternating keys and tags.
     *
     * @param entries key, tag, key, tag, ...
     * @return the compound
     */
    public static @NotNull NbtTag.NbtCompound compound(@NotNull Object... entries) {
        Map<String, NbtTag> values = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            values.put((String) entries[i], (NbtTag) entries[i + 1]);
        }
        return new NbtTag.NbtCompound(values);
    }

    /**
     * A list of one element type.
     *
     * @param type     the element type id
     * @param elements the elements
     * @return the list
     */
    public static @NotNull NbtTag.NbtList list(int type, @NotNull NbtTag... elements) {
        return NbtTag.NbtList.of(type, elements);
    }

    /**
     * A string tag.
     *
     * @param value the value
     * @return the tag
     */
    public static @NotNull NbtTag.NbtString str(@NotNull String value) {
        return new NbtTag.NbtString(value);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }
}
