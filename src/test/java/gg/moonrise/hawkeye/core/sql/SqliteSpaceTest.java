package gg.moonrise.hawkeye.core.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.storage.AutoVacuum;
import gg.moonrise.hawkeye.entity.storage.SqliteUsage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class SqliteSpaceTest {

    @TempDir
    private Path folder;

    @Test
    public void aNewDatabaseStartsWithIncrementalAutoVacuum() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            assertEquals(AutoVacuum.INCREMENTAL, harness.database().read(SqliteSpace::usage).autoVacuum());
        }
        assertEquals(2, SqliteFiles.pragma(folder, "auto_vacuum"), "stored in the file, read by any connection");
    }

    @Test
    public void aDatabaseThatHoldsTablesKeepsItsMode() throws SQLException {
        SqliteFiles.legacy(folder);
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            assertEquals(AutoVacuum.NONE, harness.database().read(SqliteSpace::usage).autoVacuum());
            assertFalse(harness.database().read(SqliteSpace::initialize));
        }
    }

    @Test
    public void releaseStepsThePragmaToTheEndAndFreesExactlyThatMany() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            SqliteFiles.bloat(harness.database(), 2_000, 2_000);
            long free = harness.database().read(SqliteSpace::usage).freePages();
            assertTrue(free > 1_000, "free pages: " + free);

            assertEquals(100L, (long) harness.database().<Long>read(connection -> SqliteSpace.release(connection, 100)));
            assertEquals(free - 100, harness.database().read(SqliteSpace::usage).freePages());
            assertEquals(free - 100, (long) harness.database().<Long>read(connection -> SqliteSpace.release(connection, 1_000_000)));
            assertEquals(0, harness.database().read(SqliteSpace::usage).freePages());
        }
    }

    @Test
    public void plainExecuteStepsTheIncrementalVacuumOnlyOnce() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            SqliteFiles.bloat(harness.database(), 1_000, 2_000);
            long free = harness.database().read(SqliteSpace::usage).freePages();
            harness.database().read(connection -> {
                try (Statement statement = connection.createStatement()) {
                    assertFalse(statement.execute("PRAGMA incremental_vacuum(100)"), "sqlite-jdbc sees no result set");
                }
                return null;
            });
            assertEquals(free - 1, harness.database().read(SqliteSpace::usage).freePages(),
                    "one step of the pragma frees one page");
        }
    }

    @Test
    public void compactShrinksTheFileTurnsOnIncrementalModeAndResetsTheTemporaryFolder() throws Exception {
        SqliteFiles.legacy(folder);
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            SqliteFiles.fill(harness.database(), 4_000, 2_000);
            SqliteFiles.bloat(harness.database(), 8_000, 2_000);
            long before = SqliteFiles.fileBytes(folder);
            SqliteUsage usage = harness.database().read(SqliteSpace::usage);
            assertEquals(AutoVacuum.NONE, usage.autoVacuum());
            assertEquals(before, usage.fileBytes(), "checkpointed: the file is the page count");

            TempFiles temp = TempFiles.watch();
            try {
                harness.database().read(connection -> {
                    SqliteSpace.compact(connection, new StatementCancel());
                    return null;
                });
            } finally {
                temp.stop();
            }

            SqliteUsage after = harness.database().read(SqliteSpace::usage);
            assertEquals(AutoVacuum.INCREMENTAL, after.autoVacuum());
            assertEquals(0, after.freePages());
            assertEquals(after.fileBytes(), SqliteFiles.fileBytes(folder), "the write-ahead log was checkpointed");
            assertTrue(SqliteFiles.fileBytes(folder) < before / 2, before + " -> " + SqliteFiles.fileBytes(folder));
            assertEquals(0, Files.size(folder.resolve("hawkeye.db-wal")), "truncated");
            assertEquals(2, SqliteFiles.pragma(folder, "auto_vacuum"));
            assertEquals(4_000L, (long) harness.database().<Long>read(connection -> count(connection.createStatement(),
                    "SELECT COUNT(*) FROM " + SqliteFiles.FILLER)));
            assertEquals("", harness.database().read(connection -> text(connection.createStatement(),
                    "PRAGMA temp_store_directory")), "set back");
            if (temp.supported()) {
                assertTrue(temp.seen().stream().anyMatch(file -> file.startsWith(folder.toAbsolutePath().toString())
                        && file.contains("etilqs_")), "VACUUM's temporary file was in the database's folder: "
                        + temp.seen());
            }
        }
    }

    @Test
    public void aCancelInterruptsARunningVacuumAndChangesNothing() throws Exception {
        SqliteFiles.legacy(folder);
        try (SqliteHarness harness = SqliteHarness.open(folder);
                ExecutorService other = Executors.newSingleThreadExecutor()) {
            SqliteFiles.fill(harness.database(), 12_000, 2_000);
            SqliteFiles.bloat(harness.database(), 2_000, 2_000);
            StatementCancel cancel = new StatementCancel();
            AtomicBoolean ended = new AtomicBoolean();
            // SQLite forgets an interrupt that arrives before the statement steps, and one cancel after a fixed
            // sleep races the end of the VACUUM on a fast disk: cancel again and again while it is registered.
            Future<Void> canceller = other.submit(() -> {
                while (!ended.get()) {
                    if (cancel.active()) {
                        cancel.cancel();
                    }
                    Thread.onSpinWait();
                }
                return null;
            });
            SQLException failure;
            try {
                failure = assertThrows(SQLException.class, () -> harness.database().read(connection -> {
                    try (Statement mode = connection.createStatement()) {
                        mode.executeUpdate("PRAGMA auto_vacuum = INCREMENTAL");
                    }
                    try (Statement vacuum = connection.createStatement()) {
                        cancel.running(vacuum);
                        try {
                            vacuum.executeUpdate("VACUUM");
                        } finally {
                            cancel.done();
                        }
                    }
                    return null;
                }));
            } finally {
                ended.set(true);
            }
            canceller.get(10, TimeUnit.SECONDS);

            assertTrue(cancel.cancelled());
            assertTrue(String.valueOf(failure.getMessage()).contains("interrupt"), failure.getMessage());
            assertEquals(0, SqliteFiles.pragma(folder, "auto_vacuum"), "rolled back");
            assertEquals(12_000L, (long) harness.database().<Long>read(connection -> count(connection.createStatement(),
                    "SELECT COUNT(*) FROM " + SqliteFiles.FILLER)));
        }
    }

    @Test
    public void aCompactionCancelledBeforeItStartsRunsNothing() throws Exception {
        SqliteFiles.legacy(folder);
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            SqliteFiles.fill(harness.database(), 500, 2_000);
            StatementCancel cancel = new StatementCancel();
            cancel.cancel();

            assertThrows(SQLException.class, () -> harness.database().read(connection -> {
                SqliteSpace.compact(connection, cancel);
                return null;
            }), "nothing starts after a cancel");

            assertEquals(0, SqliteFiles.pragma(folder, "auto_vacuum"), "no VACUUM ran");
            assertEquals(500L, (long) harness.database().<Long>read(connection -> count(connection.createStatement(),
                    "SELECT COUNT(*) FROM " + SqliteFiles.FILLER)));
            assertEquals("", harness.database().read(connection -> text(connection.createStatement(),
                    "PRAGMA temp_store_directory")), "set back");
        }
    }

    private static long count(Statement statement, String sql) throws SQLException {
        try (statement; ResultSet rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static String text(Statement statement, String sql) throws SQLException {
        try (statement; ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() && rows.getString(1) != null ? rows.getString(1) : "";
        }
    }

    /** Records the files this process has open (Linux {@code /proc/self/fd}), deleted ones included. */
    private static final class TempFiles {

        private final Set<String> seen = ConcurrentHashMap.newKeySet();
        private final AtomicBoolean stop = new AtomicBoolean();
        private final Thread thread;
        private final boolean supported;

        private TempFiles(boolean supported) {
            this.supported = supported;
            this.thread = new Thread(this::poll, "fd-watch");
        }

        static TempFiles watch() {
            TempFiles files = new TempFiles(Files.isDirectory(Path.of("/proc/self/fd")));
            if (files.supported) {
                files.thread.start();
            }
            return files;
        }

        boolean supported() {
            return supported;
        }

        Set<String> seen() {
            return seen;
        }

        void stop() throws InterruptedException {
            stop.set(true);
            if (supported) {
                thread.join();
            }
        }

        private void poll() {
            while (!stop.get()) {
                try (Stream<Path> fds = Files.list(Path.of("/proc/self/fd"))) {
                    fds.forEach(fd -> {
                        try {
                            seen.add(Files.readSymbolicLink(fd).toString());
                        } catch (IOException | RuntimeException ignored) {
                            // The descriptor closed meanwhile.
                        }
                    });
                } catch (IOException | RuntimeException ignored) {
                    // Try again.
                }
            }
        }
    }
}
