package gg.moonrise.hawkeye.config.file;

import org.jetbrains.annotations.NotNull;

/**
 * Where a database server listens, with every {@code ${NAME}} reference of {@code host} and {@code port}
 * resolved ({@link StorageSettings#address}).
 *
 * @param host the host name or address, an IPv6 address without brackets
 * @param port the port, the engine's default when neither {@code host} nor {@code port} named one
 */
public record StorageAddress(@NotNull String host, int port) {

    /**
     * The {@code host:port} part of a JDBC URL; an IPv6 address is put in brackets.
     *
     * @return e.g. {@code db.example.com:3306} or {@code [::1]:5432}
     */
    public @NotNull String authority() {
        return (host.indexOf(':') >= 0 ? "[" + host + "]" : host) + ":" + port;
    }
}
