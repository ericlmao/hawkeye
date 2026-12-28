package gg.moonrise.hawkeye.core.storage.disk;

import gg.moonrise.hawkeye.config.env.Environment;
import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.SqlWork;
import gg.moonrise.hawkeye.entity.disk.DiskReading;
import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.UnknownHostException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Measures the disk that holds a home database. For SQLite that is the file system of the file. A database server has
 * to tell it itself, and the first of these that answers counts:
 *
 * <ol>
 * <li>{@code storage.disk-query}, when set (nothing else is tried then);</li>
 * <li>MariaDB's {@code information_schema.DISKS} (its DISKS plugin, and the {@code FILE} privilege to read it), or
 * {@code pg_sys_disk_info()} of PostgreSQL's {@code system_stats} extension: the mount that holds the data folder;</li>
 * <li>the data folder on this machine, when the server demonstrably runs here.</li>
 * </ol>
 *
 * <p>MySQL and plain PostgreSQL have no figure of their own. Nothing here runs a program on the database host, even
 * where the user could ({@code COPY ... FROM PROGRAM}): an operator who wants that writes it into a function and names
 * it in {@code storage.disk-query}. Every call blocks, for {@link #ANSWER} at most once connected.
 */
@SpringComponent
@RequiredArgsConstructor
public final class DiskProbe {

    /** How long the database may take for one answer. */
    private static final Duration ANSWER = Duration.ofSeconds(10);

    /** A size below 1 MiB is no disk: the query returned percents or gigabytes. */
    private static final BigDecimal MIN_SIZE = BigDecimal.valueOf(1L << 20);

    private static final BigDecimal MAX_SIZE = BigDecimal.valueOf(Long.MAX_VALUE);

    private static final String HELP = "; storage.disk-query can tell it";

    /** Only a function that belongs to the extension: anybody may be able to create one of the same name. */
    private static final String SYSTEM_STATS = """
            SELECT quote_ident(n.nspname)
            FROM pg_proc p
            JOIN pg_namespace n ON n.oid = p.pronamespace
            JOIN pg_depend d ON d.classid = 'pg_proc'::regclass AND d.objid = p.oid AND d.deptype = 'e'
            JOIN pg_extension e ON d.refclassid = 'pg_extension'::regclass AND e.oid = d.refobjid
            WHERE e.extname = 'system_stats' AND p.proname = 'pg_sys_disk_info' AND p.pronargs = 0
                AND has_function_privilege(p.oid, 'EXECUTE')""";

    private final @NotNull Environment environment;

    /**
     * Measures the disk now.
     *
     * @param database   the home database; not used for SQLite, so a database that is stuck does not matter there
     * @param settings   the settings it was opened with
     * @param dataFolder the plugin's data folder, which a relative SQLite path is resolved against
     * @return the space, or why it is not known
     */
    public @NotNull DiskReading read(@NotNull Database database, @NotNull StorageSettings settings,
            @NotNull Path dataFolder) {
        try {
            Database limited = database.answeringWithin(ANSWER);
            return switch (settings.type()) {
                case SQLITE -> folder(dataFolder.resolve(settings.sqliteFile()).toAbsolutePath(),
                        settings.sqliteFile());
                case MYSQL, MARIADB -> settings.diskQuery().isEmpty() ? mysql(limited, settings)
                        : query(limited, settings.diskQuery());
                case POSTGRESQL -> settings.diskQuery().isEmpty() ? postgres(limited, settings)
                        : query(limited, settings.diskQuery());
            };
        } catch (SQLException | IOException | RuntimeException e) {
            return new DiskReading.Failed(reason(e));
        }
    }

    /**
     * The mount a folder is on: the one with the longest path that leads to it. A symbolic link on the way is not seen.
     *
     * @param mounts what the database host has mounted, {@link DiskSpace#place()} being the mount point
     * @param folder an absolute path on that host
     * @return the mount, empty when none leads to the folder
     */
    static @NotNull Optional<DiskSpace> holding(@NotNull List<DiskSpace> mounts, @NotNull String folder) {
        DiskSpace found = null;
        for (DiskSpace mount : mounts) {
            String path = mount.place();
            boolean holds = folder.equals(path) || folder.startsWith(path.endsWith("/") ? path : path + "/");
            // Of two mounts on one path the later one hides the other.
            if (holds && (found == null || path.length() >= found.place().length())) {
                found = mount;
            }
        }
        return Optional.ofNullable(found);
    }

    private @NotNull DiskReading mysql(@NotNull Database database, @NotNull StorageSettings settings)
            throws SQLException, IOException {
        List<String> server = database.transaction(connection -> row(connection,
                "SELECT @@version, @@hostname, @@datadir", 3));
        String version = Objects.requireNonNullElse(server.get(0), "");
        String folder = withoutTrailingSlash(Objects.requireNonNullElse(server.get(2), ""));
        String missing = "MySQL does not tell how full its disk is";
        if (version.contains("MariaDB")) {
            missing = "MariaDB tells how full its disk is only with its DISKS plugin (INSTALL SONAME 'disks')";
            List<String> plugins = database.transaction(connection -> row(connection, "SELECT COUNT(*) FROM "
                    + "information_schema.PLUGINS WHERE PLUGIN_NAME = 'DISKS' AND PLUGIN_STATUS = 'ACTIVE'", 1));
            if (!"0".equals(plugins.getFirst())) {
                missing = "MariaDB's DISKS plugin shows this user no disk with " + folder
                        + " on it (it needs the FILE privilege)";
                // In KiB. Without the privilege the table is empty, not an error.
                Optional<DiskSpace> disk = holding(database.transaction(mounts(
                        "SELECT Path, Total, Used, Available FROM information_schema.DISKS", 1024)), folder);
                if (disk.isPresent()) {
                    return new DiskReading.Measured(disk.get());
                }
            }
        }
        String host = Objects.requireNonNullElse(server.get(1), "");
        if (host.equalsIgnoreCase(hostName()) && isThisMachine(settings.address(environment).host())
                && isFolderHere(folder)) {
            return folder(Path.of(folder), folder);
        }
        return new DiskReading.Unavailable(missing + HELP);
    }

    private @NotNull DiskReading postgres(@NotNull Database database, @NotNull StorageSettings settings)
            throws SQLException, IOException {
        // Without pg_read_all_settings the view leaves data_directory out.
        List<String> server = database.transaction(connection -> row(connection, "SELECT pg_backend_pid(), "
                + "host(inet_server_addr()), (SELECT setting FROM pg_settings WHERE name = 'data_directory')", 3));
        String folder = server.get(2);
        if (folder == null) {
            return new DiskReading.Unavailable("PostgreSQL does not tell this user where its data is "
                    + "(GRANT pg_read_all_settings)" + HELP);
        }
        folder = withoutTrailingSlash(folder);
        String missing = "PostgreSQL tells how full its disk is only with the system_stats extension";
        List<String> schemas = database.transaction(connection -> column(connection, SYSTEM_STATS));
        if (!schemas.isEmpty()) {
            missing = "PostgreSQL's system_stats extension shows no disk with " + folder + " on it";
            Optional<DiskSpace> disk = holding(database.transaction(mounts("SELECT mount_point, total_space, "
                    + "used_space, free_space FROM " + schemas.getFirst() + ".pg_sys_disk_info()", 1)), folder);
            if (disk.isPresent()) {
                return new DiskReading.Measured(disk.get());
            }
        }
        // A tunnel or a container behind a local port has another address, process or folder.
        String address = server.get(1);
        if (address != null && isThisMachine(address) && isThisMachine(settings.address(environment).host())
                && ProcessHandle.of(Long.parseLong(server.get(0))).isPresent() && isFolderHere(folder)) {
            return folder(Path.of(folder), folder);
        }
        return new DiskReading.Unavailable(missing + HELP);
    }

    private static @NotNull DiskReading query(@NotNull Database database, @NotNull String sql) throws SQLException {
        String key = "storage.disk-query";
        try {
            return database.transaction(connection -> {
                try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
                    if (!rows.next()) {
                        return new DiskReading.Unavailable(key + " returned no row");
                    }
                    if (rows.getMetaData().getColumnCount() < 2) {
                        return new DiskReading.Unavailable(key + " must return two numbers: size and free bytes");
                    }
                    BigDecimal total = rows.getBigDecimal(1);
                    BigDecimal free = rows.getBigDecimal(2);
                    if (total == null || free == null || total.compareTo(MIN_SIZE) < 0
                            || total.compareTo(MAX_SIZE) > 0 || free.compareTo(total) > 0) {
                        return new DiskReading.Unavailable(key + " must return the size and the free space in bytes, "
                                + "not " + total + " and " + free);
                    }
                    // A quota that is used up may leave less than nothing.
                    long left = free.signum() > 0 ? free.longValue() : 0;
                    return new DiskReading.Measured(new DiskSpace(key, total.longValue(), total.longValue() - left,
                            left));
                }
            });
        } catch (SQLException e) {
            if (e instanceof SQLTransientException || Objects.requireNonNullElse(e.getSQLState(), "")
                    .startsWith("08")) {
                throw e;
            }
            return new DiskReading.Unavailable(key + " failed: " + reason(e));
        }
    }

    /** The file system of a path on this machine; of its folder while the file does not exist yet. */
    private static @NotNull DiskReading folder(@NotNull Path path, @NotNull String place) throws IOException {
        FileStore store = Files.getFileStore(Files.exists(path) ? path : path.getParent());
        long total = store.getTotalSpace();
        if (total <= 0) {
            return new DiskReading.Unavailable("the file system of " + place + " does not tell its size");
        }
        return new DiskReading.Measured(new DiskSpace(place, total, total - store.getUnallocatedSpace(),
                store.getUsableSpace()));
    }

    private static @NotNull SqlWork<List<DiskSpace>> mounts(@NotNull String sql, long unit) {
        return connection -> {
            List<DiskSpace> mounts = new ArrayList<>();
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
                while (rows.next()) {
                    if (rows.getString(1) != null && rows.getLong(2) > 0) {
                        mounts.add(new DiskSpace(rows.getString(1), rows.getLong(2) * unit, rows.getLong(3) * unit,
                                rows.getLong(4) * unit));
                    }
                }
            }
            return mounts;
        };
    }

    /** The first row as text, {@code null} for an SQL {@code NULL}. */
    private static @NotNull List<@Nullable String> row(@NotNull Connection connection, @NotNull String sql,
            int columns) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            if (!rows.next()) {
                throw new SQLException("no answer to " + sql);
            }
            List<String> values = new ArrayList<>(columns);
            for (int i = 1; i <= columns; i++) {
                values.add(rows.getString(i));
            }
            return values;
        }
    }

    private static @NotNull List<String> column(@NotNull Connection connection, @NotNull String sql)
            throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            List<String> values = new ArrayList<>();
            while (rows.next()) {
                values.add(rows.getString(1));
            }
            return values;
        }
    }

    private static boolean isThisMachine(@NotNull String host) throws IOException {
        try {
            InetAddress address = InetAddress.getByName(host);
            return address.isLoopbackAddress() || NetworkInterface.getByInetAddress(address) != null;
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private static boolean isFolderHere(@NotNull String folder) {
        return !folder.isEmpty() && Files.isDirectory(Path.of(folder));
    }

    private static @NotNull String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            // The name does not resolve, so it cannot be compared: the database counts as another machine's.
            return "";
        }
    }

    private static @NotNull String withoutTrailingSlash(@NotNull String folder) {
        return folder.length() > 1 && folder.endsWith("/") ? folder.substring(0, folder.length() - 1) : folder;
    }

    private static @NotNull String reason(@NotNull Exception error) {
        return Objects.requireNonNullElse(error.getMessage(), error.getClass().getSimpleName());
    }
}
