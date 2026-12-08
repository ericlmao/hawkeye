package gg.moonrise.hawkeye.core.storage.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.storage.index.place.IdRuns;
import java.util.Map;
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
}
