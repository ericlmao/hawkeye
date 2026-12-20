package gg.moonrise.hawkeye.core.service.capture.block;

import gg.moonrise.hawkeye.core.service.capture.DeferredPayload;
import gg.moonrise.hawkeye.core.service.capture.text.SignText;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignSides;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Sign;
import org.bukkit.inventory.BlockInventoryHolder;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * Reads what a block holds beyond its state, for a rollback of its removal to put back: the items of
 * a container (only this block's half of a double chest) or the text of a sign. Given a block, it reads
 * the live block entity without copying it, so call it on the block's own thread before the block is
 * removed; a state snapshot taken before the removal can be read afterwards.
 */
public final class BlockContents {

    private BlockContents() {
    }

    /**
     * The contents of a block about to be removed.
     *
     * @param block the block, still in the world
     * @return an inventory or sign payload, or empty for a block without contents
     */
    public static @NotNull Optional<DeferredPayload> of(@NotNull Block block) {
        return of(block.getState(false));
    }

    /**
     * Whether blocks of a material can hold contents at all: their state is a sign or an inventory holder.
     * Answered from a detached default state ({@code BlockData#createBlockState}), whose type depends only on
     * the material, the same way the server picks the type of a placed block's state.
     *
     * @param material a block material
     * @return {@code false} only when no block of the material holds items or sign text; {@code true} when
     *         unsure
     */
    public static boolean canHoldContents(@NotNull Material material) {
        try {
            BlockState state = material.createBlockData().createBlockState();
            return state instanceof Sign || state instanceof BlockInventoryHolder;
        } catch (RuntimeException e) {
            // Read every block of it, as if it might hold something.
            return true;
        }
    }

    /**
     * The contents a block state holds: the live state of a block about to be removed, or a snapshot
     * taken before its removal.
     *
     * @param state the block's state before the removal
     * @return an inventory or sign payload, or empty for a block without contents
     */
    public static @NotNull Optional<DeferredPayload> of(@NotNull BlockState state) {
        return switch (state) {
            case Sign sign -> brokenSign(SignText.sides(sign));
            case Chest chest -> inventory(chest.getBlockInventory());
            case BlockInventoryHolder holder -> inventory(holder.getInventory());
            default -> Optional.empty();
        };
    }

    /**
     * Copies of the non-empty slots of an inventory, serialized later by the writer ({@link DeferredPayload}); a
     * slot that cannot be serialized then is left out.
     *
     * @param inventory the inventory
     * @return the slots, or empty when the inventory is empty
     */
    public static @NotNull Optional<DeferredPayload> inventory(@NotNull Inventory inventory) {
        List<DeferredPayload.ItemSlot> slots = new ArrayList<>();
        ItemStack[] contents = inventory.getContents();
        for (int index = 0; index < contents.length; index++) {
            ItemStack item = contents[index];
            if (item != null && !item.isEmpty()) {
                // The server hands out views of the live slots: the block is about to go, so copy them.
                slots.add(DeferredPayload.ItemSlot.copy(index, item));
            }
        }
        return slots.isEmpty() ? Optional.empty() : Optional.of(DeferredPayload.inventory(slots));
    }

    private static @NotNull Optional<DeferredPayload> brokenSign(@NotNull SignSides sides) {
        return sides.isEmpty() ? Optional.empty()
                : Optional.of(DeferredPayload.ready(new Payload.Sign(sides, SignSides.EMPTY)));
    }
}
