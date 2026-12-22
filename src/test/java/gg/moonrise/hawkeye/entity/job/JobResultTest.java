package gg.moonrise.hawkeye.entity.job;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;

public class JobResultTest {

    @Test
    public void roundTripsBothOutcomes() {
        JobResult applied = new JobResult.Applied(12, 3, 1, 450, 0);
        JobResult partly = new JobResult.Applied(12, 3, 1, 450, 6);
        JobResult failed = new JobResult.Failed("world | missing");
        assertEquals(Optional.of(applied), JobResult.decode(applied.encode()));
        assertEquals("ok|12|3|1|450", applied.encode(), "what a server without the sixth part reads");
        assertEquals(Optional.of(partly), JobResult.decode(partly.encode()));
        assertEquals(Optional.of(failed), JobResult.decode(failed.encode()));
        assertEquals(Optional.empty(), JobResult.decode("ok|1|2"));
    }
}
