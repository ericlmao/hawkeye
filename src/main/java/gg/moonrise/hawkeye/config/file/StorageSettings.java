package gg.moonrise.hawkeye.config.file;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import de.exlll.configlib.SerializeWith;
import gg.moonrise.hawkeye.config.env.EnvReferences;
import gg.moonrise.hawkeye.config.env.EnvValue;
import gg.moonrise.hawkeye.config.env.Environment;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A database connection: the home shard ({@code storage}) or a remote shard ({@code network.shards}).
 *
 * <p>The host, the port, the user, the password and the parameter values may hold {@code ${NAME}} references
 * to environment variables ({@link EnvReferences}); the defaults read {@code HAWKEYE_DB_HOST},
 * {@code HAWKEYE_DB_USERNAME} and {@code HAWKEYE_DB_PASSWORD}. The host may carry the port
 * ({@code db.example.com:3306}). The object keeps the text as written: references are resolved only when a
 * connection is opened ({@link #address}, {@link #login}). None of the credentials is reachable through a
 * getter or shown by {@link #toString()}; the host and the port are read through {@link #address}.
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode
@ToString
@Configuration
public final class StorageSettings {

    /** The environment variable the default {@code host} reads. */
    public static final String HOST_VARIABLE = "HAWKEYE_DB_HOST";

    /** The environment variable a {@code port} of {@code ${HAWKEYE_DB_PORT}} reads; the default port is 0. */
    public static final String PORT_VARIABLE = "HAWKEYE_DB_PORT";

    /** The environment variable the default {@code username} reads. */
    public static final String USERNAME_VARIABLE = "HAWKEYE_DB_USERNAME";

    /** The environment variable the default {@code password} reads. */
    public static final String PASSWORD_VARIABLE = "HAWKEYE_DB_PASSWORD";

    private static final Pattern PREFIX = Pattern.compile("[a-z0-9_]{0,24}");

    private static final Pattern PORT = Pattern.compile("[0-9]{1,5}");

    /** An IPv6 address written without brackets, with an optional zone ({@code fe80::1%eth0}). */
    private static final Pattern BARE_IPV6 = Pattern.compile("[0-9A-Fa-f:.]+(%[A-Za-z0-9_.-]+)?");

    private static final int MAX_PORT = 65_535;

    @Comment("SQLITE, MYSQL, MARIADB or POSTGRESQL.")
    private StorageType type = StorageType.SQLITE;

    @Comment("SQLite only: the database file inside the plugin folder.")
    private String sqliteFile = "hawkeye.db";

    @Comment({"The server's host name or address, with its port if it has one (db.example.com:3306, [::1]:5432).",
            "${NAME} is replaced by the variable NAME as in the user below. The default reads HAWKEYE_DB_HOST,",
            "which MYSQL, MARIADB and POSTGRESQL then need set; write a host here to do without it. Give each",
            "shard its own (e.g. ${HAWKEYE_SHARD_EU_HOST}): a shard without one reads HAWKEYE_DB_HOST too."})
    @Getter(AccessLevel.NONE)
    private String host = "${" + HOST_VARIABLE + "}";

    @Comment({"0 uses the port in host, else the engine's default (3306 or 5432). ${NAME} works here too",
            "(port: '${HAWKEYE_DB_PORT}'); an empty value is 0. A port in host and a different one here is an",
            "error."})
    @Getter(AccessLevel.NONE)
    @SerializeWith(serializer = PortValueSerializer.class)
    private String port = "0";

    private String database = "hawkeye";

    @Comment({"The user and password. Environment variables are the recommended way: ${NAME} is replaced by the",
            "variable NAME when Hawkeye connects, and an unset variable is a configuration error. A literal value",
            "works too. Give each shard its own variables (e.g. ${HAWKEYE_SHARD_EU_PASSWORD}). Hawkeye never logs",
            "or shows these values."})
    @Getter(AccessLevel.NONE)
    @ToString.Exclude
    @SerializeWith(serializer = TextValueSerializer.class)
    private String username = "${" + USERNAME_VARIABLE + "}";

    @Getter(AccessLevel.NONE)
    @ToString.Exclude
    @SerializeWith(serializer = TextValueSerializer.class)
    private String password = "${" + PASSWORD_VARIABLE + "}";

    @Comment({"Extra driver parameters, e.g. sslMode: verify-full. Values may use ${NAME} as well.",
            "MySQL and MariaDB connect without TLS (sslMode: disable) unless sslMode or useSsl is set here."})
    @Getter(AccessLevel.NONE)
    @ToString.Exclude
    @SerializeWith(serializer = TextValueSerializer.class, nesting = 1)
    private Map<String, String> parameters = Map.of();

    @Comment("Prefix of every table. Servers that share a database must use the same prefix.")
    private String tablePrefix = "hawkeye_";

    @Comment("Connections in the pool: one for the writer, the rest for lookups and rollbacks.")
    private int poolSize = 6;

    private long connectionTimeoutMillis = 10_000;

    @Comment({"MYSQL, MARIADB and POSTGRESQL: a query the disk monitor runs instead of asking the database itself. Its",
            "first row gives two numbers: the size of the disk and what is free of it, in bytes. Empty asks the",
            "database: MariaDB with its DISKS plugin, PostgreSQL with the system_stats extension, and any of them when",
            "it runs on this machine. Ways to write one: https://ericlmao.github.io/hawkeye/admin/disk/"})
    private String diskQuery = "";

    /**
     * Where the server listens, with every {@code ${NAME}} reference resolved. Validation ({@link #problems})
     * makes sure it resolves for a server engine.
     *
     * @param environment where variables are looked up
     * @return the host and the port: the one in {@code host}, else {@code port}, else the engine's default
     * @throws IllegalStateException when a referenced variable is not set or the host or the port is not
     *                               valid; the message names the key
     */
    public @NotNull StorageAddress address(@NotNull Environment environment) {
        return switch (resolveAddress("", environment)) {
            case AddressResult.Resolved resolved -> resolved.address();
            case AddressResult.Invalid invalid -> throw new IllegalStateException(String.join("; ",
                    invalid.problems()));
        };
    }

    /**
     * The credentials with every {@code ${NAME}} reference resolved. Validation ({@link #problems}) makes
     * sure every referenced variable is set for a server engine.
     *
     * @param environment where variables are looked up
     * @return the user, password and parameters
     * @throws IllegalStateException when a referenced variable is not set; the message names the variable
     */
    public @NotNull StorageLogin login(@NotNull Environment environment) {
        String user = EnvReferences.require(text(username), environment, "username").value();
        String pass = EnvReferences.require(text(password), environment, "password").value();
        Map<String, String> resolved = new LinkedHashMap<>();
        List<String> secrets = new ArrayList<>();
        parameters().forEach((key, value) -> {
            EnvValue.Resolved parameter = EnvReferences.require(text(value), environment, "parameters." + key);
            resolved.put(key, parameter.value());
            if (parameter.substituted()) {
                secrets.add(parameter.value());
            }
        });
        return new StorageLogin(user, pass, resolved, secrets);
    }

    /**
     * Settings for a MySQL, MariaDB or PostgreSQL server (tests and tools; operators use config.yml).
     *
     * @param type        the engine
     * @param host        the host, optionally {@code host:port}
     * @param port        the port, 0 for the one in {@code host} or the engine's default
     * @param database    the database
     * @param username    the user
     * @param password    the password
     * @param tablePrefix the table prefix
     * @return the settings
     */
    public static @NotNull StorageSettings server(@NotNull StorageType type, @NotNull String host, int port,
            @NotNull String database, @NotNull String username, @NotNull String password,
            @NotNull String tablePrefix) {
        StorageSettings settings = new StorageSettings();
        settings.type = type;
        settings.host = host;
        settings.port = Integer.toString(port);
        settings.database = database;
        settings.username = username;
        settings.password = password;
        settings.tablePrefix = tablePrefix;
        return settings;
    }

    /**
     * SQLite settings for a file with this table prefix and pool configuration (tests and tools).
     *
     * @param file the file path, relative to the plugin folder
     * @return the new settings
     */
    public @NotNull StorageSettings withSqliteFile(@NotNull String file) {
        StorageSettings copy = new StorageSettings();
        copy.type = StorageType.SQLITE;
        copy.sqliteFile = file;
        copy.tablePrefix = tablePrefix;
        copy.poolSize = poolSize;
        copy.connectionTimeoutMillis = connectionTimeoutMillis;
        return copy;
    }

    /**
     * Validation problems. A server engine needs every variable its host, port, user, password and
     * parameters reference; a problem names the variable, never a value.
     *
     * @param path        the section path for messages
     * @param environment where variables are looked up
     * @return one message per problem
     */
    public @NotNull List<String> problems(@NotNull String path, @NotNull Environment environment) {
        List<String> problems = new ArrayList<>();
        if (!PREFIX.matcher(tablePrefix).matches()) {
            problems.add(path + ".table-prefix must be up to 24 of a-z, 0-9 and _: '" + tablePrefix + "'");
        }
        if (poolSize < 2 || poolSize > 64) {
            problems.add(path + ".pool-size must be between 2 and 64");
        }
        if (type == StorageType.SQLITE && sqliteFile.isBlank()) {
            problems.add(path + ".sqlite-file must not be blank");
        }
        if (type != StorageType.SQLITE && database.isBlank()) {
            problems.add(path + ".database must be set for " + type);
        }
        if (connectionTimeoutMillis < 250) {
            problems.add(path + ".connection-timeout-millis must be at least 250");
        }
        if (type != StorageType.SQLITE) {
            if (resolveAddress(path, environment) instanceof AddressResult.Invalid invalid) {
                problems.addAll(invalid.problems());
            }
            unset(problems, path + ".username", username, environment);
            unset(problems, path + ".password", password, environment);
            parameters().forEach((key, value) -> unset(problems, path + ".parameters." + key, value, environment));
        }
        return problems;
    }

    /**
     * Resolves {@code host} and {@code port} and splits a port off the host: {@code name:port},
     * {@code [IPv6]:port}; an address with more than one colon and no brackets must be an IPv6 address alone.
     * An empty port (a variable set to nothing) is 0.
     *
     * @param path the section path for messages, empty for none
     */
    private @NotNull AddressResult resolveAddress(@NotNull String path, @NotNull Environment environment) {
        String hostKey = key(path, "host");
        String portKey = key(path, "port");
        List<String> problems = new ArrayList<>();
        unset(problems, hostKey, host, environment);
        unset(problems, portKey, port, environment);
        if (!problems.isEmpty()) {
            return new AddressResult.Invalid(problems);
        }
        String name = EnvReferences.require(text(host), environment, hostKey).value().strip();
        String portText = EnvReferences.require(text(port), environment, portKey).value().strip();
        String hostPort = null;
        String malformed = hostKey + " must be <host>, <host>:<port> or [<IPv6 address>]:<port>";
        if (name.startsWith("[")) {
            int close = name.indexOf(']');
            String rest = close < 0 ? "" : name.substring(close + 1);
            if (close < 0 || !(rest.isEmpty() || rest.startsWith(":"))) {
                return new AddressResult.Invalid(List.of(malformed));
            }
            hostPort = rest.isEmpty() ? null : rest.substring(1);
            name = name.substring(1, close);
        } else if (name.indexOf(':') >= 0 && name.indexOf(':') == name.lastIndexOf(':')) {
            hostPort = name.substring(name.indexOf(':') + 1);
            name = name.substring(0, name.indexOf(':'));
        } else if (name.indexOf(':') >= 0 && !BARE_IPV6.matcher(name).matches()) {
            return new AddressResult.Invalid(List.of(malformed));
        }
        if (name.isBlank()) {
            problems.add(hostKey + " must be set for " + type);
        }
        int fromHost = hostPort == null ? 0 : portNumber(hostPort);
        if (fromHost < 1) {
            fromHost = 0;
            if (hostPort != null) {
                problems.add(hostKey + ": the port after the ':' must be a number from 1 to " + MAX_PORT);
            }
        }
        int configured = portText.isEmpty() ? 0 : portNumber(portText);
        if (configured < 0) {
            problems.add(portKey + " must be a number from 0 to " + MAX_PORT + " (0 for the default)");
        } else if (fromHost > 0 && configured > 0 && fromHost != configured) {
            problems.add(hostKey + " gives port " + fromHost + " and " + portKey + " gives " + configured
                    + "; give the port once");
        }
        if (!problems.isEmpty()) {
            return new AddressResult.Invalid(problems);
        }
        int effective = fromHost > 0 ? fromHost : configured > 0 ? configured : type.defaultPort();
        return new AddressResult.Resolved(new StorageAddress(name, effective));
    }

    /** A port from 0 to 65535, or -1 when the text is not one. */
    private static int portNumber(@NotNull String text) {
        if (!PORT.matcher(text).matches()) {
            return -1;
        }
        int value = Integer.parseInt(text);
        return value <= MAX_PORT ? value : -1;
    }

    private static @NotNull String key(@NotNull String path, @NotNull String name) {
        return path.isEmpty() ? name : path + "." + name;
    }

    /** {@link #resolveAddress}: the address, or every reason it has none. */
    private sealed interface AddressResult {

        /** @param address the address */
        record Resolved(@NotNull StorageAddress address) implements AddressResult {
        }

        /** @param problems one message per problem */
        record Invalid(@NotNull List<String> problems) implements AddressResult {
        }
    }

    /**
     * Whether the operator set an extra driver parameter. Its value is not looked at.
     *
     * @param name the parameter, in any case
     * @return {@code true} when it is among them
     */
    public boolean setsParameter(@NotNull String name) {
        return parameters().keySet().stream().anyMatch(name::equalsIgnoreCase);
    }

    private @NotNull Map<String, String> parameters() {
        return Objects.requireNonNullElse(parameters, Map.of());
    }

    private static void unset(@NotNull List<String> problems, @NotNull String key, @Nullable String value,
            @NotNull Environment environment) {
        EnvReferences.unset(text(value), environment)
                .forEach(variable -> problems.add(EnvReferences.unsetMessage(key, variable)));
    }

    /**
     * The query that tells the size and the free bytes of the database host's disk.
     *
     * @return the query, blank when the database is asked itself
     */
    public @NotNull String diskQuery() {
        return text(diskQuery).strip();
    }

    /** An empty YAML value reads as {@code null}; it means no text. */
    private static @NotNull String text(@Nullable String value) {
        return Objects.requireNonNullElse(value, "");
    }
}
