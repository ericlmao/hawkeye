package gg.moonrise.hawkeye.core.repository.archive;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.io.ByteArrayOutputStream;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

public class FlagOrdinalsTest {

    @Test
    public void everyShapeRoundTripsInTheSmallerForm() {
        Random random = new Random(5);
        for (int trial = 0; trial < 300; trial++) {
            int[] ordinals = randomOrdinals(random);
            byte[] encoded = FlagOrdinals.encode(ordinals);
            assertArrayEquals(ordinals, FlagOrdinals.decode(encoded), "trial " + trial);
            assertTrue(encoded.length <= deltaForm(ordinals).length, "never larger than the delta form");
        }
        // a rolled-back place: long runs of neighbouring rows
        int[] crater = IntStream.range(1_000, 51_000).toArray();
        byte[] encoded = FlagOrdinals.encode(crater);
        assertTrue(encoded.length <= 8, encoded.length + " bytes");
        assertArrayEquals(crater, FlagOrdinals.decode(encoded));
        // scattered rows keep the delta form, byte for byte what earlier builds wrote
        int[] scattered = {0, 7, 300, 4_000_000};
        assertArrayEquals(deltaForm(scattered), FlagOrdinals.encode(scattered));
        assertArrayEquals(new byte[0], FlagOrdinals.encode(new int[0]));
    }

    @Test
    public void valuesOfEarlierBuildsReadAsBefore() {
        assertArrayEquals(new int[] {0, 1, 2, 130}, FlagOrdinals.decode(new byte[] {1, 1, 1, (byte) 0x80, 1}));
        assertArrayEquals(new int[0], FlagOrdinals.decode(new byte[0]));
        assertArrayEquals(IntStream.range(0, 1_000).toArray(), FlagOrdinals.decode(deltaForm(
                IntStream.range(0, 1_000).toArray())));
    }

    @Test
    public void rejectsCorruptRuns() {
        // a run that touches the previous one, a run past the largest segment, no run at all
        assertThrows(CodecException.class, () -> FlagOrdinals.decode(new byte[] {0, 1, 3, 1, 0}));
        assertThrows(CodecException.class, () -> FlagOrdinals.decode(new byte[] {0, 1, (byte) 0xFF, (byte) 0xFF,
                (byte) 0xFF, 0x7F}));
        assertThrows(CodecException.class, () -> FlagOrdinals.decode(new byte[] {0}));
        assertThrows(CodecException.class, () -> FlagOrdinals.decode(new byte[] {0, 1}));
        assertThrows(IllegalArgumentException.class, () -> FlagOrdinals.encode(new int[] {3, 3}));
    }

    private static int[] randomOrdinals(Random random) {
        IntStream.Builder out = IntStream.builder();
        int at = random.nextInt(3) == 0 ? 0 : random.nextInt(1 << 20);
        int runs = random.nextInt(40);
        for (int r = 0; r < runs; r++) {
            int length = random.nextInt(4) == 0 ? 1 : 1 + random.nextInt(random.nextBoolean() ? 3 : 300);
            for (int k = 0; k < length; k++) {
                out.add(at + k);
            }
            at += length + 1 + random.nextInt(random.nextBoolean() ? 2 : 5_000);
        }
        return out.build().toArray();
    }

    /** What earlier builds wrote: each ordinal's distance from the previous one (the first from -1). */
    private static byte[] deltaForm(int[] ordinals) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int previous = -1;
        for (int ordinal : ordinals) {
            long delta = ordinal - previous;
            while ((delta & ~0x7FL) != 0) {
                out.write((int) (delta & 0x7F) | 0x80);
                delta >>>= 7;
            }
            out.write((int) delta);
            previous = ordinal;
        }
        return out.toByteArray();
    }
}
