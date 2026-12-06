package gg.moonrise.hawkeye.core.sql;

import gg.moonrise.hawkeye.entity.storage.AutoVacuum;
import gg.moonrise.hawkeye.entity.storage.SqliteUsage;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Giving a SQLite database's free pages back to the file system (docs/architecture.md, "Space on
 * SQLite"). SQLite keeps the pages its deletes free inside the file; with {@code auto_vacuum=NONE} (the
 * default of a file created without it) only a full {@code VACUUM} shrinks the file, with
 * {@code auto_vacuum=INCREMENTAL} {@code PRAGMA incremental_vacuum} releases free pages in steps. Every
 * method runs on the caller's connection, in auto-commit mode; the file shrinks at the next checkpoint
 * of the write-ahead log.
 */
@Slf4j
public final class SqliteSpace {

    private SqliteSpace() {
    }

    /**
     * Reads the database's page counts and auto-vacuum mode.
     *
     * @param connection a connection
     * @return the usage
     * @throws SQLException when a pragma fails
     */
    public static @NotNull SqliteUsage usage(@NotNull Connection connection) throws SQLException {
        return new SqliteUsage(pragma(connection, "page_size"), pragma(connection, "page_count"),
                pragma(connection, "freelist_count"), AutoVacuum.of((int) pragma(connection, "auto_vacuum")));
    }

    /**
     * Makes a database that has no table yet use incremental auto-vacuum ({@code PRAGMA auto_vacuum} and a
     * {@code VACUUM}, instant on an empty file). A database with tables is left as it is.
     *
     * @param connection a connection in auto-commit mode
     * @return {@code true} when the mode was set
     * @throws SQLException when a statement fails
     */
    public static boolean initialize(@NotNull Connection connection) throws SQLException {
        if (AutoVacuum.of((int) pragma(connection, "auto_vacuum")) != AutoVacuum.NONE
                || count(connection, "SELECT COUNT(*) FROM sqlite_master") > 0) {
            return false;
        }
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("PRAGMA auto_vacuum = INCREMENTAL");
            statement.executeUpdate("VACUUM");
        }
        return true;
    }

    /**
     * Releases up to {@code maxPages} free pages ({@code PRAGMA incremental_vacuum}), one short write. The
     * pragma frees one page per step; sqlite-jdbc's {@code execute} steps it once, {@code executeUpdate}
     * to the end. Does nothing unless the database uses incremental auto-vacuum.
     *
     * @param connection a connection in auto-commit mode
     * @param maxPages   the most pages to release, at least 1
     * @return the pages released
     * @throws SQLException when the statement fails (the database busy beyond the busy timeout, say)
     */
    public static long release(@NotNull Connection connection, int maxPages) throws SQLException {
        long before = pragma(connection, "freelist_count");
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("PRAGMA incremental_vacuum(" + Math.max(1, maxPages) + ")");
        }
        return before - pragma(connection, "freelist_count");
    }

    /**
     * Checkpoints the write-ahead log without waiting for readers ({@code PASSIVE}): the main file takes
     * the released pages' new size once nothing reads an older snapshot.
     *
     * @param connection a connection
     * @throws SQLException when the checkpoint fails
     */
    public static void checkpoint(@NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet ignored = statement.executeQuery("PRAGMA wal_checkpoint(PASSIVE)")) {
            // The result row (busy, log pages, checkpointed pages) is not needed.
        }
    }

    /**
     * Rewrites the whole database with incremental auto-vacuum ({@code PRAGMA auto_vacuum = INCREMENTAL},
     * {@code VACUUM}) and truncates the write-ahead log ({@code wal_checkpoint(TRUNCATE)}), so the file
     * shrinks to its live pages and releases space by itself from then on. Nothing else may use the
     * database meanwhile ({@link Database#exclusive}). {@code VACUUM} writes a temporary copy into SQLite's
     * temporary folder, which on game-server hosts is often a small {@code /tmp}: for the duration it is
     * pointed at the database's own folder ({@code PRAGMA temp_store_directory}, process-wide for this
     * copy of the native library) and set back afterwards. A cancel interrupts the {@code VACUUM}, which
     * SQLite rolls back; so does a failure (a full disk), which changes nothing.
     *
     * @param connection a connection in auto-commit mode
     * @param cancel     lets another thread stop the statements
     * @throws SQLException when a statement fails or is cancelled
     */
    public static void compact(@NotNull Connection connection, @NotNull StatementCancel cancel) throws SQLException {
        boolean redirected = redirectTemp(connection);
        try {
            run(connection, cancel, "PRAGMA auto_vacuum = INCREMENTAL");
            run(connection, cancel, "VACUUM");
        } finally {
            if (redirected) {
                setTemp(connection, "");
            }
        }
        run(connection, cancel, "PRAGMA wal_checkpoint(TRUNCATE)");
    }

    /**
     * The main database file.
     *
     * @param connection a connection
     * @return its path; empty for an in-memory or temporary database
     * @throws SQLException when the pragma fails
     */
    public static @NotNull Optional<Path> file(@NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("PRAGMA database_list")) {
            while (rows.next()) {
                String file = rows.getString(3);
                if ("main".equals(rows.getString(2)) && file != null && !file.isEmpty()) {
                    return Optional.of(Path.of(file));
                }
            }
        }
        return Optional.empty();
    }

    private static boolean redirectTemp(@NotNull Connection connection) throws SQLException {
        Optional<Path> folder = file(connection).map(Path::toAbsolutePath).map(Path::getParent);
        if (folder.isEmpty()) {
            return false;
        }
        try {
            setTemp(connection, folder.get().toString());
            return true;
        } catch (SQLException e) {
            log.debug("Could not point SQLite's temporary folder at {}; VACUUM uses the default one", folder.get(), e);
            return false;
        }
    }

    private static void setTemp(@NotNull Connection connection, @NotNull String folder) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("PRAGMA temp_store_directory = '" + folder.replace("'", "''") + "'");
        }
    }

    private static void run(@NotNull Connection connection, @NotNull StatementCancel cancel, @NotNull String sql)
            throws SQLException {
        try (Statement statement = connection.createStatement()) {
            cancel.running(statement);
            try {
                statement.executeUpdate(sql);
            } finally {
                cancel.done();
            }
        }
    }

    private static long pragma(@NotNull Connection connection, @NotNull String name) throws SQLException {
        return count(connection, "PRAGMA " + name);
    }

    private static long count(@NotNull Connection connection, @NotNull String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getLong(1) : 0;
        }
    }
}
