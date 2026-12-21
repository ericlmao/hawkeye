package gg.moonrise.hawkeye.core.service.capture.container;

import gg.moonrise.hawkeye.core.service.capture.ItemTypes;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.jetbrains.annotations.NotNull;

/**
 * The type of the container block a container transaction happened at, stored in the event's secondary column so
 * {@code ct:} can tell a chest from a barrel. Only a block with a block entity counts (chests, barrels, hoppers,
 * furnaces, lecterns, shelves ...): a transaction recorded where an entity stands (a chest minecart on a rail, an
 * item frame or armour stand in the air, a chested donkey) has no container block and gets no type. Whether a
 * material has a block entity is asked once per material.
 */
@SpringComponent
@RequiredArgsConstructor
public final class ContainerTypes {

    private final @NotNull ItemTypes itemTypes;
    private final Map<Material, Boolean> holders = new ConcurrentHashMap<>();

    /**
     * The container block type at a location, on the thread that owns it.
     *
     * @param location the transaction's location
     * @return the block's namespaced type ({@code minecraft:chest}), or empty when no container block is there
     */
    public @NotNull Optional<String> at(@NotNull Location location) {
        Block block = location.getBlock();
        Material type = block.getType();
        if (type.isAir()) {
            return Optional.empty();
        }
        boolean holder = holders.computeIfAbsent(type, material -> hasBlockEntity(block));
        return holder ? Optional.of(itemTypes.key(type)) : Optional.empty();
    }

    private static boolean hasBlockEntity(@NotNull Block block) {
        try {
            return block.getState() instanceof TileState;
        } catch (RuntimeException e) {
            // A platform without block states (a test server): no type rather than a wrong one.
            return false;
        }
    }
}
