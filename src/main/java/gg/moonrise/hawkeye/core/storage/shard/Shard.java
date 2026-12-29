package gg.moonrise.hawkeye.core.storage.shard;

import gg.moonrise.hawkeye.core.sql.Database;
import java.time.Duration;
import org.jetbrains.annotations.NotNull;

/**
 * One database of the network: the home shard this server writes to, or a remote shard it reads and
 * sends network jobs through.
 *
 * @param name         {@code home} or the configured shard name
 * @param database     its pool
 * @param dictionaries its dictionary cache
 * @param home         whether this server writes here
 */
public record Shard(@NotNull String name, @NotNull Database database, @NotNull Dictionaries dictionaries,
        boolean home) {

    /**
     * This shard over {@link Database#answeringWithin}.
     *
     * @param limit the longest silence of the database
     * @return the shard, with the same dictionary cache
     */
    public @NotNull Shard answeringWithin(@NotNull Duration limit) {
        return new Shard(name, database.answeringWithin(limit), dictionaries, home);
    }

    /**
     * This shard over {@link Database#housekeeping(Duration)}.
     *
     * @param limit the longest silence of the database
     * @return the shard, with the same dictionary cache
     */
    public @NotNull Shard housekeeping(@NotNull Duration limit) {
        return new Shard(name, database.housekeeping(limit), dictionaries, home);
    }
}
