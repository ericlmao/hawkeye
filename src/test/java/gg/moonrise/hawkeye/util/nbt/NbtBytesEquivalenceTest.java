package gg.moonrise.hawkeye.util.nbt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Stored payloads are a contract: {@link NbtWriter}, {@link NbtReader}'s strings and {@link NbtGzip#gunzip}
 * give exactly the bytes and failures of the stream classes they replaced ({@code DataOutputStream},
 * {@code DataInputStream#readUTF}, {@code GZIPInputStream}).
 */
public class NbtBytesEquivalenceTest {

    private static final char[] CHARACTERS = {'a', 'Z', '0', ' ', '_', ':', '.', '\u0000', '\u007f', '\u0080',
            '§', 'é', '߿', 'ࠀ', '€', '￿', '\ud83d', '\ude00'};

    @Test
    public void writtenTreesAreTheBytesDataOutputStreamWrote() throws IOException {
        Random random = new Random(42);
        for (int tree = 0; tree < 500; tree++) {
            NbtRoot root = new NbtRoot(string(random), compound(random, 0));
            byte[] written = NbtWriter.write(root);
            assertArrayEquals(streamWritten(root), written, "tree " + tree);
            assertArrayEquals(written, NbtWriter.write(NbtReader.read(written)), "read back, tree " + tree);
        }
    }

    @Test
    public void aStringTooLongForNbtIsRefusedAsBefore() {
        String ascii = "x".repeat(65_535);
        assertEquals(65_535 + 10, NbtWriter.write(root(ascii)).length - 3);
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> NbtWriter.write(root(ascii + "x")));
        assertEquals("NBT cannot hold this tree", refused.getMessage());
        assertThrows(IllegalArgumentException.class, () -> NbtWriter.write(root("ࠀ".repeat(21_846))));
    }

    @Test
    public void gunzipGivesTheStreamsBytesOrItsFailure() throws IOException {
        Random random = new Random(7);
        List<byte[]> inputs = new ArrayList<>();
        for (int length : new int[] {0, 1, 100, 5_000, 300_000}) {
            byte[] raw = new byte[length];
            for (int index = 0; index < length; index++) {
                raw[index] = (byte) (random.nextInt(8) == 0 ? random.nextInt() : 'a' + index % 7);
            }
            byte[] gzip = gzip(raw);
            inputs.add(gzip);
            inputs.add(concat(gzip, gzip));
            inputs.add(concat(gzip, new byte[] {1, 2, 3}));
            inputs.add(Arrays.copyOf(gzip, gzip.length - 1));
            inputs.add(withHeaderName(gzip));
            for (int at : new int[] {3, 12, gzip.length / 2, gzip.length - 8, gzip.length - 6, gzip.length - 2}) {
                if (at >= 0 && at < gzip.length) {
                    byte[] corrupt = gzip.clone();
                    corrupt[at] ^= 0x10;
                    inputs.add(corrupt);
                }
            }
        }
        for (int index = 0; index < inputs.size(); index++) {
            byte[] input = inputs.get(index);
            byte[] expected = streamInflated(input);
            if (expected == null) {
                assertThrows(CodecException.class, () -> NbtGzip.gunzip(input), "input " + index);
            } else {
                assertArrayEquals(expected, NbtGzip.gunzip(input), "input " + index);
            }
        }
    }

    private static @NotNull NbtRoot root(@NotNull String value) {
        Map<String, NbtTag> values = new LinkedHashMap<>();
        values.put("text", new NbtTag.NbtString(value));
        return new NbtRoot("", new NbtTag.NbtCompound(values));
    }

    private static @NotNull NbtTag.NbtCompound compound(@NotNull Random random, int depth) {
        Map<String, NbtTag> values = new LinkedHashMap<>();
        int size = random.nextInt(depth == 0 ? 12 : 5);
        for (int index = 0; index < size; index++) {
            values.put(string(random) + index, tag(random, random.nextInt(depth < 3 ? 12 : 10) + 1, depth));
        }
        return new NbtTag.NbtCompound(values);
    }

    private static @NotNull NbtTag tag(@NotNull Random random, int id, int depth) {
        return switch (id) {
            case NbtTag.BYTE -> new NbtTag.NbtByte((byte) random.nextInt());
            case NbtTag.SHORT -> new NbtTag.NbtShort((short) random.nextInt());
            case NbtTag.INT -> new NbtTag.NbtInt(random.nextInt());
            case NbtTag.LONG -> new NbtTag.NbtLong(random.nextLong());
            case NbtTag.FLOAT -> new NbtTag.NbtFloat(random.nextInt());
            case NbtTag.DOUBLE -> new NbtTag.NbtDouble(random.nextLong());
            case NbtTag.BYTE_ARRAY -> {
                byte[] values = new byte[random.nextInt(40)];
                random.nextBytes(values);
                yield new NbtTag.NbtByteArray(values);
            }
            case NbtTag.STRING -> new NbtTag.NbtString(string(random));
            case NbtTag.INT_ARRAY -> new NbtTag.NbtIntArray(random.ints(random.nextInt(10)).toArray());
            case NbtTag.LONG_ARRAY -> new NbtTag.NbtLongArray(random.longs(random.nextInt(10)).toArray());
            case NbtTag.LIST -> {
                int elementType = random.nextInt(10) + 1;
                List<NbtTag> values = new ArrayList<>();
                for (int index = random.nextInt(5); index > 0; index--) {
                    values.add(tag(random, elementType, depth + 1));
                }
                yield new NbtTag.NbtList(values.isEmpty() ? NbtTag.END : elementType, values);
            }
            default -> compound(random, depth + 1);
        };
    }

    /** Mostly ASCII, as keys and ids are, with every kind of modified UTF-8 sequence mixed in. */
    private static @NotNull String string(@NotNull Random random) {
        StringBuilder value = new StringBuilder();
        boolean ascii = random.nextBoolean();
        for (int index = random.nextInt(24); index > 0; index--) {
            value.append(ascii ? (char) ('a' + random.nextInt(26)) : CHARACTERS[random.nextInt(CHARACTERS.length)]);
        }
        return value.toString();
    }

    /** The writer this one replaced: a {@code DataOutputStream} over a {@code ByteArrayOutputStream}. */
    private static byte @NotNull [] streamWritten(@NotNull NbtRoot root) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(buffer)) {
            out.writeByte(NbtTag.COMPOUND);
            out.writeUTF(root.name());
            streamPayload(out, root.compound());
        }
        return buffer.toByteArray();
    }

    private static void streamPayload(@NotNull DataOutputStream out, @NotNull NbtTag tag) throws IOException {
        switch (tag) {
            case NbtTag.NbtByte value -> out.writeByte(value.value());
            case NbtTag.NbtShort value -> out.writeShort(value.value());
            case NbtTag.NbtInt value -> out.writeInt(value.value());
            case NbtTag.NbtLong value -> out.writeLong(value.value());
            case NbtTag.NbtFloat value -> out.writeInt(value.bits());
            case NbtTag.NbtDouble value -> out.writeLong(value.bits());
            case NbtTag.NbtString value -> out.writeUTF(value.value());
            case NbtTag.NbtByteArray value -> {
                out.writeInt(value.values().length);
                out.write(value.values());
            }
            case NbtTag.NbtIntArray value -> {
                out.writeInt(value.values().length);
                for (int element : value.values()) {
                    out.writeInt(element);
                }
            }
            case NbtTag.NbtLongArray value -> {
                out.writeInt(value.values().length);
                for (long element : value.values()) {
                    out.writeLong(element);
                }
            }
            case NbtTag.NbtList list -> {
                out.writeByte(list.elementType());
                out.writeInt(list.values().size());
                for (NbtTag element : list.values()) {
                    streamPayload(out, element);
                }
            }
            case NbtTag.NbtCompound compound -> {
                for (Map.Entry<String, NbtTag> entry : compound.values().entrySet()) {
                    out.writeByte(entry.getValue().id());
                    out.writeUTF(entry.getKey());
                    streamPayload(out, entry.getValue());
                }
                out.writeByte(NbtTag.END);
            }
        }
    }

    /** The reading this one replaced, or {@code null} where it failed. */
    private static byte @Nullable [] streamInflated(byte @NotNull [] bytes) {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
                if (out.size() > NbtGzip.MAX_INFLATED_BYTES) {
                    return null;
                }
            }
            return out.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    private static byte @NotNull [] gzip(byte @NotNull [] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(bytes);
        }
        return out.toByteArray();
    }

    /** The same member with the optional file name field (FNAME) set in its header. */
    private static byte @NotNull [] withHeaderName(byte @NotNull [] gzip) {
        byte[] name = {'n', 'b', 't', 0};
        byte[] out = new byte[gzip.length + name.length];
        System.arraycopy(gzip, 0, out, 0, 10);
        out[3] = 0x08;
        System.arraycopy(name, 0, out, 10, name.length);
        System.arraycopy(gzip, 10, out, 10 + name.length, gzip.length - 10);
        return out;
    }

    private static byte @NotNull [] concat(byte @NotNull [] first, byte @NotNull [] second) {
        byte[] out = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, out, first.length, second.length);
        return out;
    }
}
