package gg.moonrise.hawkeye.entity.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;

public class ArchiverStatusTest {

    @Test
    public void failedRunsCountInARowAndASuccessResetsTheCountButKeepsTheLastError() {
        ArchiverStatus status = ArchiverStatus.NONE.after(1_000, null)
                .after(2_000, "database is locked")
                .after(3_000, "frame too large");

        assertEquals(new ArchiverStatus(3_000, 1_000, 2, "frame too large"), status);
        assertEquals(Optional.of("frame too large"), status.failure());

        ArchiverStatus recovered = status.after(4_000, null);
        assertEquals(0, recovered.failedRuns());
        assertEquals(4_000, recovered.lastSuccessMillis());
        assertEquals(4_000, recovered.lastRunMillis());
    }
}
