package gg.moonrise.hawkeye.core.sql;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.config.file.StorageType;
import java.lang.reflect.Field;
import java.net.URI;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jetbrains.annotations.NotNull;

/** The database servers that integration tests reach through an environment variable. */
public final class ServerDatabases {

    private ServerDatabases() {
    }

    /** Makes the tables. */
    public static @NotNull MigrationResult migrate(@NotNull Database database) throws SQLException {
        return database.read(connection -> Migrations.apply(connection, database.dialect(), database.tables()));
    }

    /** Settings from {@code scheme://user:password@host:port/database}. */
    public static @NotNull StorageSettings settings(@NotNull URI uri, @NotNull String prefix) {
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        StorageType type = scheme.startsWith("postgres") ? StorageType.POSTGRESQL
                : scheme.equals("mariadb") ? StorageType.MARIADB : StorageType.MYSQL;
        String[] user = uri.getUserInfo() == null ? new String[] {"", ""} : uri.getUserInfo().split(":", 2);
        return StorageSettings.server(type, uri.getHost(), uri.getPort(), uri.getPath().substring(1), user[0],
                user.length > 1 ? user[1] : "", prefix);
    }

    /** Whether an environment variable names a server: as in build.gradle.kts, one that is blank or 0 does not. */
    public static boolean named(@NotNull String variable) {
        String url = System.getenv(variable);
        return url != null && !url.isBlank() && !url.equals("0");
    }

    /** The address in an environment variable; the test is skipped when it names no server. */
    public static @NotNull URI uri(@NotNull String variable) {
        assumeTrue(named(variable), variable + " is not set");
        return URI.create(System.getenv(variable));
    }

    /**
     * Settings of the engine that an environment variable names; the test is skipped without it. After the name of
     * PostgreSQL's, " repeatable read" begins transactions as an operator can set it up for a server or a role; after
     * MariaDB's, " snapshot isolation" gives an older server the default of 11.6.2 and later.
     */
    public static @NotNull StorageSettings settings(@NotNull String engine, @NotNull String prefix) throws Exception {
        String variable = engine.split(" ")[0];
        StorageSettings settings = settings(uri(variable), prefix);
        if (variable.equals(engine)) {
            return settings;
        }
        Field parameters = StorageSettings.class.getDeclaredField("parameters");
        parameters.setAccessible(true);
        parameters.set(settings, engine.endsWith(" snapshot isolation")
                ? Map.of("sessionVariables", "innodb_snapshot_isolation=ON")
                : Map.of("options", "-c default_transaction_isolation=repeatable\\ read"));
        return settings;
    }

    /** Drops the tables. */
    public static void drop(@NotNull Database database) throws SQLException {
        Tables t = database.tables();
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                for (String table : List.of(t.setting(), t.dataMigration(), t.importState(), t.regionSegment(),
                        t.blockSegment(), t.actorSegment(), t.textSegment(), t.segmentIndex(), t.legacyPlaceRegion(),
                        t.legacyPlaceChunk(), t.legacyPlaceState(), t.segmentFlag(), t.segment(), t.lease(), t.job(),
                        t.event(), t.type(), t.actor(), t.world(), t.server(), t.schemaVersion())) {
                    statement.execute("DROP TABLE IF EXISTS " + table);
                }
            }
            return null;
        });
    }
}
