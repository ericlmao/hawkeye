package gg.moonrise.hawkeye.core.service.purge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.repository.network.LeaseRepository;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.storage.archive.Archiver;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.moss.spring.Disableable;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

public class AutoPurgeTest {

    private TestHawkeyePlugin plugin;
    private AutoPurge autoPurge;
    private LeaseRepository leases;
    private Database database;

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        plugin = TestPlugins.load();
        database = TestPlugins.awaitStorage().home().database();
        autoPurge = TestPlugins.bean(AutoPurge.class);
        leases = TestPlugins.bean(LeaseRepository.class);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void itPurgesOldEventsOnceARetentionIsSetAndTheLeaseOfAnotherServerIsOverAndGivesItsOwnUpOnShutdown()
            throws Exception {
        PurgeEvents.write(Duration.ofDays(40), "world", 3);
        PurgeEvents.write(Duration.ofDays(2), "world", 2);

        assertEquals(new AutoPurgeResult.Disabled(), autoPurge.runOnce().get(20, TimeUnit.SECONDS));
        assertEquals(5, PurgeEvents.count(new Area.Everywhere()));
        assertEquals(Optional.empty(), holder());

        retention(30);
        long now = System.currentTimeMillis();
        long hour = Duration.ofHours(1).toMillis();
        assertTrue(leases.tryAcquire(database, AutoPurge.LEASE, "creative", now, hour));
        assertEquals(new AutoPurgeResult.NotLeaseHolder(), autoPurge.runOnce().get(20, TimeUnit.SECONDS),
                "another server's lease leaves the purge to it");
        assertFalse(autoPurge.holdsLease());
        assertEquals(5, PurgeEvents.count(new Area.Everywhere()));

        assertTrue(leases.release(database, AutoPurge.LEASE, "creative", now + hour));
        AutoPurgeResult.Ran ran = assertInstanceOf(AutoPurgeResult.Ran.class,
                autoPurge.runOnce().get(20, TimeUnit.SECONDS));

        assertEquals(3, assertInstanceOf(PurgeOutcome.Purged.class, ran.outcome()).events());
        assertEquals(2, PurgeEvents.count(new Area.Everywhere()));
        assertTrue(autoPurge.holdsLease());
        assertEquals(Optional.of("server"), holder());
        assertInstanceOf(AutoPurgeResult.Ran.class, autoPurge.runOnce().get(20, TimeUnit.SECONDS), "renews its lease");

        autoPurge.onDisable();
        assertFalse(autoPurge.holdsLease(), "shutting down gives the lease up");
        assertEquals(Optional.empty(), holder());
    }

    @Test
    public void aServerThatStopsWhileTheDatabaseDoesNotAnswerDoesNotWaitAndStartsNothingOnceItAnswers()
            throws Exception {
        retention(30);
        Archiver archiver = TestPlugins.bean(Archiver.class);
        archiver.runOnce().get(20, TimeUnit.SECONDS);
        assertInstanceOf(AutoPurgeResult.Ran.class, autoPurge.runOnce().get(20, TimeUnit.SECONDS));
        PurgeEvents.write(Duration.ofDays(40), "world", 3);
        CountDownLatch silent = new CountDownLatch(1);
        CountDownLatch stopped = new CountDownLatch(2);
        CompletableFuture<AutoPurgeResult> purge = new CompletableFuture<>();
        CompletableFuture<Long> archived = new CompletableFuture<>();
        renewing(silent, () -> purge.complete(autoPurge.runOnce().join()));
        renewing(silent, () -> archived.complete(archiver.runOnce().join()));
        for (Disableable stopping : List.of(archiver, autoPurge)) {
            Thread.ofPlatform().daemon().start(() -> {
                await(silent);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while (renewals() < 2) {
                    if (System.nanoTime() > deadline) {
                        // Nothing is stopped, which fails the test.
                        return;
                    }
                    Thread.onSpinWait();
                }
                stopping.onDisable();
                stopped.countDown();
            });
        }

        assertEquals(Optional.of(true), database.exclusive(Duration.ofSeconds(20), connection -> {
            silent.countDown();
            return await(stopped);
        }), "both stop before the database answers");

        assertEquals(new AutoPurgeResult.NotLeaseHolder(), purge.get(20, TimeUnit.SECONDS));
        assertEquals(0L, archived.get(20, TimeUnit.SECONDS));
        assertEquals(3, PurgeEvents.count(new Area.Everywhere()));
        assertEquals(Optional.empty(), holder(), "the lease it was given too late goes back");
        assertEquals(Optional.empty(), holder(Archiver.LEASE));
    }

    private static void renewing(CountDownLatch silent, Runnable run) {
        Thread.ofPlatform().daemon().start(() -> {
            await(silent);
            run.run();
        });
    }

    private static long renewals() {
        return Thread.getAllStackTraces().values().stream().filter(frames -> Arrays.stream(frames)
                .anyMatch(frame -> frame.getMethodName().equals("tryAcquire"))).count();
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void retention(int days) {
        TestPlugins.writeConfig(plugin, "purge:\n  retention-days: " + days + "\n");
        TestPlugins.reload();
    }

    private Optional<String> holder() throws SQLException {
        return holder(AutoPurge.LEASE);
    }

    private Optional<String> holder(String lease) throws SQLException {
        return database.read(connection -> leases.holder(connection, database.sql(), lease,
                System.currentTimeMillis()));
    }
}
