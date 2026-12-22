package gg.moonrise.hawkeye.integration.worldedit;

import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.extent.world.SurvivalModeExtent;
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
import org.jetbrains.annotations.Nullable;

/**
 * Records the blocks a WorldEdit edit sets, each stamped just before and only when it changes the world. An edit is never
 * stopped by its recording: the first block that cannot be recorded is logged, the edit goes on.
 */
@Slf4j
final class RecordingExtent extends AbstractDelegateExtent {

    private final @NotNull EditLog edit;
    private final @NotNull EditedBlocks blocks;
    /** What takes the NBT off the blocks of someone who may not set it; {@code null} when there is none. */
    private final @Nullable SurvivalModeExtent survival;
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
        this.survival = survival(extent);
    }

    @Override
    public <T extends BlockStateHolder<T>> boolean setBlock(@NotNull BlockVector3 position, @NotNull T block)
            throws WorldEditException {
        Change change = change(position, block);
        boolean changed = super.setBlock(position, block);
        // WorldEdit empties a container before it finds that the block is the same and says nothing changed.
        if (changed || change.sameState()) {
            edit.record(change.events());
        }
        return changed;
    }

    private @NotNull Change change(@NotNull BlockVector3 position, @NotNull BlockStateHolder<?> block) {
        try {
            edit.awaitRoom();
            EditedBlock before = blocks.of(getBlock(position).toImmutableState());
            EditedBlock after = blocks.of(block.toImmutableState());
            boolean sameState = before.state().equals(after.state());
            if (before.hasContents()) {
                edit.beforeChange(position.x(), position.y(), position.z());
                before = blocks.holding(before, getFullBlock(position).getNbt());
            }
            LinCompoundTag placed = block instanceof BaseBlock full && !(survival != null && survival.hasStripNbt())
                    ? full.getNbt() : null;
            if (placed != null) {
                after = blocks.holding(after, placed);
            } else if (before.data().getMaterial() == after.data().getMaterial()) {
                after = after.over(before);
            }
            return new Change(edit.change(edit.stamp(), position.x(), position.y(), position.z(), before, after),
                    sameState);
        } catch (RuntimeException | LinkageError e) {
            if (!failed) {
                failed = true;
                log.warn("Could not record blocks of a WorldEdit edit, the first at {}", position, e);
            }
            return new Change(List.of(), false);
        }
    }

    private static @Nullable SurvivalModeExtent survival(@NotNull Extent extent) {
        Extent next = extent;
        while (next instanceof AbstractDelegateExtent delegate) {
            if (next instanceof SurvivalModeExtent found) {
                return found;
            }
            next = delegate.getExtent();
        }
        return null;
    }

    /**
     * What setting a block does.
     *
     * @param events    the events, none when nothing changes
     * @param sameState whether the block's state stays, so only what it holds can change
     */
    private record Change(@NotNull List<PendingEvent> events, boolean sameState) {
    }
}
