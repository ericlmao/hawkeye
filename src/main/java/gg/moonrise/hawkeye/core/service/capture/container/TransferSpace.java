package gg.moonrise.hawkeye.core.service.capture.container;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Crafter;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * How much of an item a hopper, dropper or crafter can put into a container: {@link InventorySpace} with the rules
 * some blocks have about which slot takes what from which side. The server raises the move event before it asks
 * those rules, and a hopper that is refused tries again for as long as it holds the item.
 *
 * <p>The rules are the server's from 1.21.1 to 26.4.1. The API does not tell what a brewing stand takes as an
 * ingredient, nor what a potion mix or a datapack adds to its bottles and fuel, so {@link #possibleRoom} names what
 * only the stand can answer. An item only its own component makes compostable counts as refused. When an end has no
 * block, every side is allowed.
 */
public final class TransferSpace {

    private static final int FURNACE_INPUT = 0;
    private static final int FURNACE_FUEL = 1;
    private static final int BREWING_INGREDIENT = 3;
    private static final int BREWING_FUEL = 4;

    private TransferSpace() {
    }

    /**
     * How many of an item the destination takes from the block that moves it.
     *
     * @param initiator   the inventory of the block or minecart that moves the item
     * @param destination the inventory it moves to
     * @param item        the item
     * @return how many of it fit where the destination allows them, from 0 to its amount
     */
    public static int room(@NotNull Inventory initiator, @NotNull Inventory destination, @NotNull ItemStack item) {
        Material type = item.getType();
        return switch (destination.getType()) {
            case FURNACE, BLAST_FURNACE, SMOKER -> {
                BlockFace side = side(initiator, destination);
                yield InventorySpace.room(destination, item, slot -> furnaceTakes(destination, side, slot, item));
            }
            case BREWING -> {
                BlockFace side = side(initiator, destination);
                yield InventorySpace.room(destination, item, slot -> brewingTakes(destination, side, slot, type));
            }
            case CRAFTER -> destination.getHolder(false) instanceof Crafter crafter
                    ? InventorySpace.room(destination, item, slot -> !crafter.isSlotDisabled(slot))
                    : InventorySpace.room(destination, item);
            case SHULKER_BOX -> roomIf(!Tag.SHULKER_BOXES.isTagged(type), destination, item);
            case CHISELED_BOOKSHELF -> roomIf(Tag.ITEMS_BOOKSHELF_BOOKS.isTagged(type), destination, item);
            case JUKEBOX -> roomIf(type.isRecord() || item.hasItemMeta() && item.getItemMeta().hasJukeboxPlayable(),
                    destination, item);
            case COMPOSTER -> {
                BlockFace side = side(initiator, destination);
                yield roomIf((side == BlockFace.UP || side == BlockFace.SELF) && type.isCompostable(), destination,
                        item);
            }
            default -> InventorySpace.room(destination, item);
        };
    }

    /**
     * How many of an item a brewing stand takes if it knows the item, for one that {@link #room} counts as refused.
     * Only the stand's contents after the move tell.
     *
     * @param initiator   the inventory of the block that moves the item
     * @param destination the inventory it moves to
     * @param item        the item
     * @return how many of it could fit, 0 for every other destination
     */
    public static int possibleRoom(@NotNull Inventory initiator, @NotNull Inventory destination,
            @NotNull ItemStack item) {
        if (destination.getType() != InventoryType.BREWING) {
            return 0;
        }
        BlockFace side = side(initiator, destination);
        return InventorySpace.room(destination, item, slot -> brewingReaches(side, slot)
                && (slot == BREWING_INGREDIENT || slot == BREWING_FUEL || isFree(destination, slot)));
    }

    /**
     * How many of an item a brewing stand holds in the slots the initiator reaches. What another hopper puts in from
     * another side is not counted.
     *
     * @param initiator the inventory of the block that moves the item
     * @param stand     the brewing stand's inventory
     * @param item      the item
     * @return the sum over those slots
     */
    public static int heldInReach(@NotNull Inventory initiator, @NotNull Inventory stand, @NotNull ItemStack item) {
        BlockFace side = side(initiator, stand);
        return InventorySpace.held(stand, item, slot -> brewingReaches(side, slot));
    }

    private static int roomIf(boolean taken, @NotNull Inventory destination, @NotNull ItemStack item) {
        return taken ? InventorySpace.room(destination, item) : 0;
    }

    /** From above the input, from the sides the fuel, from below the fuel too; nothing goes into the result. */
    private static boolean furnaceTakes(@NotNull Inventory furnace, @NotNull BlockFace side, int slot,
            @NotNull ItemStack item) {
        return switch (slot) {
            case FURNACE_INPUT -> side == BlockFace.UP || side == BlockFace.SELF;
            case FURNACE_FUEL -> side != BlockFace.UP && (isFuel(furnace, item)
                    // An empty bucket waits there for the water of a wet sponge.
                    || item.getType() == Material.BUCKET && isFree(furnace, slot));
            default -> false;
        };
    }

    private static boolean isFuel(@NotNull Inventory furnace, @NotNull ItemStack item) {
        return furnace instanceof FurnaceInventory cooking ? cooking.isFuel(item) : item.getType().isFuel();
    }

    /**
     * What a stand takes for certain: known bottles and fuel, and more of the ingredient or fuel it already took. The
     * bottle or bucket that a used up ingredient or fuel leaves in its slot was not taken.
     */
    private static boolean brewingTakes(@NotNull Inventory stand, @NotNull BlockFace side, int slot,
            @NotNull Material type) {
        if (!brewingReaches(side, slot)) {
            return false;
        }
        boolean more = !isFree(stand, slot) && type != Material.GLASS_BOTTLE && type != Material.BUCKET;
        return switch (slot) {
            case BREWING_INGREDIENT -> more;
            case BREWING_FUEL -> more || type == Material.BLAZE_POWDER;
            default -> isBottle(type) && isFree(stand, slot);
        };
    }

    /** From above the ingredient, from the sides bottles and fuel, from below bottles and the ingredient. */
    private static boolean brewingReaches(@NotNull BlockFace side, int slot) {
        return switch (slot) {
            case BREWING_INGREDIENT -> side == BlockFace.UP || side == BlockFace.DOWN || side == BlockFace.SELF;
            case BREWING_FUEL -> side != BlockFace.UP && side != BlockFace.DOWN;
            default -> side != BlockFace.UP;
        };
    }

    private static boolean isBottle(@NotNull Material type) {
        return switch (type) {
            case POTION, SPLASH_POTION, LINGERING_POTION, GLASS_BOTTLE -> true;
            default -> false;
        };
    }

    private static boolean isFree(@NotNull Inventory inventory, int slot) {
        ItemStack held = inventory.getItem(slot);
        return held == null || held.isEmpty();
    }

    /**
     * The side of the destination the item comes in at.
     *
     * @return up, down, {@link BlockFace#NORTH} for any of the four sides, which no block tells apart, or
     *         {@link BlockFace#SELF} when it is unknown
     */
    private static @NotNull BlockFace side(@NotNull Inventory initiator, @NotNull Inventory destination) {
        Location from = initiator.getLocation();
        Location to = destination.getLocation();
        if (from == null || to == null) {
            return BlockFace.SELF;
        }
        int above = from.getBlockY() - to.getBlockY();
        if (above == 0) {
            return BlockFace.NORTH;
        }
        return above > 0 ? BlockFace.UP : BlockFace.DOWN;
    }
}
