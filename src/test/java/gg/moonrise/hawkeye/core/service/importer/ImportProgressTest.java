package gg.moonrise.hawkeye.core.service.importer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;

public class ImportProgressTest {

    @Test
    public void aSourceWithNothingLeftToReadIsFullyReadAtItsFirstMillisecond() {
        // A resumed import with no new rows: 100 %, not a division by zero, and 0 events/s.
        ImportProgress nothing = new ImportProgress("sqlite database.db", true, 15, 0, 0, 0, Map.of(), 0, 0);

        assertEquals(100, nothing.percent());
        assertEquals(0.0, nothing.eventsPerSecond());
    }
}
