package gg.moonrise.hawkeye.core.service.capture.container;

import java.util.function.IntPredicate;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;

/**
 * How much of an item an inventory can still take, for events that fire before the server moves the
 * item and may move only part of it, or none (a hopper picking up a ground item).
 */
public final class InventorySpace {

    /** A player inventory's storage slots (hotbar and main), the ones {@code getStorageContents} returns. */
    private static final int STORAGE_SLOTS = 36;

    private InventorySpace() {
    }

    /**
     * How many of an item fit: empty slots and slots holding a similar item that is not yet a full
     * stack, counted up to the item's amount.
     *
     * @param inventory the inventory
     * @param item      the item
     * @return how many of it fit, from 0 to its amount
     */
    public static int room(@NotNull Inventory inventory, @NotNull ItemStack item) {
        return room(inventory, item, slot -> true);
    }

    /**
     * How many of an item fit into the slots that take it.
     *
     * @param inventory the inventory
     * @param item      the item
     * @param takes     whether a slot takes the item; asked only for slots with room for it
     * @return how many of it fit, from 0 to its amount
     */
    static int room(@NotNull Inventory inventory, @NotNull ItemStack item, @NotNull IntPredicate takes) {
        if (item.isEmpty()) {
            return 0;
        }
        int wanted = item.getAmount();
        int perSlot = Math.max(1, Math.min(item.getMaxStackSize(), inventory.getMaxStackSize()));
        int room = 0;
        // Slot by slot rather than getStorageContents(), which wraps every slot before the first one with room.
        int slots = inventory instanceof PlayerInventory ? STORAGE_SLOTS : inventory.getSize();
        for (int index = 0; index < slots; index++) {
            ItemStack slot = inventory.getItem(index);
            int free = 0;
            if (slot == null || slot.isEmpty()) {
                free = perSlot;
            } else if (slot.isSimilar(item)) {
                free = Math.max(0, perSlot - slot.getAmount());
            }
            if (free > 0 && takes.test(index)) {
                room += free;
            }
            if (room >= wanted) {
                return wanted;
            }
        }
        return room;
    }

    /**
     * How many of an item some slots of an inventory hold.
     *
     * @param inventory the inventory
     * @param item      the item
     * @param counts    whether a slot counts; asked only for slots that hold the item
     * @return the sum over all stacks of it
     */
    static int held(@NotNull Inventory inventory, @NotNull ItemStack item, @NotNull IntPredicate counts) {
        int held = 0;
        for (int index = 0; index < inventory.getSize(); index++) {
            ItemStack slot = inventory.getItem(index);
            if (slot != null && slot.isSimilar(item) && counts.test(index)) {
                held += slot.getAmount();
            }
        }
        return held;
    }
}
