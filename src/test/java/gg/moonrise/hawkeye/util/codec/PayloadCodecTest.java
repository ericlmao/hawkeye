package gg.moonrise.hawkeye.util.codec;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignSides;
import gg.moonrise.hawkeye.entity.payload.SignStyle;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.zip.Deflater;
import org.junit.jupiter.api.Test;

public class PayloadCodecTest {

    @Test
    public void roundTripsEveryPayloadType() {
        List<Payload> payloads = List.of(
                new Payload.Text("hello world"),
                new Payload.Text(""),
                new Payload.Sign(SignSides.EMPTY, new SignSides(List.of("{\"text\":\"a\"}", "b"), List.of("c"))),
                new Payload.Sign(new SignSides(List.of("a"), List.of()), SignSides.EMPTY,
                        new SignStyle("light_blue", true, "black", false, true)),
                new Payload.Sign(SignSides.EMPTY, SignSides.EMPTY, new SignStyle("black", false, "red", true, false)),
                new Payload.Sign(new SignSides(List.of("[Shop]"), List.of()), SignSides.EMPTY, SignStyle.PLAIN,
                        new byte[] {10, 0, 0}),
                new Payload.Item(new byte[] {1, 2, 3}),
                new Payload.Inventory(List.of(), new byte[] {10, 0, 0}),
                new Payload.Inventory(List.of(new Payload.Slot(1, new byte[] {9})), new byte[] {10, 0, 0}),
                new Payload.Inventory(List.of(new Payload.Slot(0, new byte[] {9}), new Payload.Slot(26,
                        new byte[] {8, 7}))),
                new Payload.Entity(new byte[] {4, 5}),
                new Payload.EntityRef(UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e")),
                new Payload.Snapshot("ender_pearl to world_nether 10 64 -5", List.of(new Payload.Slot(0,
                        new byte[] {10, 0, 0}), new Payload.Slot(40, new byte[] {6}),
                        new Payload.Slot(Payload.Snapshot.CURSOR, new byte[] {5, 4}))),
                new Payload.Snapshot("", List.of(new Payload.Slot(36, new byte[] {1}))),
                new Payload.Snapshot("", List.of()),
                new Payload.VirtualItem("ender_chest (Steve)", new byte[] {10, 0, 0, 8}),
                new Payload.VirtualItem("Vault #1", new byte[0]),
                new Payload.VirtualItem("", new byte[0]),
                new Payload.EntityInfo(UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e"), "august4496", 20),
                new Payload.EntityInfo(new UUID(0, 1), "", 0));
        for (Payload payload : payloads) {
            assertEquals(payload, PayloadCodec.decode(PayloadCodec.encode(payload)), payload.toString());
        }
    }

    @Test
    public void textIsStoredAsItIsAndDeflatedRowsOfEarlierBuildsStillRead() {
        String text = "/give @a minecraft:diamond 64 ".repeat(40);
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        byte[] encoded = PayloadCodec.encode(new Payload.Text(text));
        assertEquals(1, encoded[0]);
        assertArrayEquals(body, Arrays.copyOfRange(encoded, 1, encoded.length));
        assertArrayEquals(new byte[] {1, 'h', 'i'}, PayloadCodec.encode(new Payload.Text("hi")));

        // Earlier builds deflated text and sign bodies of 128 bytes or more (tag | 0x80).
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        deflater.setInput(body);
        deflater.finish();
        byte[] deflated = new byte[body.length];
        int length = deflater.deflate(deflated);
        deflater.end();
        byte[] old = new byte[length + 1];
        old[0] = (byte) 0x81;
        System.arraycopy(deflated, 0, old, 1, length);
        assertEquals(new Payload.Text(text), PayloadCodec.decode(old));
    }

    @Test
    public void snapshotsAndVirtualItemsAreTaggedAndKeepTheirItemBytesAsTheyAre() {
        byte[] item = {10, 0, 0, 8, 0, 2, 'i', 'd', 0, 1, 'x', 0};
        byte[] encoded = PayloadCodec.encode(new Payload.Snapshot("x".repeat(300),
                List.of(new Payload.Slot(3, item), new Payload.Slot(4, item))));
        assertEquals(7, encoded[0]);
        assertTrue(encoded.length > 300 + 2 * item.length, "not deflated: " + encoded.length + " bytes");
        assertArrayEquals(new byte[] {7, 0, 0}, PayloadCodec.encode(new Payload.Snapshot("", List.of())));

        // A virtual item is tag 8, the label, then the raw item: never deflated either.
        encoded = PayloadCodec.encode(new Payload.VirtualItem("ec", item));
        assertArrayEquals(new byte[] {8, 2, 'e', 'c'}, PayloadCodec.encode(new Payload.VirtualItem("ec", new byte[0])));
        assertEquals(8, encoded[0]);
        assertEquals(4 + item.length, encoded.length, "not deflated");
        assertEquals(new Payload.VirtualItem("ec", item), PayloadCodec.decode(encoded));
        assertEquals(new Payload.VirtualItem("x".repeat(300), item),
                PayloadCodec.decode(PayloadCodec.encode(new Payload.VirtualItem("x".repeat(300), item))));
    }

    @Test
    public void rejectsCorruptInput() {
        assertThrows(CodecException.class, () -> PayloadCodec.decode(new byte[] {99}));
        assertThrows(CodecException.class, () -> PayloadCodec.decode(new byte[] {(byte) 0x81, 1, 2, 3}));
        assertThrows(CodecException.class, () -> PayloadCodec.decode(new byte[] {4, 5}));
        assertThrows(CodecException.class, () -> PayloadCodec.decode(new byte[0]));
    }
}
