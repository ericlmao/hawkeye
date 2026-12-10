package gg.moonrise.hawkeye.util.codec.binary;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.jetbrains.annotations.NotNull;

/**
 * A growable byte buffer with unsigned LEB128 variable-length integers and length-prefixed fields. Not
 * thread-safe: one writer per thread (segments write millions of small values, so it is a plain array, not a
 * synchronized stream).
 */
public final class ByteWriter {

    private byte[] buffer;
    private int size;

    /**
     * A writer with an initial capacity.
     *
     * @param capacity the initial buffer size
     */
    public ByteWriter(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("negative capacity: " + capacity);
        }
        this.buffer = new byte[capacity];
    }

    /**
     * Writes one byte.
     *
     * @param value the byte (the low 8 bits are written)
     * @return this writer
     */
    public @NotNull ByteWriter writeByte(int value) {
        if (size == buffer.length) {
            grow(1);
        }
        buffer[size++] = (byte) value;
        return this;
    }

    /**
     * Writes an unsigned variable-length integer (1 byte below 128).
     *
     * @param value a non-negative value
     * @return this writer
     */
    public @NotNull ByteWriter writeVarLong(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("negative varint: " + value);
        }
        if (buffer.length - size < 10) {
            grow(10);
        }
        byte[] bytes = buffer;
        int at = size;
        long rest = value;
        while ((rest & ~0x7FL) != 0) {
            bytes[at++] = (byte) ((rest & 0x7F) | 0x80);
            rest >>>= 7;
        }
        bytes[at++] = (byte) rest;
        size = at;
        return this;
    }

    /**
     * How many bytes {@link #writeVarLong} writes for a value.
     *
     * @param value a non-negative value
     * @return the byte count, 1 to 10
     */
    public static int varLongSize(long value) {
        return value == 0 ? 1 : (64 - Long.numberOfLeadingZeros(value) + 6) / 7;
    }

    /**
     * Writes a signed value with zig-zag encoding, so small negative numbers stay short.
     *
     * @param value any value
     * @return this writer
     */
    public @NotNull ByteWriter writeZigZag(long value) {
        return writeVarLong((value << 1) ^ (value >> 63));
    }

    /**
     * Writes a fixed 8-byte big-endian long.
     *
     * @param value the value
     * @return this writer
     */
    public @NotNull ByteWriter writeLong(long value) {
        if (buffer.length - size < Long.BYTES) {
            grow(Long.BYTES);
        }
        for (int shift = 56; shift >= 0; shift -= 8) {
            buffer[size++] = (byte) (value >>> shift);
        }
        return this;
    }

    /**
     * Writes a length-prefixed byte array.
     *
     * @param bytes the bytes
     * @return this writer
     */
    public @NotNull ByteWriter writeBytes(byte @NotNull [] bytes) {
        writeVarLong(bytes.length);
        return writeRaw(bytes, 0, bytes.length);
    }

    /**
     * Writes what another writer holds, length-prefixed: the same bytes as
     * {@code writeBytes(source.toByteArray())}, without the copy.
     *
     * @param source the other writer
     * @return this writer
     */
    public @NotNull ByteWriter writeBytes(@NotNull ByteWriter source) {
        writeVarLong(source.size);
        return writeRaw(source.buffer, 0, source.size);
    }

    /**
     * Writes a length-prefixed UTF-8 string.
     *
     * @param text the text
     * @return this writer
     */
    public @NotNull ByteWriter writeString(@NotNull String text) {
        return writeBytes(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Writes raw bytes without a length.
     *
     * @param bytes the bytes
     * @return this writer
     */
    public @NotNull ByteWriter writeRaw(byte @NotNull [] bytes) {
        return writeRaw(bytes, 0, bytes.length);
    }

    /**
     * Writes a slice of an array without a length.
     *
     * @param bytes  the array
     * @param offset where the slice starts
     * @param length how many bytes
     * @return this writer
     */
    public @NotNull ByteWriter writeRaw(byte @NotNull [] bytes, int offset, int length) {
        if (buffer.length - size < length) {
            grow(length);
        }
        System.arraycopy(bytes, offset, buffer, size, length);
        size += length;
        return this;
    }

    /**
     * How many bytes have been written.
     *
     * @return the count
     */
    public int size() {
        return size;
    }

    /**
     * The bytes written so far.
     *
     * @return a copy of the buffer
     */
    public byte @NotNull [] toByteArray() {
        return Arrays.copyOf(buffer, size);
    }

    /** Makes room for at least {@code needed} more bytes, at least doubling the buffer. */
    private void grow(int needed) {
        long wanted = Math.max((long) size + needed, Math.max(16L, (long) buffer.length * 2));
        if (wanted > Integer.MAX_VALUE - 8) {
            if ((long) size + needed > Integer.MAX_VALUE - 8) {
                throw new OutOfMemoryError("a byte writer cannot hold " + ((long) size + needed) + " bytes");
            }
            wanted = Integer.MAX_VALUE - 8;
        }
        buffer = Arrays.copyOf(buffer, (int) wanted);
    }
}
