package gg.moonrise.hawkeye.core.service.rollback.apply;

import gg.moonrise.hawkeye.core.service.rollback.plan.ContainerSwap;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * Items that are in no inventory: what was taken out of a container that is replaced, or what one held that is gone.
 * By slot; items that were in none have keys no inventory has.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class LooseItems {

    /** The first key of items that were in no slot. */
    private static final int NO_SLOT = 1 << 16;

    private final @NotNull TreeMap<Integer, ItemStack> items;

    /**
     * Items by slot.
     *
     * @param items the items, not empty ones
     * @return the same items
     */
    static @NotNull LooseItems of(@NotNull Map<Integer, ItemStack> items) {
        return new LooseItems(new TreeMap<>(items));
    }

    /**
     * What a container that is gone held, with what moved in it reversed. Its contents are all there is to take from:
     * a deposit they do not hold any more was taken by someone, so its event is done, and an undo leaves it out.
     *
     * @param block    where it stood
     * @param returned its recorded contents
     * @param limits   notes the events an undo leaves out
     * @return the slots to put back
     */
    static @NotNull List<Payload.Slot> reversed(@NotNull Block block, ContainerSwap.@NotNull Returned returned,
            @NotNull UndoLimits limits) {
        if (returned.changes().isEmpty()) {
            return returned.slots();
        }
        LooseItems items = new LooseItems(new TreeMap<>());
        returned.slots().forEach(slot -> {
            ItemStack item = BlockInventories.item(block, slot);
            // An undo gets the contents of several containers in one list, so two can have been in the same slot.
            if (!item.isEmpty() && items.items.putIfAbsent(slot.index(), item) != null) {
                items.add(item, item.getAmount());
            }
        });
        for (PlannedChange.AdjustItems change : returned.changes()) {
            Optional<ItemStack> kind = BlockInventories.item(change);
            if (kind.isEmpty()) {
                continue;
            }
            ItemSelection selection = ItemSelection.of(change.changes(), items.count(kind.get()), Integer.MAX_VALUE);
            if (selection.delta() < 0) {
                items.take(kind.get(), -selection.delta());
            } else {
                items.add(kind.get(), selection.delta());
            }
            limits.skip(selection.left().stream().map(PlannedChange.ItemEvent::event).toList());
        }
        return items.slots();
    }

    /**
     * Adds items that were in no slot.
     *
     * @param kind   the kind of item
     * @param amount how many
     */
    void add(@NotNull ItemStack kind, int amount) {
        int stack = Math.max(1, kind.getMaxStackSize());
        for (int left = amount; left > 0; left -= stack) {
            int key = items.isEmpty() ? NO_SLOT : Math.max(NO_SLOT, items.lastKey() + 1);
            items.put(key, kind.asQuantity(Math.min(stack, left)));
        }
    }

    /**
     * Takes items away.
     *
     * @param kind   the kind of item
     * @param amount how many
     * @return how many of them were there
     */
    int take(@NotNull ItemStack kind, int amount) {
        int left = amount;
        Iterator<ItemStack> held = items.values().iterator();
        while (left > 0 && held.hasNext()) {
            ItemStack item = held.next();
            if (!item.isSimilar(kind)) {
                continue;
            }
            int taken = Math.min(left, item.getAmount());
            left -= taken;
            if (taken == item.getAmount()) {
                held.remove();
            } else {
                item.setAmount(item.getAmount() - taken);
            }
        }
        return amount - left;
    }

    private int count(@NotNull ItemStack kind) {
        return items.values().stream().filter(kind::isSimilar).mapToInt(ItemStack::getAmount).sum();
    }

    /**
     * The items.
     *
     * @return them by slot
     */
    @NotNull Map<Integer, ItemStack> bySlot() {
        return items;
    }

    /**
     * The items as recorded contents.
     *
     * @return the slots
     */
    @NotNull List<Payload.Slot> slots() {
        return items.entrySet().stream()
                .map(item -> new Payload.Slot(item.getKey(), ItemBytes.serialize(item.getValue()))).toList();
    }
}
