package gg.moonrise.hawkeye.util.nbt;

import java.io.UTFDataFormatException;
import java.util.Arrays;
import java.util.Map;
import org.jetbrains.annotations.NotNull;

/**
 * Writes uncompressed binary NBT; the inverse of {@link NbtReader}. The bytes are exactly what
 * {@code DataOutputStream} writes (big-endian numbers, modified UTF-8 strings), into a plain growing array.
 */
public final class NbtWriter {

    private static final int MAX_STRING_BYTES = 65_535;

    private byte @NotNull [] buffer = new byte[256];
    private int size;

    private NbtWriter() {
    }

    /**
     * Writes a document.
     *
     * @param root the root
     * @return uncompressed binary NBT
     * @throws IllegalArgumentException when a string is longer than NBT allows (65535 encoded bytes)
     */
    public static byte @NotNull [] write(@NotNull NbtRoot root) {
        NbtWriter out = new NbtWriter();
        try {
            out.writeByte(NbtTag.COMPOUND);
            out.writeUtf(root.name());
            out.writePayload(root.compound());
        } catch (UTFDataFormatException e) {
            throw new IllegalArgumentException("NBT cannot hold this tree", e);
        }
        return Arrays.copyOf(out.buffer, out.size);
    }

    private void writePayload(@NotNull NbtTag tag) throws UTFDataFormatException {
        switch (tag) {
            case NbtTag.NbtByte value -> writeByte(value.value());
            case NbtTag.NbtShort value -> writeShort(value.value());
            case NbtTag.NbtInt value -> writeInt(value.value());
            case NbtTag.NbtLong value -> writeLong(value.value());
            case NbtTag.NbtFloat value -> writeInt(value.bits());
            case NbtTag.NbtDouble value -> writeLong(value.bits());
            case NbtTag.NbtString value -> writeUtf(value.value());
            case NbtTag.NbtByteArray value -> {
                byte[] values = value.values();
                writeInt(values.length);
                ensure(values.length);
                System.arraycopy(values, 0, buffer, size, values.length);
                size += values.length;
            }
            case NbtTag.NbtIntArray value -> {
                int[] values = value.values();
                writeInt(values.length);
                for (int element : values) {
                    writeInt(element);
                }
            }
            case NbtTag.NbtLongArray value -> {
                long[] values = value.values();
                writeInt(values.length);
                for (long element : values) {
                    writeLong(element);
                }
            }
            case NbtTag.NbtList list -> {
                writeByte(list.elementType());
                writeInt(list.values().size());
                for (NbtTag element : list.values()) {
                    writePayload(element);
                }
            }
            case NbtTag.NbtCompound compound -> {
                for (Map.Entry<String, NbtTag> entry : compound.values().entrySet()) {
                    writeByte(entry.getValue().id());
                    writeUtf(entry.getKey());
                    writePayload(entry.getValue());
                }
                writeByte(NbtTag.END);
            }
        }
    }

    private void writeByte(int value) {
        ensure(1);
        buffer[size++] = (byte) value;
    }

    private void writeShort(int value) {
        ensure(2);
        buffer[size++] = (byte) (value >>> 8);
        buffer[size++] = (byte) value;
    }

    private void writeInt(int value) {
        ensure(4);
        buffer[size++] = (byte) (value >>> 24);
        buffer[size++] = (byte) (value >>> 16);
        buffer[size++] = (byte) (value >>> 8);
        buffer[size++] = (byte) value;
    }

    private void writeLong(long value) {
        writeInt((int) (value >>> 32));
        writeInt((int) value);
    }

    /** Modified UTF-8 with its length, as {@code DataOutputStream#writeUTF} writes it (and refuses it). */
    private void writeUtf(@NotNull String value) throws UTFDataFormatException {
        int length = value.length();
        int encoded = length;
        for (int index = 0; index < length; index++) {
            char c = value.charAt(index);
            if (c >= 0x80 || c == 0) {
                encoded += c >= 0x800 ? 2 : 1;
            }
        }
        if (encoded > MAX_STRING_BYTES || encoded < length) {
            throw new UTFDataFormatException("encoded string too long: " + encoded + " bytes");
        }
        writeShort(encoded);
        ensure(encoded);
        if (encoded == length) {
            for (int index = 0; index < length; index++) {
                buffer[size++] = (byte) value.charAt(index);
            }
            return;
        }
        for (int index = 0; index < length; index++) {
            char c = value.charAt(index);
            if (c < 0x80 && c != 0) {
                buffer[size++] = (byte) c;
            } else if (c >= 0x800) {
                buffer[size++] = (byte) (0xE0 | c >> 12 & 0x0F);
                buffer[size++] = (byte) (0x80 | c >> 6 & 0x3F);
                buffer[size++] = (byte) (0x80 | c & 0x3F);
            } else {
                buffer[size++] = (byte) (0xC0 | c >> 6 & 0x1F);
                buffer[size++] = (byte) (0x80 | c & 0x3F);
            }
        }
    }

    private void ensure(int more) {
        if (size + more > buffer.length) {
            buffer = Arrays.copyOf(buffer, Math.max(buffer.length * 2, size + more));
        }
    }
}
