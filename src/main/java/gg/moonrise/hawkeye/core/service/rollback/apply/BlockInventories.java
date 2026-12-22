package gg.moonrise.hawkeye.core.service.rollback.apply;

import gg.moonrise.hawkeye.core.service.capture.container.InventorySpace;
import gg.moonrise.hawkeye.core.service.capture.container.OpenContainers;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import io.papermc.paper.block.TileStateInventoryHolder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Jukebox;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The items of a block that holds some: every container (chests, barrels, furnaces, hoppers, ...) and the
 * blocks that hold items without being containers, through their inventory (lecterns with their one book
 * slot, chiseled bookshelves, decorated pots, shelves). A jukebox's one record goes through its record
 * API, which keeps the block's has-record state; on Paper applying it starts the disc again. Paper's
 * block states are snapshots whose {@code getInventory()} is the block's live inventory, so inventory
 * changes need no update. Call only on the thread that owns the block.
 */
@Slf4j
final class BlockInventories {

    private BlockInventories() {
    }

    /**
     * Whether blocks with this state hold items.
     *
     * @param state a block's state
     * @return {@code true} when {@link #store} would find something
     */
    static boolean holdsItems(@NotNull BlockState state) {
        return state instanceof TileStateInventoryHolder || state instanceof Jukebox;
    }

    /**
     * The items a block holds, all of them for a double chest.
     *
     * @param block the block
     * @return its items, or empty when the block holds none
     */
    static @NotNull Optional<ItemStore> store(@NotNull Block block) {
        return switch (block.getState()) {
            case Jukebox jukebox -> Optional.of(new RecordSlot(jukebox));
            case TileStateInventoryHolder holder -> Optional.of(new Slots(holder.getInventory()));
            default -> Optional.empty();
        };
    }

    /**
     * An inventory as a store.
     *
     * @param inventory the inventory
     * @return the store
     */
    static @NotNull ItemStore store(@NotNull Inventory inventory) {
        return new Slots(inventory);
    }

    /**
     * Takes everything out of a block, only this block's half of a double chest.
     *
     * @param block the block
     * @return the items by slot
     */
    static @NotNull Map<Integer, ItemStack> empty(@NotNull Block block) {
        Map<Integer, ItemStack> items = new TreeMap<>();
        BlockState state = block.getState();
        if (state instanceof Jukebox jukebox) {
            if (!jukebox.getRecord().isEmpty()) {
                items.put(0, jukebox.getRecord().clone());
                setRecord(jukebox, ItemStack.empty());
            }
        } else if (state instanceof TileStateInventoryHolder holder) {
            Inventory inventory = own(holder);
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                ItemStack item = inventory.getItem(slot);
                if (item != null && !item.isEmpty()) {
                    items.put(slot, item.clone());
                }
            }
            inventory.clear();
        }
        return items;
    }

    /**
     * Puts recorded slots into a block that was just set, and then the items that are to stay there: each into
     * its slot when that is free, else wherever there is room.
     *
     * @param block    the block, set to its new state and empty
     * @param contents the recorded slots
     * @param staying  other items by the slot they were in
     * @return what of {@code staying} did not fit, everything for a block that holds no items
     */
    static @NotNull List<ItemStack> fill(@NotNull Block block, @NotNull List<Payload.Slot> contents,
            @NotNull Map<Integer, ItemStack> staying) {
        BlockState state = block.getState();
        if (state instanceof Jukebox jukebox) {
            Optional<ItemStack> recorded = contents.stream().filter(slot -> slot.index() == 0).findFirst()
                    .map(slot -> item(block, slot)).filter(record -> !record.isEmpty());
            List<ItemStack> rest = new ArrayList<>(staying.values());
            Optional<ItemStack> record = recorded.or(() -> rest.isEmpty() ? Optional.empty()
                    : Optional.of(rest.removeFirst()));
            record.ifPresent(disc -> setRecord(jukebox, disc));
            return rest;
        }
        if (!(state instanceof TileStateInventoryHolder holder)) {
            return List.copyOf(staying.values());
        }
        // One half of a double chest holds its own 27 slots, which is what was recorded.
        Inventory inventory = own(holder);
        for (Payload.Slot slot : contents) {
            if (slot.index() >= 0 && slot.index() < inventory.getSize()) {
                inventory.setItem(slot.index(), item(block, slot));
            }
        }
        List<ItemStack> moved = new ArrayList<>();
        staying.forEach((slot, item) -> {
            if (!put(inventory, slot, item)) {
                moved.add(item);
            }
        });
        return add(inventory, moved);
    }

    /**
     * Puts items into a block wherever there is room.
     *
     * @param block the block
     * @param items the items
     * @return what did not fit, everything for a block that holds no items
     */
    static @NotNull List<ItemStack> add(@NotNull Block block, @NotNull List<ItemStack> items) {
        return block.getState() instanceof TileStateInventoryHolder holder ? add(own(holder), items) : items;
    }

    private static @NotNull List<ItemStack> add(@NotNull Inventory inventory, @NotNull List<ItemStack> items) {
        ItemStore store = new Slots(inventory);
        List<ItemStack> rest = new ArrayList<>();
        for (ItemStack item : items) {
            int left = item.getAmount() - store.move(item, item.getAmount());
            if (left > 0) {
                rest.add(item.asQuantity(left));
            }
        }
        return rest;
    }

    /** Puts an item into its slot, when that is free and takes it: a bookshelf ignores what is no book. */
    private static boolean put(@NotNull Inventory inventory, int slot, @NotNull ItemStack item) {
        if (slot >= inventory.getSize() || !isEmpty(inventory.getItem(slot)) || !takes(inventory, item)) {
            return false;
        }
        inventory.setItem(slot, item);
        return !isEmpty(inventory.getItem(slot));
    }

    private static boolean isEmpty(@Nullable ItemStack item) {
        return item == null || item.isEmpty();
    }

    /** A lectern takes any item into its slot, but only a book can be read there or taken out again. */
    private static boolean takes(@NotNull Inventory inventory, @NotNull ItemStack item) {
        return inventory.getType() != InventoryType.LECTERN || item.getType() == Material.WRITABLE_BOOK
                || item.getType() == Material.WRITTEN_BOOK;
    }

    private static @NotNull Inventory own(@NotNull TileStateInventoryHolder holder) {
        return holder instanceof Chest chest ? chest.getBlockInventory() : holder.getInventory();
    }

    private static void setRecord(@NotNull Jukebox jukebox, @NotNull ItemStack record) {
        jukebox.setRecord(record);
        jukebox.update(true, false);
    }

    /**
     * Reads a recorded slot.
     *
     * @param block where it was, for the log
     * @param slot  the slot
     * @return the item, empty when this server cannot read it
     */
    static @NotNull ItemStack item(@NotNull Block block, @NotNull Payload.Slot slot) {
        try {
            return ItemBytes.deserialize(slot.item());
        } catch (RuntimeException e) {
            log.debug("Could not restore slot {} at {}", slot.index(), block.getLocation(), e);
            return ItemStack.empty();
        }
    }

    /** An inventory. */
    private record Slots(@NotNull Inventory inventory) implements ItemStore {

        @Override
        public int count(@NotNull ItemStack kind) {
            int count = 0;
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                ItemStack item = inventory.getItem(slot);
                if (item != null && item.isSimilar(kind)) {
                    count += item.getAmount();
                }
            }
            return count;
        }

        @Override
        public int room(@NotNull ItemStack kind, int wanted) {
            return wanted <= 0 || !takes(inventory, kind) ? 0
                    : InventorySpace.room(inventory, kind.asQuantity(wanted));
        }

        @Override
        public int move(@NotNull ItemStack kind, int delta) {
            if (delta > 0 && !takes(inventory, kind)) {
                return 0;
            }
            int requested = Math.abs(delta);
            int perStack = Math.max(1, kind.getMaxStackSize());
            List<ItemStack> stacks = new ArrayList<>();
            for (int left = requested; left > 0; left -= perStack) {
                stacks.add(kind.asQuantity(Math.min(perStack, left)));
            }
            ItemStack[] moved = stacks.toArray(ItemStack[]::new);
            // Counted, not taken from what the call returns: a bookshelf ignores an item without saying so.
            int before = count(kind);
            if (delta > 0) {
                inventory.addItem(moved);
            } else {
                inventory.removeItem(moved);
            }
            return Math.abs(count(kind) - before);
        }

        @Override
        public void beforeChange(@NotNull OpenContainers viewers) {
            viewers.beforeChange(inventory);
        }
    }

    /** A jukebox's record. */
    private record RecordSlot(@NotNull Jukebox jukebox) implements ItemStore {

        @Override
        public int count(@NotNull ItemStack kind) {
            return jukebox.getRecord().isSimilar(kind) ? 1 : 0;
        }

        @Override
        public int room(@NotNull ItemStack kind, int wanted) {
            return wanted > 0 && jukebox.getRecord().isEmpty() ? 1 : 0;
        }

        @Override
        public int move(@NotNull ItemStack kind, int delta) {
            if (delta > 0 ? room(kind, delta) == 0 : count(kind) == 0) {
                return 0;
            }
            setRecord(jukebox, delta > 0 ? kind.asOne() : ItemStack.empty());
            return 1;
        }
    }
}
