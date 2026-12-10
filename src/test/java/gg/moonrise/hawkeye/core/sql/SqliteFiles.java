package gg.moonrise.hawkeye.core.sql;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.jetbrains.annotations.NotNull;

/** SQLite files for the space tests: databases as older builds created them, and free pages to reclaim. */
public final class SqliteFiles {

    /** The filler table {@link #fill} writes. */
    public static final String FILLER = "filler";

    /** The table {@link #bloat} writes and empties. */
    public static final String BLOAT = "bloat";

    private SqliteFiles() {
    }

    /**
     * Creates {@code hawkeye.db} in a folder the way builds before incremental auto-vacuum did: WAL mode,
     * {@code auto_vacuum} 0, already holding a table, so opening it with {@link SqliteHarness} keeps the mode.
     *
     * @param folder the folder
     * @throws SQLException when SQLite fails
     */
    public static void legacy(@NotNull Path folder) throws SQLException {
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            throw new SQLException(e);
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + folder.resolve("hawkeye.db"));
                Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("CREATE TABLE " + FILLER + " (b BLOB)");
        }
    }

    /**
     * Writes rows of random bytes into the bloat table and deletes them again, leaving their pages free.
     *
     * @param database the database
     * @param rows     how many rows
     * @param bytes    bytes per row
     * @throws SQLException when SQLite fails
     */
    public static void bloat(@NotNull Database database, int rows, int bytes) throws SQLException {
        fill(database, BLOAT, rows, bytes);
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM " + BLOAT);
                statement.execute("PRAGMA wal_checkpoint(TRUNCATE)");
            }
            return null;
        });
    }

    /**
     * Writes rows of random bytes into the filler table, which it creates when missing.
     *
     * @param database the database
     * @param rows     how many rows
     * @param bytes    bytes per row
     * @throws SQLException when SQLite fails
     */
    public static void fill(@NotNull Database database, int rows, int bytes) throws SQLException {
        fill(database, FILLER, rows, bytes);
    }

    private static void fill(@NotNull Database database, @NotNull String table, int rows, int bytes)
            throws SQLException {
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE TABLE IF NOT EXISTS " + table + " (b BLOB)");
            }
            return null;
        });
        database.transaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < "
                        + rows + ") INSERT INTO " + table + " (b) SELECT randomblob(" + bytes + ") FROM n");
            }
            return null;
        });
    }

    /**
     * A pragma's value, read on a new connection of its own (not the pool's).
     *
     * @param folder the folder holding {@code hawkeye.db}
     * @param pragma the pragma name
     * @return its value
     * @throws SQLException when SQLite fails
     */
    public static long pragma(@NotNull Path folder, @NotNull String pragma) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + folder.resolve("hawkeye.db"));
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("PRAGMA " + pragma)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    /**
     * Copies a closed database ({@code hawkeye.db} and any write-ahead log beside it) into a new folder,
     * so tests that change a costly fixture each start from the same copy of it.
     *
     * @param from the folder holding {@code hawkeye.db}, closed
     * @param to   the folder to create
     * @throws IOException when copying fails
     */
    public static void copy(@NotNull Path from, @NotNull Path to) throws IOException {
        Files.createDirectories(to);
        for (String name : new String[] {"hawkeye.db", "hawkeye.db-wal", "hawkeye.db-shm"}) {
            if (Files.exists(from.resolve(name))) {
                Files.copy(from.resolve(name), to.resolve(name));
            }
        }
    }

    /**
     * The size of the main database file on disk.
     *
     * @param folder the folder holding {@code hawkeye.db}
     * @return its bytes
     * @throws IOException when the file cannot be read
     */
    public static long fileBytes(@NotNull Path folder) throws IOException {
        return Files.size(folder.resolve("hawkeye.db"));
    }
}
