package gg.moonrise.hawkeye.core.service.query;

import gg.moonrise.hawkeye.config.file.NetworkSettings;
import gg.moonrise.hawkeye.config.file.ZoneSettings;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;

/** Intersect before counting or planning so another zone's rows are never applied or flagged. */
public final class ZoneQueries {

    private ZoneQueries() {
    }

    /** Stable across YAML row order. The length prefix keeps world names with punctuation distinct. */
    public static @NotNull String ownership(@NotNull NetworkSettings network, @NotNull String scope) {
        return network.zones().stream().filter(zone -> zone.scope().equals(scope))
                .map(zone -> scope + ":" + zone.server() + ":" + zone.world().length() + ":" + zone.world()
                        + ":" + zone.minX() + ":" + zone.maxX() + ":" + zone.minZ() + ":" + zone.maxZ())
                .sorted().collect(Collectors.joining(","));
    }

    public static @NotNull List<LookupQuery> owned(@NotNull NetworkSettings network, @NotNull String scope,
            @NotNull String server, @NotNull LookupQuery query) {
        if (!network.zoned(scope)) {
            return List.of(query);
        }
        return network.zones().stream()
                .filter(zone -> zone.scope().equals(scope) && zone.server().equals(server))
                .flatMap(zone -> intersect(zone, query.area()).stream())
                .map(query::withArea)
                .toList();
    }

    private static @NotNull Optional<Area> intersect(@NotNull ZoneSettings zone, @NotNull Area area) {
        Area.Box bounds = new Area.Box(zone.world(), zone.minX(), BlockPositions.MIN_Y, zone.minZ(),
                zone.maxX(), BlockPositions.MAX_Y, zone.maxZ());
        return switch (area) {
            case Area.Everywhere everywhere -> Optional.of(bounds);
            case Area.World world -> zone.world().equals(world.world()) ? Optional.of(bounds) : Optional.empty();
            case Area.Worlds worlds -> worlds.worlds().contains(zone.world()) ? Optional.of(bounds) : Optional.empty();
            case Area.Block block -> zone.contains(block.world(), block.x(), block.z())
                    ? Optional.of(block) : Optional.empty();
            // Only the inspector asks for one, and it reads this server without zones.
            case Area.DoubleChest chest -> {
                Optional<Area> first = intersect(zone, chest.first());
                Optional<Area> second = intersect(zone, chest.second());
                yield first.isPresent() && second.isPresent() ? Optional.of(chest) : first.or(() -> second);
            }
            case Area.Box box -> {
                int minX = Math.max(box.minX(), zone.minX());
                int minZ = Math.max(box.minZ(), zone.minZ());
                int maxX = Math.min(box.maxX(), zone.maxX());
                int maxZ = Math.min(box.maxZ(), zone.maxZ());
                yield box.world().equals(zone.world()) && minX <= maxX && minZ <= maxZ
                        ? Optional.of(new Area.Box(zone.world(), minX, box.minY(), minZ, maxX, box.maxY(), maxZ))
                        : Optional.empty();
            }
        };
    }
}
