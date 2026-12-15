package gg.moonrise.hawkeye.core.service.rollback;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;

public class RollbackConfirmationsTest {

    private static final LookupQuery OLDER = LookupQuery.at(new Area.World("world"));
    private static final LookupQuery NEWER = LookupQuery.at(new Area.Everywhere());

    private final RollbackConfirmations confirmations =
            new RollbackConfirmations(Clock.fixed(Instant.ofEpochMilli(1_800_000_000_000L), ZoneOffset.UTC));

    @Test
    public void theNewestOperationWaitsForItsIssuerUntilItsTimeHasRunOut() {
        confirmations.await("alex", RollbackMode.ROLLBACK, OLDER, 60);
        confirmations.await("alex", RollbackMode.RESTORE, NEWER, 60);
        assertEquals(Optional.empty(), confirmations.take("steve"));
        assertEquals(Optional.of(new RollbackConfirmations.Pending(RollbackMode.RESTORE, NEWER, 1_800_000_060_000L)),
                confirmations.take("alex"));

        confirmations.await("alex", RollbackMode.ROLLBACK, OLDER, 0);
        assertEquals(Optional.empty(), confirmations.take("alex"), "no time left");
    }
}
