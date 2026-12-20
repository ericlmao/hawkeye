package gg.moonrise.hawkeye.core.service.capture.container;

import gg.moonrise.hawkeye.core.service.capture.DeferredPayload;
import gg.moonrise.hawkeye.entity.payload.Payload;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Everything a player carries, for an inventory snapshot: copies of the slots of
 * {@code PlayerInventory#getContents()} (0 to 35 storage, 36 to 39 armour, 40 the off hand) and of the stack on
 * the cursor as {@link Payload.Snapshot#CURSOR}. Reads the live inventory, so call it on the player's own thread;
 * the writer serializes the copies ({@link DeferredPayload#snapshot}) and leaves out a slot it cannot serialize,
 * taking its items off the amount, so one broken item never loses the rest of the snapshot.
 *
 * @param slots  copies of the non-empty slots, by index
 * @param amount the number of items in them
 */
public record PlayerContents(@NotNull List<DeferredPayload.ItemSlot> slots, int amount) {

    /**
     * Copies the slot list.
     *
     * @param slots  the non-empty slots
     * @param amount the number of items in them
     */
    public PlayerContents {
        slots = List.copyOf(slots);
    }

    /**
     * What a player carries now.
     *
     * @param player the player
     * @return the slots and their item count
     */
    public static @NotNull PlayerContents of(@NotNull Player player) {
        return of(player.getInventory().getContents(), player.getItemOnCursor());
    }

    /**
     * Copies of the non-empty slots of an inventory's contents and a cursor stack.
     *
     * @param contents the inventory's contents, by slot index
     * @param cursor   the stack on the cursor, or {@code null}
     * @return the slots and their item count
     */
    public static @NotNull PlayerContents of(@Nullable ItemStack @NotNull [] contents, @Nullable ItemStack cursor) {
        List<DeferredPayload.ItemSlot> slots = new ArrayList<>();
        int amount = 0;
        for (int index = 0; index < contents.length; index++) {
            amount += add(slots, index, contents[index]);
        }
        amount += add(slots, Payload.Snapshot.CURSOR, cursor);
        return new PlayerContents(slots, amount);
    }

    private static int add(@NotNull List<DeferredPayload.ItemSlot> slots, int index, @Nullable ItemStack item) {
        if (item == null || item.isEmpty()) {
            return 0;
        }
        slots.add(DeferredPayload.ItemSlot.copy(index, item));
        return item.getAmount();
    }
}
