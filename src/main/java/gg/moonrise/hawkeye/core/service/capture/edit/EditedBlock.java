package gg.moonrise.hawkeye.core.service.capture.edit;

import gg.moonrise.hawkeye.entity.payload.Payload;
import java.util.List;
import org.bukkit.Tag;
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

    /**
     * This state put over a block of the same kind by a tool that takes the items out first and leaves the block
     * entity in place: a name, a lock and other data stay. A campfire has nothing but the food it loses.
     *
     * @param before the block it is put over
     * @return the block holding what stays
     */
    public @NotNull EditedBlock over(@NotNull EditedBlock before) {
        if (!(before.contents() instanceof Payload.Inventory held)) {
            return holding(before.contents());
        }
        if (held.data().length == 0 || Tag.CAMPFIRES.isTagged(data.getMaterial())) {
            return holding(null);
        }
        return holding(new Payload.Inventory(List.of(), held.data()));
    }
}
