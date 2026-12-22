package gg.moonrise.hawkeye.core.service.capture.edit;

import gg.moonrise.hawkeye.entity.payload.Payload;
import org.bukkit.block.data.BlockData;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * One side of a block an edit changes.
 *
 * @param state       the block state as it is recorded
 * @param data        the same state
 * @param hasContents whether blocks of this kind can hold items, data or sign text, so their NBT is worth reading
 * @param contents    what the block holds, or {@code null} for nothing
 */
public record EditedBlock(@NotNull String state, @NotNull BlockData data, boolean hasContents,
        @Nullable Payload contents) {

    /**
     * The same state holding something.
     *
     * @param held what it holds, or {@code null} for nothing
     * @return the block
     */
    @NotNull EditedBlock holding(@Nullable Payload held) {
        return new EditedBlock(state, data, hasContents, held);
    }
}
