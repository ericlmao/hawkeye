package gg.moonrise.hawkeye.core.service.purge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

public class PurgeServiceTest {

    private static final Duration MONTH = Duration.ofDays(30);

    private TestHawkeyePlugin plugin;
    private PurgeService purge;

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        plugin = TestPlugins.load();
        TestPlugins.awaitStorage();
        purge = TestPlugins.bean(PurgeService.class);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void onePurgeRunsAtATimeAndLargePurgesRunInBatches() throws Exception {
        AtomicReference<PurgeOutcome> second = new AtomicReference<>();
        PurgeOutcome first = purge.purge(new PurgeRequest(MONTH, Set.of(), false),
                () -> second.set(purge.purge(new PurgeRequest(MONTH, Set.of(), false)).join()))
                .get(20, TimeUnit.SECONDS);
        assertInstanceOf(PurgeOutcome.Purged.class, first);
        assertEquals(new PurgeOutcome.AlreadyRunning(), second.get());

        TestPlugins.writeConfig(plugin, "purge:\n  batch-size: 100\n");
        TestPlugins.reload();
        PurgeEvents.write(Duration.ofDays(40), "world", 250);
        PurgeEvents.write(Duration.ofDays(10), "world", 3);
        assertEquals(0, assertInstanceOf(PurgeOutcome.Purged.class, run(new PurgeRequest(MONTH, Set.of("unknown"),
                false))).events(), "a world without events purges nothing");
        PurgeOutcome.Purged purged = assertInstanceOf(PurgeOutcome.Purged.class, run(new PurgeRequest(MONTH, Set.of(),
                false)));
        assertEquals(250, purged.events(), "the next purge runs, in batches of 100");
        assertEquals(3, PurgeEvents.count(new Area.Everywhere()), "only events older than the age");
    }

    private PurgeOutcome run(PurgeRequest request) throws Exception {
        return purge.purge(request).get(20, TimeUnit.SECONDS);
    }
}
