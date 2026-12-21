package gg.moonrise.hawkeye.config.file;

import de.exlll.configlib.Configuration;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.NotNull;

/** One inclusive rectangle of a world operated by a single server. Omitted edges are unbounded. */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode
@ToString
@Configuration
public final class ZoneSettings {

    private String scope = "";
    private String server = "";
    private String world = "";
    private int minX = BlockPositions.MIN_HORIZONTAL;
    private int maxX = BlockPositions.MAX_HORIZONTAL;
    private int minZ = BlockPositions.MIN_HORIZONTAL;
    private int maxZ = BlockPositions.MAX_HORIZONTAL;

    public boolean contains(@NotNull String name, int x, int z) {
        return world.equals(name) && minX <= x && x <= maxX && minZ <= z && z <= maxZ;
    }

    public boolean overlaps(@NotNull ZoneSettings other) {
        return scope.equals(other.scope) && world.equals(other.world)
                && minX <= other.maxX && maxX >= other.minX && minZ <= other.maxZ && maxZ >= other.minZ;
    }

    public boolean valid() {
        return ServerSettings.NAME.matcher(scope).matches() && ServerSettings.NAME.matcher(server).matches()
                && !world.isBlank() && minX <= maxX && minZ <= maxZ
                && BlockPositions.contains(minX, 0, minZ) && BlockPositions.contains(maxX, 0, maxZ);
    }
}
