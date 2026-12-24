package gg.moonrise.hawkeye.core.storage.index;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.storage.index.place.IdRuns;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

public class TextRowTest {

    @Test
    public void keepsMasksOnlyForTrigramsInFewUnitsOfBigSegments() {
        TextRow row = TextRow.empty();
        row.add(3, TextGrams.unitBit(2), 16);
        row.add(4, TextGrams.unitBit(0) | TextGrams.unitBit(70), 64);
        row.add(5, 0b1_1111L, 16);
        row.add(6, TextGrams.unitBit(0), 1);
        assertEquals(IdRuns.of(3, 4, 5, 6), row.segments());
        assertEquals(TextGrams.unitBit(2), row.units(3));
        assertEquals(TextGrams.unitBit(0) | TextGrams.unitBit(TextGrams.LAST_UNIT_BIT), row.units(4),
                "units past 62 share the last bit");
        assertTrue(TextGrams.names(row.units(4), 63) && TextGrams.names(row.units(4), 99));
        assertEquals(TextRow.EVERY_UNIT, row.units(5), "five units: read them all");
        assertEquals(TextRow.EVERY_UNIT, row.units(6), "a one-unit segment needs no mask");
        assertEquals(row, TextRow.fromBytes(row.toBytes()));

        row.add(3, 0b1_1111L, 16);
        assertEquals(TextRow.EVERY_UNIT, row.units(3), "a later pack of the same id replaces the mask");
        row.dropBelow(5);
        assertEquals(IdRuns.of(5, 6), row.segments());
        assertEquals(Map.of(), row.masks());
        assertEquals(row, TextRow.fromBytes(row.toBytes()));
    }

    /**
     * Appending gives the bytes of the row decoded, changed and encoded, also when ids below the oldest segment go
     * with it (whole runs, a run cut in two, masks, everything stored) and whether the segment joins the last run
     * or starts one, and leaves to decoding only an empty row and a repeated or older segment. Rows grow past 127
     * runs and masks, and runs past 127 ids.
     */
    @Test
    public void appendsANewerSegmentToTheStoredBodyAsDecodingWould() {
        Random random = new Random(41);
        int appends = 0;
        int dropping = 0;
        int atOldest = 0;
        int emptied = 0;
        int apart = 0;
        int cut = 0;
        for (int round = 0; round < 20; round++) {
            TextRow row = TextRow.empty();
            long oldest = 1;
            long segment = 1 + random.nextInt(300);
            for (int i = 0; i < 900; i++) {
                int unitCount = random.nextInt(8) == 0 ? TextRow.MASKED_UNITS : 63;
                long units = random.nextInt(8) == 0 ? 0b1_1111L
                        : TextGrams.unitBit(random.nextInt(70)) | TextGrams.unitBit(random.nextInt(70));
                boolean newer = !row.isEmpty() && segment > row.segments().max() && segment >= oldest;
                long min = row.isEmpty() ? oldest : row.segments().min();
                long max = row.isEmpty() ? oldest : row.segments().max();
                boolean inARun = row.segments().contains(oldest) && row.segments().contains(oldest - 1);
                Optional<byte[]> appended = TextRow.append(row.toBytes(), segment, units, unitCount, oldest);
                row.add(segment, units, unitCount);
                row.dropBelow(oldest);
                assertEquals(newer, appended.isPresent());
                if (newer) {
                    assertArrayEquals(row.toBytes(), appended.get());
                    appends++;
                    dropping += min < oldest ? 1 : 0;
                    atOldest += min == oldest ? 1 : 0;
                    emptied += row.segments().min() == segment ? 1 : 0;
                    apart += min < oldest && max >= oldest && segment > max + 1 ? 1 : 0;
                    cut += inARun ? 1 : 0;
                }
                int step = random.nextInt(100);
                segment = Math.max(1, segment + (step < 4 ? -step : step < 40 ? 2 + random.nextInt(300) : 1));
                if (random.nextInt(10) == 0 && i < 300 && !row.isEmpty()) {
                    // A purge, whatever the next segment is: to the row's first id, into or between its runs, to the
                    // last id of a run, or past everything stored.
                    oldest = Math.max(oldest, switch (random.nextInt(4)) {
                        case 0 -> row.segments().min();
                        case 1 -> row.segments().max() - random.nextInt(600);
                        case 2 -> row.segments().end(random.nextInt(row.segments().runCount()));
                        default -> segment;
                    });
                }
            }
            assertTrue(row.segments().runCount() > 127 && row.masks().size() > 127);
            byte[] body = row.toBytes();
            long next = row.segments().max() + 1;
            for (int length : new int[] {body.length - 1, body.length + 1}) {
                assertThrows(CodecException.class,
                        () -> TextRow.append(Arrays.copyOf(body, length), next, 1, 63, 1));
            }
        }
        assertTrue(appends > 10_000 && dropping > 100 && atOldest > 100 && emptied > 20 && apart > 40 && cut > 20,
                appends + " appends, " + dropping + " dropping ids, " + atOldest + " at the oldest, " + emptied
                        + " left with the new segment only, " + apart + " dropping ids and starting a run, " + cut
                        + " cutting a run");

        // Runs of 200 ids, whose lengths take two bytes each: kept, cut in two and dropped, one after the other.
        for (long oldest : new long[] {1, 100, 250, 400, 550, 700}) {
            for (long segment : new long[] {801, 803}) {
                TextRow row = TextRow.empty();
                for (long id = 1; id <= 800; id++) {
                    if (id <= 200 || id >= 300 && id <= 500 || id >= 600) {
                        row.add(id, TextGrams.unitBit((int) (id % 70)), id % 7 == 0 ? TextRow.MASKED_UNITS : 63);
                    }
                }
                byte[] appended = TextRow.append(row.toBytes(), segment, 1, 63, oldest).orElseThrow();
                row.add(segment, 1, 63);
                row.dropBelow(oldest);
                assertArrayEquals(row.toBytes(), appended, "oldest " + oldest + ", segment " + segment);
            }
        }
    }
}
