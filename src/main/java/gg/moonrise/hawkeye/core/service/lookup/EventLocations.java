package gg.moonrise.hawkeye.core.service.lookup;

import gg.moonrise.hawkeye.config.file.NetworkSettings;
import gg.moonrise.hawkeye.config.file.ZoneSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/** Resolves a destination without I/O using the registration already read when the event was decoded. */
@SpringComponent
@RequiredArgsConstructor
public final class EventLocations {

    private static final Pattern CORE_PROTECT = Pattern.compile(".+-coreprotect(-[0-9]+)?");

    private final @NotNull StorageManager storage;
    private final @NotNull HawkeyeConfigProvider configProvider;

    public @NotNull EventDestination destination(@NotNull StoredEvent event) {
        NetworkSettings network = configProvider.get().network();
        for (Shard shard : storage.shards()) {
            Optional<ServerNode> found = shard.dictionaries().cachedServer(EventIds.node(event.id()))
                    .filter(node -> node.name().equals(event.server()));
            if (found.isEmpty()) {
                continue;
            }
            ServerNode node = found.get();
            if (node.imported() && !CORE_PROTECT.matcher(node.name()).matches()) {
                return new EventDestination(node.name(), false);
            }
            if (network.zoned(node.scope())) {
                return network.zones().stream().filter(zone -> zone.scope().equals(node.scope()))
                        .filter(zone -> zone.contains(event.world(), event.x(), event.z()))
                        .map(zone -> new EventDestination(zone.server(), true)).findFirst()
                        .orElseGet(() -> new EventDestination(node.scope(), false));
            }
            if (!node.imported()) {
                return EventDestination.recorder(event);
            }
            // CoreProtect stores no server per row. A shared namespace alone cannot name a zone.
            return new EventDestination(node.scope(), shard.dictionaries().singleOwner(node.scope()));
        }
        return new EventDestination(event.server(), false);
    }
}
