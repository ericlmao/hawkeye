package gg.moonrise.hawkeye.core.service.dev;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

public class DevDataProgressTest {

    @Test
    public void aRunThatJustStartedShowsNoRateAndNoEstimate() {
        // What the status of a run reads at its first millisecond: 0 events/s, not NaN from 0 / 0.
        DevDataProgress fresh = new DevDataProgress("survival-dev", 1_000, 0, 8, 30, 0);

        assertEquals(0, fresh.percent());
        assertEquals(0.0, fresh.eventsPerSecond());
        assertEquals(OptionalLong.empty(), fresh.remainingMillis());
    }
}
