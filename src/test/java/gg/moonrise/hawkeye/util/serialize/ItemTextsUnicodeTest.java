package gg.moonrise.hawkeye.util.serialize;

import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.compound;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.item;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.str;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import gg.moonrise.hawkeye.util.text.SearchText;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.UTFDataFormatException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * NBT strings that are not ASCII (a {@code §} colour code, accents, other scripts, NUL, characters outside the
 * basic plane) are decoded in place as modified UTF-8: the same text as {@code DataInputStream#readUTF}, and the
 * same input refused.
 */
public class ItemTextsUnicodeTest {

    private static final String ALPHABET = "abcXYZ §éÿĀ€中文字\u0000\u007f\u0080\u07ff\u0800\uffff";

    @Test
    public void namesReadLikeDataInput() {
        Random random = new Random(1_210);
        for (int i = 0; i < 400; i++) {
            StringBuilder name = new StringBuilder("N");
            int length = random.nextInt(40);
            for (int c = 0; c < length; c++) {
                if (random.nextInt(10) == 0) {
                    name.appendCodePoint(0x1F600 + random.nextInt(80));
                } else {
                    name.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
                }
            }
            String expected = SearchText.normalize(name.toString()).strip();
            List<ItemText> texts = ItemTexts.of(item("minecraft:stick", compound("minecraft:custom_name",
                    str(name.toString()))));
            assertEquals(List.of(new ItemText(List.of(expected), List.of())), texts, name.toString());
        }
    }

    @Test
    public void malformedStringsAreRefusedLikeDataInput() {
        byte[] good = item("minecraft:stick", compound("minecraft:custom_name", str("Né中")));
        byte[] encoded = "Né中".getBytes(StandardCharsets.UTF_8);
        int at = indexOf(good, encoded);
        for (byte[] bad : List.of(
                replace(good, at + 2, (byte) 0x41),
                replace(good, at + 4, (byte) 0xC3),
                replace(good, at + 1, (byte) 0xF0),
                replace(good, at + 1, (byte) 0x80))) {
            assertEquals(List.of(), ItemTexts.of(bad), "a name that is not modified UTF-8 is not read");
            byte[] framed = new byte[encoded.length + 2];
            framed[1] = (byte) encoded.length;
            System.arraycopy(bad, at, framed, 2, encoded.length);
            assertThrows(UTFDataFormatException.class,
                    () -> new DataInputStream(new ByteArrayInputStream(framed)).readUTF());
        }
    }

    private static int indexOf(byte[] bytes, byte[] part) {
        for (int i = 0; i + part.length <= bytes.length; i++) {
            if (Arrays.equals(bytes, i, i + part.length, part, 0, part.length)) {
                return i;
            }
        }
        throw new AssertionError("not found");
    }

    private static byte[] replace(byte[] bytes, int at, byte value) {
        byte[] copy = bytes.clone();
        copy[at] = value;
        return copy;
    }
}
