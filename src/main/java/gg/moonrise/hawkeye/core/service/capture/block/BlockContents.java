package gg.moonrise.hawkeye.core.service.capture.block;

import gg.moonrise.hawkeye.core.service.capture.DeferredPayload;
import gg.moonrise.hawkeye.core.service.capture.text.SignText;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignSides;
import gg.moonrise.hawkeye.entity.payload.SignStyle;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import gg.moonrise.hawkeye.util.serialize.TileItems;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Sign;
import org.bukkit.block.TileState;
import org.bukkit.inventory.BlockInventoryHolder;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reads what a block holds beyond its state, for a rollback of its removal (or a restore of its placement) to
 * put back: the items of a container (only this block's half of a double chest), its own data ({@link TileItems}:
 * a spawner's mob, a head's owner, a banner's patterns) or the text and style of a sign. Given a block, it reads
 * the live block entity, so call it on the block's own thread before the block is removed; a state snapshot taken
 * before the removal can be read afterwards.
 */
@Slf4j
public final class BlockContents {

    private BlockContents() {
    }

    /**
     * The contents of a block about to be removed, or just placed.
     *
     * @param block the block, still in the world
     * @return an inventory or sign payload, or empty for a block without contents
     */
    public static @NotNull Optional<DeferredPayload> of(@NotNull Block block) {
        return of(block.getState(false));
    }

    /**
     * Whether blocks of a material can hold contents at all: they have a block entity.
     * Answered from a detached default state ({@code BlockData#createBlockState}), whose type depends only on
     * the material, the same way the server picks the type of a placed block's state.
     *
     * @param material a block material
     * @return {@code false} only when no block of the material holds items, data or sign text; {@code true}
     *         when unsure
     */
    public static boolean canHoldContents(@NotNull Material material) {
        try {
            return material.createBlockData().createBlockState() instanceof TileState;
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
        if (state instanceof Sign sign) {
            return sign(sign);
        }
        List<DeferredPayload.ItemSlot> slots = switch (state) {
            case Chest chest -> slots(chest.getBlockInventory());
            case BlockInventoryHolder holder -> slots(holder.getInventory());
            default -> List.of();
        };
        ItemStack data = data(state);
        return slots.isEmpty() && data == null ? Optional.empty()
                : Optional.of(DeferredPayload.inventory(slots, data));
    }

    /**
     * A block's own data without its items or text, as {@link Payload.Inventory#data} keeps it.
     *
     * @param block the block, still in the world
     * @return the bytes, empty for a block without such data
     */
    public static byte @NotNull [] data(@NotNull Block block) {
        ItemStack data = data(block.getState(false));
        return data == null ? new byte[0] : ItemBytes.serialize(data);
    }

    private static @Nullable ItemStack data(@NotNull BlockState state) {
        try {
            return TileItems.of(state).orElse(null);
        } catch (RuntimeException | LinkageError e) {
            // The block is still recorded, with its items.
            log.warn("Could not read the data of a {} at {}", state.getType(), state.getLocation(), e);
            return null;
        }
    }

    /**
     * Copies of the non-empty slots of an inventory, serialized later by the writer ({@link DeferredPayload}); a
     * slot that cannot be serialized then is left out.
     */
    private static @NotNull List<DeferredPayload.ItemSlot> slots(@NotNull Inventory inventory) {
        List<DeferredPayload.ItemSlot> slots = new ArrayList<>();
        ItemStack[] contents = inventory.getContents();
        for (int index = 0; index < contents.length; index++) {
            ItemStack item = contents[index];
            if (item != null && !item.isEmpty()) {
                // The server hands out views of the live slots: the block is about to go, so copy them.
                slots.add(DeferredPayload.ItemSlot.copy(index, item));
            }
        }
        return slots;
    }

    private static @NotNull Optional<DeferredPayload> sign(@NotNull Sign sign) {
        SignSides sides = SignText.sides(sign);
        SignStyle style = SignText.style(sign);
        byte[] data = SignText.pluginData(sign);
        return sides.isEmpty() && style.equals(SignStyle.PLAIN) && data.length == 0 ? Optional.empty()
                : Optional.of(DeferredPayload.ready(new Payload.Sign(sides, SignSides.EMPTY, style, data)));
    }
}
