package gg.moonrise.hawkeye.integration.worldedit;

import com.fastasyncworldedit.core.extent.processor.ProcessorScope;
import com.fastasyncworldedit.core.nbt.FaweCompoundTag;
import com.fastasyncworldedit.core.queue.IBatchProcessor;
import com.fastasyncworldedit.core.queue.IBlocks;
import com.fastasyncworldedit.core.queue.IChunk;
import com.fastasyncworldedit.core.queue.IChunkGet;
import com.fastasyncworldedit.core.queue.IChunkSet;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.world.block.BlockState;
import gg.moonrise.hawkeye.core.service.capture.edit.EditLog;
import gg.moonrise.hawkeye.core.service.capture.edit.EditedBlock;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.enginehub.linbus.tree.LinCompoundTag;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Records the chunks a FastAsyncWorldEdit edit sets. FastAsyncWorldEdit calls it on its own threads with each
 * chunk before and after, once everything else has decided what is set and before the world changes. An edit is
 * never stopped by its recording: the first chunk that cannot be recorded is logged, the edit goes on.
 */
@Slf4j
final class ChunkEdits implements IBatchProcessor {

    /** The value of a block a chunk leaves as it is. */
    private static final char UNTOUCHED = 0;
    /** The state behind a block value of 0 in the world. */
    private static final char AIR = 1;
    private static final int SECTION_BLOCKS = 4096;
    /** One layer of a section. */
    private static final int SLICE_BLOCKS = 256;
    private static final ProcessorScope LAST = last();

    private final @NotNull EditLog edit;
    private final @NotNull EditedBlocks blocks;
    private final AtomicBoolean failed = new AtomicBoolean();
    private boolean refused;

    private ChunkEdits(@NotNull EditLog edit, @NotNull EditedBlocks blocks) {
        this.edit = edit;
        this.blocks = blocks;
    }

    /**
     * Records an edit from now on.
     *
     * @param extent the edit's innermost extent
     * @param edit   the edit's log
     * @param blocks the known block states
     * @return {@code false} when the extent does not work on chunks, so nothing is recorded
     */
    static boolean join(@NotNull Extent extent, @NotNull EditLog edit, @NotNull EditedBlocks blocks) {
        ChunkEdits processor = new ChunkEdits(edit, blocks);
        extent.addProcessor(processor);
        return !processor.refused;
    }

    /** Called instead of taking the processor by an extent that sets blocks one by one. */
    @Override
    public @NotNull Extent construct(@NotNull Extent child) {
        refused = true;
        return child;
    }

    @Override
    public @NotNull ProcessorScope getScope() {
        return LAST;
    }

    @Override
    public @NotNull IChunkSet processSet(@NotNull IChunk chunk, @NotNull IChunkGet get, @NotNull IChunkSet set) {
        try {
            record(chunk.getX() << 4, chunk.getZ() << 4, get, set);
        } catch (RuntimeException | LinkageError e) {
            if (!failed.getAndSet(true)) {
                log.warn("Could not record all of a FastAsyncWorldEdit edit, first in chunk {}, {}", chunk.getX(),
                        chunk.getZ(), e);
            }
        }
        return set;
    }

    private void record(int minX, int minZ, @NotNull IChunkGet get, @NotNull IChunkSet set) {
        Map<Integer, FaweCompoundTag> tilesBefore = tiles(get);
        Map<Integer, FaweCompoundTag> tilesAfter = tiles(set);
        for (int layer = get.getMinSectionPosition(); layer <= get.getMaxSectionPosition(); layer++) {
            char[] after = set.hasSection(layer) ? set.loadIfPresent(layer) : null;
            if (after == null) {
                continue;
            }
            char[] before = get.load(layer);
            for (int index = 0; index < SECTION_BLOCKS; index++) {
                if (index % SLICE_BLOCKS == 0) {
                    // Several threads record whole chunks at once: ask often, so together they do not overfill it.
                    edit.awaitRoom();
                }
                char to = after[index];
                if (to == UNTOUCHED) {
                    continue;
                }
                char from = before == null || before[index] == UNTOUCHED ? AIR : before[index];
                EditedBlock old = blocks.of(BlockState.getFromOrdinal(from));
                if (from == to && !old.hasContents()) {
                    continue;
                }
                int y = (layer << 4) + (index >> 8);
                int column = index & 0xFF;
                EditedBlock placed = from == to ? old : blocks.of(BlockState.getFromOrdinal(to));
                // Setting a block replaces its block entity, also when the state stays the same.
                edit.record(edit.change(minX + (column & 15), y, minZ + (column >> 4),
                        blocks.holding(old, old.hasContents() ? tag(tilesBefore.get(key(column, y))) : null),
                        blocks.holding(placed, placed.hasContents() ? tag(tilesAfter.get(key(column, y))) : null)));
            }
        }
    }

    /** A chunk's block entities by their place in it; their positions may be in the world or in the chunk. */
    private static @NotNull Map<Integer, FaweCompoundTag> tiles(@NotNull IBlocks blocks) {
        Map<Integer, FaweCompoundTag> tiles = new HashMap<>();
        blocks.tiles().forEach((position, tile) ->
                tiles.put(key((position.z() & 15) << 4 | position.x() & 15, position.y()), tile));
        return tiles;
    }

    private static int key(int column, int y) {
        return y << 8 | column;
    }

    private static @Nullable LinCompoundTag tag(@Nullable FaweCompoundTag tile) {
        return tile == null ? null : tile.linTag();
    }

    /** The scope whose processors run last, under the name this version of FastAsyncWorldEdit gives it. */
    private static @NotNull ProcessorScope last() {
        try {
            return ProcessorScope.valueOf("READING_BLOCKS");
        } catch (IllegalArgumentException e) {
            return ProcessorScope.valueOf("READING_SET_BLOCKS");
        }
    }
}
