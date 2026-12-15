package gg.moonrise.hawkeye.core.repository.coreprotect.packed;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Rows on disk, divided into buckets that follow one another in {@code (time, rowid)} order, so a day of
 * a table (tens of millions of rows, stored in segments ordered by place) can be handed out in time order
 * without holding it in memory. Rows are added in any order; each goes to the bucket of its key range
 * and is appended to the spool file when the bucket's buffer fills. Buckets are then read back one at a
 * time, in order; the caller sorts a bucket's rows. A bucket too large to sort in memory is
 * {@linkplain #refineNext() divided again} over its own key range: by time while its rows differ in
 * time, by rowid once they share one second (a rollback or an edit of millions of blocks is stamped with
 * a single second).
 *
 * <p>A row is its rowid and its column values: {@code null}, {@code Long}, {@code Double}, {@code String}
 * or {@code byte[]}. Used by one thread; closing deletes the file.
 */
public final class SortSpool implements AutoCloseable {

    /** The memory all bucket buffers of one spool may hold together while rows are added. */
    private static final int BUFFER_BUDGET = 32 << 20;
    private static final int MIN_BUFFER = 4 << 10;
    private static final int MAX_BUFFER = 256 << 10;
    /** The most buckets one spool has. */
    public static final int MAX_BUCKETS = 4096;

    private static final int NULL = 0;
    private static final int INTEGER = 1;
    private static final int BYTES = 2;
    private static final int TEXT = 3;
    private static final int REAL = 4;

    private final @NotNull Path file;
    private final @NotNull FileChannel channel;
    private final boolean byTime;
    private final long low;
    private final long span;
    private final int buckets;
    private final int flushAt;
    private final Buffer[] buffers;
    private final long[][] chunks;
    private final int[] chunkCounts;
    private final long[] bytes;
    private final long[] minTime;
    private final long[] maxTime;
    private final long[] minRow;
    private final long[] maxRow;
    private long size;
    private long rows;
    private int next;
    private boolean finished;

    private SortSpool(@NotNull Path file, boolean byTime, long low, long high, int buckets) throws IOException {
        this.file = file;
        this.channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.READ, StandardOpenOption.WRITE);
        this.byTime = byTime;
        this.low = low;
        this.span = Math.max(1, high - low + 1);
        this.buckets = (int) Math.clamp(Math.min(buckets, span), 1, MAX_BUCKETS);
        this.flushAt = Math.clamp(BUFFER_BUDGET / this.buckets, MIN_BUFFER, MAX_BUFFER);
        this.buffers = new Buffer[this.buckets];
        this.chunks = new long[this.buckets][];
        this.chunkCounts = new int[this.buckets];
        this.bytes = new long[this.buckets];
        this.minTime = filled(Long.MAX_VALUE);
        this.maxTime = filled(Long.MIN_VALUE);
        this.minRow = filled(Long.MAX_VALUE);
        this.maxRow = filled(Long.MIN_VALUE);
    }

    /**
     * A spool whose buckets divide a range of times evenly; rows outside it go to the first or last bucket.
     *
     * @param file    the spool file, created or emptied
     * @param from    the first second of the range
     * @param to      the last second of the range
     * @param buckets how many buckets to aim for (at most {@link #MAX_BUCKETS}, at most one per second)
     * @return the spool, ready for rows
     * @throws IOException when the file cannot be opened
     */
    public static @NotNull SortSpool byTime(@NotNull Path file, long from, long to, int buckets) throws IOException {
        return new SortSpool(file, true, from, to, buckets);
    }

    /**
     * Adds a row.
     *
     * @param time   the row's time, Unix seconds
     * @param rowId  its rowid
     * @param values its column values
     * @throws IOException when the spool file cannot be written
     */
    public void add(long time, long rowId, Object @NotNull [] values) throws IOException {
        if (finished) {
            throw new IllegalStateException("the spool is being read");
        }
        int bucket = bucket(time, rowId);
        Buffer buffer = buffers[bucket];
        if (buffer == null) {
            buffer = new Buffer(Math.min(flushAt, 1024));
            buffers[bucket] = buffer;
        }
        buffer.varint(zigzag(time));
        buffer.varint(rowId);
        buffer.varint(values.length);
        for (Object value : values) {
            buffer.value(value);
        }
        minTime[bucket] = Math.min(minTime[bucket], time);
        maxTime[bucket] = Math.max(maxTime[bucket], time);
        minRow[bucket] = Math.min(minRow[bucket], rowId);
        maxRow[bucket] = Math.max(maxRow[bucket], rowId);
        rows++;
        if (buffer.length >= flushAt) {
            flush(bucket);
        }
    }

    /**
     * Ends adding: writes what the buffers still hold.
     *
     * @throws IOException when the spool file cannot be written
     */
    public void finish() throws IOException {
        if (finished) {
            return;
        }
        for (int bucket = 0; bucket < buckets; bucket++) {
            if (buffers[bucket] != null && buffers[bucket].length > 0) {
                flush(bucket);
            }
            buffers[bucket] = null;
        }
        finished = true;
    }

    /**
     * How many rows were added and are not read yet (rows of a bucket count until the bucket is read).
     *
     * @return the count
     */
    public long remaining() {
        return rows;
    }

    /**
     * Whether a bucket is left to read. Ends adding.
     *
     * @return {@code true} when {@link #readNext()} has rows to return
     * @throws IOException when the spool file cannot be written
     */
    public boolean hasNext() throws IOException {
        finish();
        while (next < buckets && chunkCounts[next] == 0) {
            next++;
        }
        return next < buckets;
    }

    /**
     * The size of the next bucket.
     *
     * @return its spooled bytes; 0 when none is left
     * @throws IOException when the spool file cannot be written
     */
    public long nextBytes() throws IOException {
        return hasNext() ? bytes[next] : 0;
    }

    /**
     * Whether the next bucket can be divided: it holds rows with different keys.
     *
     * @return {@code true} when {@link #refineNext()} would give more than one bucket
     * @throws IOException when the spool file cannot be written
     */
    public boolean canRefine() throws IOException {
        return hasNext() && (minTime[next] < maxTime[next] || minRow[next] < maxRow[next]);
    }

    /**
     * Reads the next bucket.
     *
     * @return its rows, in no particular order
     * @throws IOException           when the spool file cannot be read
     * @throws IllegalStateException when no bucket is left
     */
    public @NotNull List<Entry> readNext() throws IOException {
        if (!hasNext()) {
            throw new IllegalStateException("no bucket is left");
        }
        List<Entry> entries = new ArrayList<>();
        int bucket = next++;
        for (int chunk = 0; chunk < chunkCounts[bucket]; chunk++) {
            Reader reader = new Reader(chunk(bucket, chunk));
            while (reader.more()) {
                entries.add(reader.entry());
            }
        }
        rows -= entries.size();
        chunks[bucket] = null;
        return entries;
    }

    /**
     * Moves the next bucket into a spool of its own, divided over the bucket's key range: by time while
     * its rows differ in time, else by rowid.
     *
     * @param target   the new spool's file
     * @param maxBytes the bucket size to aim for
     * @return the new spool, holding the bucket's rows; this spool continues after the bucket
     * @throws IOException           when a spool file cannot be read or written
     * @throws IllegalStateException when no bucket is left
     */
    public @NotNull SortSpool refineNext(@NotNull Path target, long maxBytes) throws IOException {
        if (!hasNext()) {
            throw new IllegalStateException("no bucket is left");
        }
        int bucket = next++;
        int wanted = (int) Math.clamp(2 * bytes[bucket] / Math.max(1, maxBytes) + 1, 2, MAX_BUCKETS);
        boolean times = minTime[bucket] < maxTime[bucket];
        SortSpool finer = times ? new SortSpool(target, true, minTime[bucket], maxTime[bucket], wanted)
                : new SortSpool(target, false, minRow[bucket], maxRow[bucket], wanted);
        try {
            long moved = 0;
            for (int chunk = 0; chunk < chunkCounts[bucket]; chunk++) {
                Reader reader = new Reader(chunk(bucket, chunk));
                while (reader.more()) {
                    Entry entry = reader.entry();
                    finer.add(entry.time(), entry.rowId(), entry.values());
                    moved++;
                }
            }
            rows -= moved;
            chunks[bucket] = null;
            finer.finish();
            return finer;
        } catch (IOException | RuntimeException e) {
            finer.close();
            throw e;
        }
    }

    @Override
    public void close() throws IOException {
        try {
            channel.close();
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private int bucket(long time, long rowId) {
        long key = byTime ? time : rowId;
        if (key <= low) {
            return 0;
        }
        long offset = key - low;
        if (offset >= span || offset < 0) {
            return buckets - 1;
        }
        long index = offset <= Long.MAX_VALUE / buckets ? offset * buckets / span
                : (long) ((double) offset / span * buckets);
        return (int) Math.min(buckets - 1, index);
    }

    private void flush(int bucket) throws IOException {
        Buffer buffer = buffers[bucket];
        ByteBuffer out = ByteBuffer.wrap(buffer.data, 0, buffer.length);
        long at = size;
        while (out.hasRemaining()) {
            at += channel.write(out, at);
        }
        int count = chunkCounts[bucket];
        long[] list = chunks[bucket];
        if (list == null) {
            list = new long[8];
        } else if (2 * count == list.length) {
            list = Arrays.copyOf(list, list.length * 2);
        }
        list[2 * count] = size;
        list[2 * count + 1] = buffer.length;
        chunks[bucket] = list;
        chunkCounts[bucket] = count + 1;
        bytes[bucket] += buffer.length;
        size += buffer.length;
        buffer.length = 0;
    }

    private byte @NotNull [] chunk(int bucket, int chunk) throws IOException {
        long at = chunks[bucket][2 * chunk];
        byte[] data = new byte[(int) chunks[bucket][2 * chunk + 1]];
        ByteBuffer in = ByteBuffer.wrap(data);
        while (in.hasRemaining()) {
            int read = channel.read(in, at + in.position());
            if (read < 0) {
                throw new IOException("the import spool " + file + " ends early");
            }
        }
        return data;
    }

    private long @NotNull [] filled(long value) {
        long[] array = new long[buckets];
        Arrays.fill(array, value);
        return array;
    }

    private static long zigzag(long value) {
        return (value << 1) ^ (value >> 63);
    }

    /**
     * One spooled row.
     *
     * @param time   its time, Unix seconds
     * @param rowId  its rowid
     * @param values its column values
     */
    public record Entry(long time, long rowId, Object @NotNull [] values) {
    }

    /** A growing byte array rows are encoded into. */
    private static final class Buffer {

        private byte[] data;
        private int length;

        private Buffer(int capacity) {
            this.data = new byte[capacity];
        }

        private void need(int more) {
            if (length + more > data.length) {
                data = Arrays.copyOf(data, Math.max(data.length * 2, length + more));
            }
        }

        private void varint(long value) {
            need(10);
            long rest = value;
            while ((rest & ~0x7FL) != 0) {
                data[length++] = (byte) ((rest & 0x7F) | 0x80);
                rest >>>= 7;
            }
            data[length++] = (byte) rest;
        }

        private void bytes(int tag, byte @NotNull [] value) {
            need(1);
            data[length++] = (byte) tag;
            varint(value.length);
            need(value.length);
            System.arraycopy(value, 0, data, length, value.length);
            length += value.length;
        }

        private void value(@Nullable Object value) {
            switch (value) {
                case null -> {
                    need(1);
                    data[length++] = NULL;
                }
                case byte[] blob -> bytes(BYTES, blob);
                case String text -> bytes(TEXT, text.getBytes(StandardCharsets.UTF_8));
                case Double real -> real(real);
                case Float real -> real(real);
                case Number number -> {
                    need(1);
                    data[length++] = INTEGER;
                    varint(zigzag(number.longValue()));
                }
                default -> bytes(TEXT, value.toString().getBytes(StandardCharsets.UTF_8));
            }
        }

        private void real(double value) {
            need(9);
            data[length++] = REAL;
            long bits = Double.doubleToLongBits(value);
            for (int shift = 0; shift < 64; shift += 8) {
                data[length++] = (byte) (bits >>> shift);
            }
        }
    }

    /** Decodes the rows of one chunk. */
    private static final class Reader {

        private final byte[] data;
        private int position;

        private Reader(byte @NotNull [] data) {
            this.data = data;
        }

        private boolean more() {
            return position < data.length;
        }

        private @NotNull Entry entry() {
            long encoded = varint();
            long time = (encoded >>> 1) ^ -(encoded & 1);
            long rowId = varint();
            Object[] values = new Object[(int) varint()];
            for (int index = 0; index < values.length; index++) {
                values[index] = value();
            }
            return new Entry(time, rowId, values);
        }

        private long varint() {
            long value = 0;
            int shift = 0;
            while (true) {
                int current = data[position++] & 0xFF;
                value |= (long) (current & 0x7F) << shift;
                if ((current & 0x80) == 0) {
                    return value;
                }
                shift += 7;
            }
        }

        private @Nullable Object value() {
            int tag = data[position++];
            return switch (tag) {
                case NULL -> null;
                case INTEGER -> {
                    long encoded = varint();
                    yield (encoded >>> 1) ^ -(encoded & 1);
                }
                case BYTES -> slice();
                case TEXT -> new String(slice(), StandardCharsets.UTF_8);
                case REAL -> {
                    long bits = 0;
                    for (int shift = 0; shift < 64; shift += 8) {
                        bits |= (long) (data[position++] & 0xFF) << shift;
                    }
                    yield Double.longBitsToDouble(bits);
                }
                default -> throw new IllegalStateException("unknown value tag " + tag + " in an import spool");
            };
        }

        private byte @NotNull [] slice() {
            int length = (int) varint();
            byte[] value = Arrays.copyOfRange(data, position, position + length);
            position += length;
            return value;
        }
    }
}
