package gg.moonrise.hawkeye.core.service.capture.container;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.ChestBoat;
import org.bukkit.entity.ChestedHorse;
import org.bukkit.entity.Entity;
import org.bukkit.entity.minecart.HopperMinecart;
import org.bukkit.entity.minecart.StorageMinecart;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Where a container transaction is recorded: the block of a container, the left half of a double
 * chest, or the block an entity that carries a container stands in (minecarts with a chest or hopper,
 * chest boats and rafts, donkeys, mules and llamas). Other entities with an inventory (players,
 * villagers, horses without a chest slot) and virtual inventories are not recorded.
 */
public final class ContainerLocations {

    /**
     * Inventory types of the block containers a hopper or dropper reaches whose block state is a {@link Container}:
     * their inventory knows its block, so the holder (on Paper a new block state, after two chunk lookups) is never
     * needed. Decorated pots, chiseled bookshelves and jukeboxes take items from hoppers too, but their states are
     * not containers and they are not recorded, so they are left to {@link #of(InventoryHolder)}.
     */
    private static final Set<InventoryType> BLOCK_CONTAINERS = EnumSet.of(InventoryType.CHEST, InventoryType.BARREL,
            InventoryType.SHULKER_BOX, InventoryType.HOPPER, InventoryType.DISPENSER, InventoryType.DROPPER,
            InventoryType.FURNACE, InventoryType.BLAST_FURNACE, InventoryType.SMOKER, InventoryType.BREWING,
            InventoryType.CRAFTER);

    private ContainerLocations() {
    }

    /**
     * The block location of an inventory. A block container's inventory and a double chest's left half give it
     * directly; anything else (a minecart, a chest boat, a chested horse) through its holder, read without a
     * snapshot.
     *
     * @param inventory the inventory
     * @return the container block, or empty when the inventory belongs to no container
     */
    public static @NotNull Optional<Location> of(@NotNull Inventory inventory) {
        Location direct = inventory instanceof DoubleChestInventory chest ? chest.getLeftSide().getLocation()
                : BLOCK_CONTAINERS.contains(inventory.getType()) ? inventory.getLocation() : null;
        // A block's inventory sits at whole coordinates; an entity's (a hopper minecart) goes through its holder.
        if (direct != null && direct.getWorld() != null && whole(direct)) {
            return Optional.of(direct);
        }
        return of(inventory.getHolder(false));
    }

    /**
     * The block location of an inventory holder.
     *
     * @param holder the holder, or {@code null}
     * @return the container block, or empty when the holder is not a container
     */
    public static @NotNull Optional<Location> of(@Nullable InventoryHolder holder) {
        return switch (holder) {
            case DoubleChest chest -> Optional.of(chest.getLeftSide(false) instanceof BlockState left
                    ? left.getLocation() : chest.getLocation().toBlockLocation());
            case Container container -> Optional.of(container.getLocation());
            case Entity entity when carriesContainer(entity) -> Optional.of(entity.getLocation().toBlockLocation());
            case null, default -> Optional.empty();
        };
    }

    private static boolean whole(@NotNull Location location) {
        return location.getX() == location.getBlockX() && location.getY() == location.getBlockY()
                && location.getZ() == location.getBlockZ();
    }

    /**
     * Whether an entity carries a container whose transactions are recorded at its block.
     *
     * @param entity the entity
     * @return {@code true} for minecarts with a chest or hopper, chest boats and rafts, and chested horses
     */
    public static boolean carriesContainer(@NotNull Entity entity) {
        return entity instanceof StorageMinecart || entity instanceof HopperMinecart || entity instanceof ChestBoat
                || entity instanceof ChestedHorse;
    }
}
