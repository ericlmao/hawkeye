package gg.moonrise.hawkeye.integration.worldedit;

import com.sk89q.worldedit.world.block.BlockState;
import gg.moonrise.hawkeye.core.service.capture.edit.EditRecorder;
import gg.moonrise.hawkeye.core.service.capture.edit.EditedBlock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.enginehub.linbus.tree.LinCompoundTag;
import org.enginehub.linbus.tree.LinRootEntry;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * WorldEdit's block states as Hawkeye records them, each parsed once: an edit names the same few states over and
 * over.
 */
@RequiredArgsConstructor
final class EditedBlocks {

    private final @NotNull EditRecorder recorder;
    private final Map<BlockState, EditedBlock> states = new ConcurrentHashMap<>();

    /**
     * A block state.
     *
     * @param state WorldEdit's state
     * @return the block, holding nothing
     */
    @NotNull EditedBlock of(@NotNull BlockState state) {
        EditedBlock known = states.get(state);
        return known != null ? known
                : states.computeIfAbsent(state, unknown -> recorder.block(unknown.getAsString()));
    }

    /**
     * A block with its block entity.
     *
     * @param block the block
     * @param tile  the block entity's NBT, or {@code null} for none
     * @return the block holding what the block entity holds
     */
    @NotNull EditedBlock holding(@NotNull EditedBlock block, @Nullable LinCompoundTag tile) {
        return tile == null || !block.hasContents() ? block
                : recorder.block(block, new LinRootEntry("", tile).writeToArray());
    }
}
