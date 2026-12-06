package gg.moonrise.hawkeye.core.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serial;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class DatabaseTest {

    @TempDir
    private Path folder;

    private SqliteHarness harness;

    @BeforeEach
    public void setUp() throws SQLException {
        harness = SqliteHarness.open(folder);
        harness.database().read(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE TABLE probe (id INTEGER PRIMARY KEY)");
            }
            return null;
        });
    }

    @AfterEach
    public void tearDown() {
        harness.close();
    }

    @Test
    public void aTransactionThatReturnsIsCommitted() throws SQLException {
        harness.database().transaction(DatabaseTest::insert);

        assertEquals(1, rows());
    }

    @Test
    public void anExceptionRollsTheTransactionBack() throws SQLException {
        SQLException failure = new SQLException("refused");
        assertSame(failure, assertThrows(SQLException.class, () -> harness.database().transaction(connection -> {
            insert(connection);
            throw failure;
        })));
        assertThrows(IllegalStateException.class, () -> harness.database().transaction(connection -> {
            insert(connection);
            throw new IllegalStateException("broken");
        }));

        assertEquals(0, rows());
    }

    @Test
    public void anErrorRollsTheTransactionBackBeforeAutoCommitIsRestored() throws SQLException {
        Failure failure = new Failure();
        assertSame(failure, assertThrows(Failure.class, () -> harness.database().transaction(connection -> {
            insert(connection);
            throw failure;
        })));

        assertEquals(0, rows(), "restoring auto-commit must not commit the insert");
        harness.database().transaction(DatabaseTest::insert);
        assertEquals(1, rows(), "the pooled connection still works");
    }

    @Test
    public void aTransactionThatReadsFirstHoldsTheWriteLockSoAnotherWriterWaitsInsteadOfMakingItStale()
            throws Exception {
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            Future<Void> otherWrite = harness.database().transaction(connection -> {
                assertEquals(0, count(connection), "the transaction reads first");
                Future<Void> write = other.submit(() -> harness.database().read(writer -> insert(writer, 2)));
                assertThrows(TimeoutException.class, () -> write.get(500, TimeUnit.MILLISECONDS),
                        "the other writer waits for the transaction's write lock");
                insert(connection, 1);
                return write;
            });
            otherWrite.get(10, TimeUnit.SECONDS);
        } finally {
            other.shutdownNow();
        }

        assertEquals(2, rows(), "both writes are stored");
    }

    @Test
    public void everyTransactionLeavesItsPooledConnectionInAutoCommitModeAndUsable() throws SQLException {
        harness.database().transaction(DatabaseTest::insert);
        assertThrows(IllegalStateException.class, () -> harness.database().transaction(connection -> {
            insert(connection, 2);
            throw new IllegalStateException("broken");
        }));

        for (int i = 0; i < 8; i++) {
            assertTrue(harness.database().read(Connection::getAutoCommit), "auto-commit after transaction " + i);
            int id = 10 + i;
            harness.database().transaction(connection -> insert(connection, id));
            harness.database().read(connection -> insert(connection, 100 + id));
        }
        assertEquals(17, rows(), "no transaction was left open on a connection and nothing failed stayed");
    }

    @Test
    public void workArrivingDuringExclusiveWorkWaitsAndThenSucceeds() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<Optional<Integer>> exclusive = pool.submit(() -> harness.database().exclusive(Duration.ofSeconds(5),
                    connection -> {
                        inside.countDown();
                        assertTrue(await(release));
                        insert(connection, 1);
                        return 1;
                    }));
            assertTrue(inside.await(10, TimeUnit.SECONDS));
            Future<Void> write = pool.submit(() -> harness.database().transaction(connection -> insert(connection, 2)));
            Future<Long> read = pool.submit(() -> harness.database().read(DatabaseTest::count));
            assertThrows(TimeoutException.class, () -> write.get(300, TimeUnit.MILLISECONDS), "the write waits");
            assertFalse(read.isDone(), "the read waits");

            release.countDown();
            assertEquals(Optional.of(1), exclusive.get(10, TimeUnit.SECONDS));
            write.get(10, TimeUnit.SECONDS);
            assertTrue(read.get(10, TimeUnit.SECONDS) >= 1, "the read ran after the exclusive work");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertEquals(2, rows());
    }

    @Test
    public void exclusiveWorkGivesUpWhenTheGateStaysBusyAndNothingIsLeftLocked() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Long> reader = pool.submit(() -> harness.database().read(connection -> {
                inside.countDown();
                assertTrue(await(release));
                return count(connection);
            }));
            assertTrue(inside.await(10, TimeUnit.SECONDS));
            long started = System.nanoTime();
            assertEquals(Optional.empty(), harness.database().exclusive(Duration.ofMillis(200), connection -> 1));
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 5_000);

            release.countDown();
            assertEquals(0, reader.get(10, TimeUnit.SECONDS));
            assertEquals(Optional.of(1), harness.database().exclusive(Duration.ofSeconds(5), connection -> 1));
            harness.database().transaction(DatabaseTest::insert);
            assertEquals(1, rows());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    public void nestedWorkOnOneThreadPassesTheGateWhileExclusiveWorkWaits() throws Exception {
        CountDownLatch waiting = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            long rows = harness.database().read(outer -> {
                Future<Optional<Integer>> exclusive = pool.submit(() -> {
                    waiting.countDown();
                    return harness.database().exclusive(Duration.ofSeconds(10), connection -> 7);
                });
                assertTrue(await(waiting));
                pause();
                // The exclusive request is queued now; this thread's nested work must not wait behind it.
                harness.database().transaction(DatabaseTest::insert);
                long inner = harness.database().read(DatabaseTest::count);
                assertFalse(exclusive.isDone(), "exclusive work waits for the outer read");
                return inner;
            });
            assertEquals(1, rows);
            assertEquals(Optional.of(7), pool.submit(() -> harness.database().exclusive(Duration.ofSeconds(10),
                    connection -> 7)).get(10, TimeUnit.SECONDS));
            assertEquals(1, harness.database().exclusive(Duration.ofSeconds(1),
                    connection -> harness.database().read(DatabaseTest::count)).orElseThrow(),
                    "shared work nests inside exclusive work");
        } finally {
            pool.shutdownNow();
        }
    }

    private static Void insert(@NotNull Connection connection) throws SQLException {
        return insert(connection, 1);
    }

    private static Void insert(@NotNull Connection connection, int id) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO probe (id) VALUES (" + id + ")");
        }
        return null;
    }

    private static long count(@NotNull Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM probe");
                ResultSet rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private long rows() throws SQLException {
        return harness.database().read(DatabaseTest::count);
    }

    /** An error such as running out of memory between two statements of one transaction. */
    private static final class Failure extends Error {

        @Serial
        private static final long serialVersionUID = 1L;
    }

    /** Waits for a latch inside SQL work, which may throw only {@link SQLException}. */
    private static boolean await(CountDownLatch latch) throws SQLException {
        try {
            return latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException(e);
        }
    }

    private static void pause() throws SQLException {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException(e);
        }
    }
}
