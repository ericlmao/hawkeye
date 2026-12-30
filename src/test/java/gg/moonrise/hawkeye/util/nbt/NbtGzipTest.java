package gg.moonrise.hawkeye.util.nbt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

public class NbtGzipTest {

    private static final byte[] RAW = new NbtRoot("", NbtReaderTest.compound("id",
            new NbtTag.NbtString("minecraft:diamond_sword"))).write();

    @Test
    public void convertsBetweenTheFormsRefusesCorruptGzipAndPassesOtherFormatsThrough() {
        byte[] gzip = NbtGzip.gzip(RAW);
        assertTrue(NbtGzip.isGzip(gzip));
        assertFalse(NbtGzip.isRaw(gzip));
        assertTrue(NbtGzip.isRaw(RAW));
        assertFalse(NbtGzip.isGzip(RAW));
        assertFalse(NbtGzip.isGzip(new byte[0]));
        assertFalse(NbtGzip.isRaw(new byte[0]));
        assertArrayEquals(RAW, NbtGzip.raw(gzip));
        assertSame(RAW, NbtGzip.raw(RAW));
        assertArrayEquals(RAW, NbtGzip.gunzip(NbtGzip.gzipped(RAW)));
        assertSame(gzip, NbtGzip.gzipped(gzip));
        // Not passed through as another format: the caller would store or show half an item.
        assertThrows(CodecException.class, () -> NbtGzip.raw(Arrays.copyOf(gzip, gzip.length / 2)));

        byte[] javaSerialized = {(byte) 0xAC, (byte) 0xED, 0, 5};
        assertSame(javaSerialized, NbtGzip.raw(javaSerialized));
        assertSame(javaSerialized, NbtGzip.gzipped(javaSerialized));
    }

    @Test
    public void refusesABomb() throws IOException {
        byte[] bomb = gzippedZeros(NbtGzip.MAX_INFLATED_BYTES + 1);
        assertThrows(CodecException.class, () -> NbtGzip.gunzip(bomb));
    }

    /** Gzips zeros a chunk at a time, so the bomb never sits in memory uncompressed. */
    private static byte[] gzippedZeros(int length) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[64 * 1024];
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            for (int left = length; left > 0; left -= chunk.length) {
                gzip.write(chunk, 0, Math.min(left, chunk.length));
            }
        }
        return out.toByteArray();
    }
}
