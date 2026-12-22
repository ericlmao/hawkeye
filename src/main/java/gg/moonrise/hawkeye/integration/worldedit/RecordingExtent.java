package gg.moonrise.hawkeye.integration.worldedit;

import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.block.BaseBlock;
import com.sk89q.worldedit.world.block.BlockStateHolder;
import gg.moonrise.hawkeye.core.service.capture.edit.EditLog;
import gg.moonrise.hawkeye.core.service.capture.edit.EditedBlock;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.enginehub.linbus.tree.LinCompoundTag;
import org.jetbrains.annotations.NotNull;

/**
 * Records the blocks a WorldEdit edit sets, each just before and only when it changes the world. An edit is never
 * stopped by its recording: the first block that cannot be recorded is logged, the edit goes on.
 */
@Slf4j
final class RecordingExtent extends AbstractDelegateExtent {

    private final @NotNull EditLog edit;
    private final @NotNull EditedBlocks blocks;
    private boolean failed;

    /**
     * An extent in front of another.
     *
     * @param extent the extent that sets the blocks
     * @param edit   the edit's log
     * @param blocks the known block states
     */
    RecordingExtent(@NotNull Extent extent, @NotNull EditLog edit, @NotNull EditedBlocks blocks) {
        super(extent);
        this.edit = edit;
        this.blocks = blocks;
    }

    @Override
    public <T extends BlockStateHolder<T>> boolean setBlock(@NotNull BlockVector3 position, @NotNull T block)
            throws WorldEditException {
        List<PendingEvent> events = change(position, block);
        boolean changed = super.setBlock(position, block);
        if (changed) {
            edit.record(events);
        }
        return changed;
    }

    private @NotNull List<PendingEvent> change(@NotNull BlockVector3 position, @NotNull BlockStateHolder<?> block) {
        try {
            edit.awaitRoom();
            EditedBlock before = blocks.of(getBlock(position).toImmutableState());
            EditedBlock after = blocks.of(block.toImmutableState());
            LinCompoundTag placed = block instanceof BaseBlock full ? full.getNbt() : null;
            if (before.hasContents()) {
                LinCompoundTag there = getFullBlock(position).getNbt();
                before = blocks.holding(before, there);
                if (placed == null && before.data().getMaterial() == after.data().getMaterial()) {
                    // Turning a chest keeps the block entity with everything in it.
                    placed = there;
                }
            }
            return edit.change(position.x(), position.y(), position.z(), before, blocks.holding(after, placed));
        } catch (RuntimeException | LinkageError e) {
            if (!failed) {
                failed = true;
                log.warn("Could not record blocks of a WorldEdit edit, the first at {}", position, e);
            }
            return List.of();
        }
    }
}
