package gg.moonrise.hawkeye.core.repository.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class LeaseRepositoryTest {

    private static final String PURGE = "auto-purge";

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private Database database;
    private final LeaseRepository leases = new LeaseRepository();

    @BeforeEach
    public void setUp() throws SQLException {
        harness = SqliteHarness.open(folder);
        database = harness.database();
    }

    @AfterEach
    public void tearDown() {
        harness.close();
    }

    @Test
    public void aLeaseIsTakenRenewedExpiredAndReleasedByItsHolderOnly() throws SQLException {
        // the first server takes a free lease; another cannot take it while it is held
        assertTrue(leases.tryAcquire(database, PURGE, "survival", 1_000, 100));
        assertEquals(Optional.of("survival"), holder(1_050));
        assertFalse(leases.tryAcquire(database, PURGE, "creative", 1_050, 100));
        assertEquals(Optional.of("survival"), holder(1_050));
        assertTrue(leases.tryAcquire(database, "other", "creative", 1_000, 100), "leases of other names are apart");

        // the holder renews
        assertTrue(leases.tryAcquire(database, PURGE, "survival", 1_080, 100));
        assertFalse(leases.tryAcquire(database, PURGE, "creative", 1_150, 100), "renewed until 1180");
        assertEquals(Optional.of("survival"), holder(1_179));

        // an expired lease is taken over
        assertEquals(Optional.empty(), holder(1_180));
        assertTrue(leases.tryAcquire(database, PURGE, "creative", 1_180, 100));
        assertEquals(Optional.of("creative"), holder(1_230));
        assertFalse(leases.tryAcquire(database, PURGE, "survival", 1_230, 100));

        // only the holder releases it, and only as it took it last: the server may have been restarted since
        assertFalse(leases.release(database, PURGE, "survival", 1_280));
        assertTrue(leases.tryAcquire(database, PURGE, "creative", 1_240, 100));
        assertFalse(leases.release(database, PURGE, "creative", 1_280));
        assertEquals(Optional.of("creative"), holder(1_240));
        assertTrue(leases.release(database, PURGE, "creative", 1_340));
        assertEquals(Optional.empty(), holder(1_240));
        assertTrue(leases.tryAcquire(database, PURGE, "survival", 1_250, 100));
    }

    @Test
    public void racingServersAgreeOnOneHolder() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int server = 0; server < 8; server++) {
                String name = "server-" + server;
                Callable<Boolean> attempt = () -> leases.tryAcquire(database, PURGE, name, 5_000, 1_000);
                results.add(pool.submit(attempt));
            }
            int holders = 0;
            for (Future<Boolean> result : results) {
                holders += result.get() ? 1 : 0;
            }
            assertEquals(1, holders);
        } finally {
            pool.shutdownNow();
        }
    }

    private Optional<String> holder(long now) throws SQLException {
        return database.read(connection -> leases.holder(connection, database.sql(), PURGE, now));
    }
}
