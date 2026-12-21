package gg.moonrise.hawkeye.core.service.query;

import gg.moonrise.hawkeye.config.file.NetworkSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * Which shards, and which of their worlds, a server scope reads. This server reads its own world
 * scope in the home shard; named servers are looked up in every shard's registry (cached briefly, so
 * a server that registers is found within {@link #CACHE_MILLIS}); the network reads every world of
 * every shard. Blocking: call on a query thread.
 */
@SpringComponent
@RequiredArgsConstructor
public final class QueryTargets {

    /** How long a shard's server list is reused. */
    public static final long CACHE_MILLIS = 30_000;

    private final @NotNull StorageManager storage;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull EventStore store;
    private final @NotNull Clock clock;
    private final Map<String, CachedServers> servers = new ConcurrentHashMap<>();

    /**
     * The shards to read and their world filters.
     *
     * @param scope the server scope
     * @return one target per shard that can hold matching events, home first
     */
    public @NotNull List<Shard> shards(@NotNull ServerScope scope) {
        return scope instanceof ServerScope.Local ? List.of(storage.home()) : storage.shards();
    }

    /** Resolve names within the shard read so a broken registry becomes a warning for that shard alone. */
    public @NotNull List<Target> targets(@NotNull Shard shard, @NotNull LookupQuery query) throws SQLException {
        return switch (query.servers()) {
            case ServerScope.Local local -> List.of(new Target(query,
                    new ShardScope.Scopes(Set.of(storage.worldScope()))));
            case ServerScope.Network network -> List.of(new Target(query, new ShardScope.All()));
            case ServerScope.Named named -> named(shard, query, named.names());
        };
    }

    /**
     * Every registered server of a shard (cached).
     *
     * @param shard the shard
     * @return the servers
     * @throws SQLException when the registry cannot be read
     */
    public @NotNull List<ServerNode> servers(@NotNull Shard shard) throws SQLException {
        long now = clock.millis();
        CachedServers cached = servers.get(shard.name());
        if (cached != null && now - cached.readAt() < CACHE_MILLIS) {
            return cached.servers();
        }
        return refresh(shard);
    }

    /** Jobs and recovery by recorder must see all registrations, including recently created import nodes. */
    public @NotNull List<ServerNode> refresh(@NotNull Shard shard) throws SQLException {
        long now = clock.millis();
        List<ServerNode> fresh = store.servers(shard);
        servers.put(shard.name(), new CachedServers(fresh, now));
        return fresh;
    }

    private @NotNull List<Target> named(@NotNull Shard shard, @NotNull LookupQuery query,
            @NotNull Set<String> names) throws SQLException {
        NetworkSettings network = configProvider.get().network();
        List<ServerNode> selected = servers(shard).stream().filter(node -> names.contains(node.name())).toList();
        Set<String> whole = new HashSet<>();
        for (ServerNode node : selected) {
            // The give command addresses an import by recorder and id, even after a zone moves.
            // Named lookups here are for the logical servers of the scope.
            if (node.imported() || !network.zoned(node.scope())) {
                whole.add(node.scope());
            }
        }
        List<Target> targets = new ArrayList<>();
        if (!whole.isEmpty()) {
            targets.add(new Target(query, new ShardScope.Scopes(whole)));
        }
        for (ServerNode node : selected) {
            if (!whole.contains(node.scope())) {
                ShardScope scope = new ShardScope.Scopes(Set.of(node.scope()));
                ZoneQueries.owned(network, node.scope(), node.name(), query)
                        .forEach(part -> targets.add(new Target(part, scope)));
            }
        }
        return targets;
    }

    /**
     * One disjoint part of a shard read.
     *
     * @param query the requested filters clipped to the selected ownership area
     * @param scope which of its worlds
     */
    public record Target(@NotNull LookupQuery query, @NotNull ShardScope scope) {
    }

    private record CachedServers(@NotNull List<ServerNode> servers, long readAt) {
    }
}
