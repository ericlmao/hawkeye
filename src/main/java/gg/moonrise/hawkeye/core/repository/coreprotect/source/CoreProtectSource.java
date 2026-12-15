package gg.moonrise.hawkeye.core.repository.coreprotect.source;

import gg.moonrise.hawkeye.core.repository.coreprotect.driver.SourceDrivers;
import gg.moonrise.hawkeye.core.repository.coreprotect.packed.PackedScan;
import gg.moonrise.hawkeye.core.repository.coreprotect.packed.PackedStore;
import gg.moonrise.hawkeye.core.repository.coreprotect.reader.RowidScan;
import gg.moonrise.hawkeye.core.repository.coreprotect.reader.SourceNamesReader;
import gg.moonrise.hawkeye.core.repository.coreprotect.reader.SourceRowMapper;
import gg.moonrise.hawkeye.core.repository.coreprotect.reader.SpawnUuids;
import gg.moonrise.hawkeye.core.repository.coreprotect.reader.TableScan;
import gg.moonrise.hawkeye.core.repository.coreprotect.reader.TimeScan;
import gg.moonrise.hawkeye.core.repository.coreprotect.schema.SourceDialect;
import gg.moonrise.hawkeye.core.repository.coreprotect.schema.SourceSchema;
import gg.moonrise.hawkeye.entity.importer.source.SourceCursor;
import gg.moonrise.hawkeye.entity.importer.source.SourceNames;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import gg.moonrise.hawkeye.entity.importer.source.SourceSettings;
import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import gg.moonrise.hawkeye.entity.importer.source.SourceType;
import gg.moonrise.hawkeye.util.redact.RedactedErrors;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * One open CoreProtect database: a single read-only JDBC connection (not a pool) and the readers over
 * it. Each table is walked in the engine's cheap physical order ({@link #order()}): rowid windows on
 * SQLite, MySQL and DuckDB ({@link RowidScan}), {@code (time, rowid)} keyset pages on ClickHouse
 * ({@link TimeScan}). A SQLite database in the packed layout of the {@code ericlmao/CoreProtect} fork
 * (activity packed into compressed segments, {@link PackedStore}) is read in time order instead, a day
 * of a table at a time ({@link PackedScan}). Columns and optional tables an older CoreProtect lacks read
 * as NULL or as absent. Used by one thread at a time; close it when done.
 */
@Slf4j
public final class CoreProtectSource implements AutoCloseable {

    /** CoreProtect's {@code database_lock.status} while a migration is incomplete. */
    public static final int MIGRATING = 2;

    /** The folder below the JVM's temporary folder a packed source spools into when none is given. */
    public static final String SPOOL_FOLDER = "hawkeye-import-spool";

    /** The tables every CoreProtect database has; without them it is something else. */
    public static final List<String> REQUIRED_TABLES = List.of("block", "user", "world");

    private final @NotNull SourceSettings settings;
    private final @NotNull Connection connection;
    private final @NotNull SourceSchema schema;
    private final @NotNull TableScan scan;
    private final boolean packed;
    private final @NotNull SpawnUuids spawns;
    private final @NotNull SourceNamesReader names;

    private CoreProtectSource(@NotNull SourceSettings settings, @NotNull Connection connection,
            @NotNull Path spoolFolder) throws SQLException {
        SourceDialect dialect = SourceDialect.of(settings.type());
        this.settings = settings;
        this.connection = connection;
        this.schema = new SourceSchema(connection, settings, dialect);
        this.packed = dialect == SourceDialect.SQLITE && PackedStore.present(schema);
        SourceRowMapper mapper = new SourceRowMapper(schema);
        if (packed) {
            this.scan = new PackedScan(new PackedStore(connection, schema), spoolFolder);
        } else {
            this.scan = switch (dialect.order()) {
                case ROWID -> new RowidScan(connection, schema, mapper);
                case TIME -> new TimeScan(connection, schema, mapper);
            };
        }
        this.spawns = new SpawnUuids(connection, schema);
        this.names = new SourceNamesReader(connection, schema);
    }

    /**
     * Opens a source read-only. A file engine always reads the {@code co_} tables, whatever prefix the
     * settings carry.
     *
     * @param settings the source
     * @param driver   the engine's driver ({@link SourceDrivers})
     * @return the open source
     * @throws SQLException when the prefix, host or database is invalid, the connection cannot be opened, or
     *                      the database lacks a table of {@link #REQUIRED_TABLES} (it is not CoreProtect's)
     */
    public static @NotNull CoreProtectSource open(@NotNull SourceSettings settings, @NotNull Driver driver)
            throws SQLException {
        return open(settings, driver, Path.of(System.getProperty("java.io.tmpdir"), SPOOL_FOLDER));
    }

    /**
     * Opens a source read-only, as {@link #open(SourceSettings, Driver)} does.
     *
     * @param settings    the source
     * @param driver      the engine's driver ({@link SourceDrivers})
     * @param spoolFolder where a packed source sorts each day of a table on disk ({@link PackedScan}); it
     *                    can take a few gigabytes and must not be a RAM-backed folder
     * @return the open source
     * @throws SQLException as {@link #open(SourceSettings, Driver)}
     */
    public static @NotNull CoreProtectSource open(@NotNull SourceSettings settings, @NotNull Driver driver,
            @NotNull Path spoolFolder) throws SQLException {
        SourceSettings effective = fileEngine(settings.type()) && !settings.prefix().equals(SourceSettings.DEFAULT_PREFIX)
                ? SourceSettings.ofFile(settings.type(), settings.file()) : settings;
        if (!SourceDialect.validPrefix(effective.prefix())) {
            throw new SQLException("invalid CoreProtect table prefix \"" + effective.prefix() + "\"");
        }
        if (!fileEngine(effective.type()) && (!SourceDialect.validHost(effective.host())
                || !SourceDialect.validDatabase(effective.database()))) {
            throw new SQLException("invalid CoreProtect host or database in " + effective.describe());
        }
        SourceDialect dialect = SourceDialect.of(effective.type());
        Connection connection = driver.connect(dialect.url(effective), dialect.properties(effective));
        if (connection == null) {
            throw new SQLException("the " + effective.type() + " driver does not accept " + effective.describe());
        }
        try {
            dialect.prepare(connection);
            CoreProtectSource source = new CoreProtectSource(effective, connection, spoolFolder);
            source.requireTables();
            return source;
        } catch (SQLException | RuntimeException e) {
            closeQuietly(connection, e);
            throw e;
        }
    }

    /**
     * Where the source is.
     *
     * @return the settings it was opened with
     */
    public @NotNull SourceSettings settings() {
        return settings;
    }

    /**
     * The scan order, as an import's checkpoint stores it.
     *
     * @return {@code rowid} (SQLite, MySQL, DuckDB) or {@code time} (ClickHouse, the packed layout)
     */
    public @NotNull String order() {
        return (packed ? SourceDialect.ScanOrder.TIME : SourceDialect.of(settings.type()).order()).key();
    }

    /**
     * Whether the database uses the packed layout of the {@code ericlmao/CoreProtect} fork.
     *
     * @return {@code true} when its tables are read through {@link PackedScan}
     */
    public boolean packed() {
        return packed;
    }

    /**
     * How long before a run's start its rows end, so rows another process is still writing are not passed
     * by ({@link SourceDialect#settleSeconds()}).
     *
     * @return seconds: 120 on MySQL and ClickHouse, 0 on SQLite and DuckDB
     */
    public long settleSeconds() {
        return SourceDialect.of(settings.type()).settleSeconds();
    }

    /**
     * Whether the scan order is by time, so a row's place in it depends on its time
     * ({@link SourceDialect.ScanOrder#TIME}: ClickHouse, the packed layout).
     *
     * @return {@code true} in time order
     */
    public boolean timeOrder() {
        return packed || SourceDialect.of(settings.type()).order() == SourceDialect.ScanOrder.TIME;
    }

    /**
     * What identifies this CoreProtect database wherever it is reached from: the time and version of its
     * first {@code version} row (written when CoreProtect created it). Without one, a hash of the
     * location.
     *
     * @return {@code "<time>:<version>"}, or {@code "location-<hex>"}
     * @throws SQLException when reading fails
     */
    public @NotNull String fingerprint() throws SQLException {
        if (schema.has("version", "time") && schema.has("version", "version")) {
            String sql = "SELECT " + schema.dialect().quote("time") + ", " + schema.dialect().quote("version")
                    + " FROM " + schema.table("version") + " ORDER BY rowid LIMIT 1";
            try (PreparedStatement statement = connection.prepareStatement(sql);
                    ResultSet rows = statement.executeQuery()) {
                if (rows.next()) {
                    return rows.getLong(1) + ":" + rows.getString(2);
                }
            }
        }
        return "location-" + hash(settings.describe());
    }

    /**
     * Whether a CoreProtect migration of this database is incomplete ({@code database_lock.status} 2):
     * its rows must not be imported then.
     *
     * @return {@code true} while migrating
     * @throws SQLException when reading fails
     */
    public boolean migrating() throws SQLException {
        if (!schema.has("database_lock", "status")) {
            return false;
        }
        try (PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM "
                + schema.table("database_lock") + " WHERE " + schema.dialect().quote("status") + " = ?")) {
            statement.setInt(1, MIGRATING);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() && rows.getLong(1) > 0;
            }
        }
    }

    /**
     * The event tables this database has.
     *
     * @return the tables, in merge order
     * @throws SQLException when the connection fails
     */
    public @NotNull Set<SourceTable> tables() throws SQLException {
        Set<SourceTable> tables = EnumSet.noneOf(SourceTable.class);
        for (SourceTable table : SourceTable.values()) {
            if (schema.exists(table.tableName())) {
                tables.add(table);
            }
        }
        return tables;
    }

    /**
     * A snapshot of the dictionaries.
     *
     * @return users, worlds, materials, block data tokens and entity names
     * @throws SQLException when reading fails
     */
    public @NotNull SourceNames names() throws SQLException {
        return names.read();
    }

    /**
     * The next rows after a cursor, in scan order. A spawn row ({@code block} action 13) carries its
     * entity's UUID when {@code entity_spawn} knows it.
     *
     * @param table a table from {@link #tables()}
     * @param after the last row consumed
     * @param limit the most rows
     * @return at most {@code limit} rows; empty when nothing more follows right now
     * @throws SQLException when reading fails
     */
    public @NotNull List<SourceRow> read(@NotNull SourceTable table, @NotNull SourceCursor after, int limit)
            throws SQLException {
        List<SourceRow> rows = scan.read(table, after, limit);
        return table == SourceTable.BLOCK ? spawns.resolve(rows) : rows;
    }

    /**
     * About how many rows follow a cursor, for progress: {@code MAX(rowid)} minus the cursor in rowid
     * order (never a full count), a count beyond the cursor on ClickHouse.
     *
     * @param table a table from {@link #tables()}
     * @param after the last row consumed
     * @return the estimate, never negative
     * @throws SQLException when reading fails
     */
    public long remaining(@NotNull SourceTable table, @NotNull SourceCursor after) throws SQLException {
        return scan.remaining(table, after);
    }

    /**
     * Checks a cursor stored by an earlier run against the table as it is now. A time-order cursor and the
     * start are kept. In rowid order the cursor is kept while its row is still there with the same time,
     * or is missing because a purge deleted it (MySQL, DuckDB and SQLite's {@code block} keep row ids). Its
     * row with another time, or a missing row in any other SQLite table, means the table was renumbered (a
     * SQLite {@code /co purge} rebuilds every table but {@code block}); reading then continues after the
     * last row stamped at or before the cursor's time.
     *
     * @param table  a table from {@link #tables()}
     * @param cursor the stored cursor
     * @return the cursor, or the re-anchored one: {@code (cursor.time, MAX(rowid) of the rows stamped at
     *         or before it, or 0)}
     * @throws SQLException when reading fails
     */
    public @NotNull SourceCursor anchor(@NotNull SourceTable table, @NotNull SourceCursor cursor)
            throws SQLException {
        return scan.anchor(table, cursor);
    }

    @Override
    public void close() {
        if (scan instanceof PackedScan spooled) {
            spooled.close();
        }
        try {
            connection.close();
        } catch (SQLException e) {
            log.warn("Could not close the CoreProtect connection to {}", settings.describe(),
                    RedactedErrors.safe(e, settings.redactor()));
        }
    }

    private void requireTables() throws SQLException {
        for (String table : REQUIRED_TABLES) {
            if (!schema.exists(table)) {
                throw new SQLException("not a CoreProtect database: no table " + settings.prefix() + table + " in "
                        + settings.describe());
            }
        }
    }

    private static boolean fileEngine(@NotNull SourceType type) {
        return type == SourceType.SQLITE || type == SourceType.DUCKDB;
    }

    private static @NotNull String hash(@NotNull String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java runtime has SHA-256", e);
        }
    }

    private static void closeQuietly(@NotNull Connection connection, @NotNull Exception cause) {
        try {
            connection.close();
        } catch (SQLException close) {
            cause.addSuppressed(close);
        }
    }
}
