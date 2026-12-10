package gg.moonrise.hawkeye.util.codec.binary;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.luben.zstd.Zstd;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

public class ZstdFrameTest {

    @Test
    public void framesLeaveOutTheContentSizeAndFramesOfEarlierBuildsStillRead() {
        for (int length : new int[] {300, 70_000, 3_000_000}) {
            byte[] raw = new byte[length];
            for (int i = 0; i < length; i++) {
                raw[i] = (byte) (i * 31 % 251 / 7);
            }
            byte[] frame = Compression.compress(raw, Compression.ZSTD);
            assertEquals(Compression.ZSTD, frame[0]);
            int header = 1 + ByteWriter.varLongSize(length);
            byte[] zstd = Arrays.copyOfRange(frame, header, frame.length);
            assertNotEquals(length, Zstd.getFrameContentSize(zstd), "no content size at " + length);
            assertArrayEquals(raw, Compression.decompress(frame, 0, frame.length));

            // Earlier builds wrote Zstd.compress, which records the content size: still read the same.
            byte[] earlier = Zstd.compress(raw, 19);
            assertEquals(length, Zstd.getFrameContentSize(earlier));
            assertTrue(zstd.length < earlier.length, zstd.length + " against " + earlier.length + " bytes");
            byte[] old = new ByteWriter(earlier.length + 8).writeByte(Compression.ZSTD).writeVarLong(length)
                    .writeRaw(earlier).toByteArray();
            assertArrayEquals(raw, Compression.decompress(old, 0, old.length));
        }
    }
}
