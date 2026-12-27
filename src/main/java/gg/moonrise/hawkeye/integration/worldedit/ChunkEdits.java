package gg.moonrise.hawkeye.integration.worldedit;

import com.fastasyncworldedit.core.extent.processor.ProcessorScope;
import com.fastasyncworldedit.core.queue.IBatchProcessor;
import com.fastasyncworldedit.core.queue.IChunk;
import com.fastasyncworldedit.core.queue.IChunkGet;
import com.fastasyncworldedit.core.queue.IChunkSet;
import com.sk89q.worldedit.extent.Extent;
import gg.moonrise.hawkeye.core.service.capture.edit.EditLog;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Records the chunks a FastAsyncWorldEdit edit sets. FastAsyncWorldEdit calls it on its own threads with each
 * chunk before and after, once everything else has decided what is set (or refused the chunk) and before the world
 * changes. An edit is never stopped by its recording: the first chunk that cannot be recorded is logged, the edit
 * goes on.
 *
 * <p>FastAsyncWorldEdit holds the chunk's lock during {@link #processSet}, and the server thread may be waiting for
 * it, so that only copies ({@link ChunkCopy}). An edit faster than the writer waits in {@link #processGet}, before
 * it begins another chunk, or in {@link #flush}, at its end.
 */
@Slf4j
final class ChunkEdits implements IBatchProcessor {

    private static final ProcessorScope LAST = last();
    /** Its {@code call} sets a chunk, from taking the lock to releasing it. */
    private static final String CHUNK_HOLDER =
            "com.fastasyncworldedit.core.queue.implementation.chunk.ChunkHolder";

    private final @NotNull EditLog edit;
    private final @NotNull EditedBlocks blocks;
    private final AtomicBoolean failed = new AtomicBoolean();
    private boolean refused;

    private ChunkEdits(@NotNull EditLog edit, @NotNull EditedBlocks blocks) {
        this.edit = edit;
        this.blocks = blocks;
    }

    /**
     * Records an edit from now on. Join after the edit's limits: processors run in the order they were added.
     *
     * @param extent the edit's extent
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

    /** Called for every chunk the edit gets, also one it only reads. */
    @Override
    public boolean processGet(int chunkX, int chunkZ) {
        awaitRoom();
        return true;
    }

    /**
     * Called when the edit ends, after its last chunk is set. FastAsyncWorldEdit sets no chunk before it has gathered
     * a number of them, so a small edit never waited in {@link #processGet}, and many in a row would outrun the
     * writer.
     */
    @Override
    public void flush() {
        awaitRoom();
    }

    private void awaitRoom() {
        if (edit.waits() && !holdsChunk()) {
            edit.awaitRoom();
        }
    }

    /**
     * Whether this thread is in the middle of setting a chunk: a mask that looks at the blocks beside asks for the
     * neighbouring chunk while the lock of the one being set is held.
     */
    private static boolean holdsChunk() {
        return StackWalker.getInstance().walk(frames -> frames.anyMatch(frame -> frame.getMethodName().equals("call")
                && frame.getClassName().equals(CHUNK_HOLDER)));
    }

    @Override
    public @NotNull IChunkSet processSet(@NotNull IChunk chunk, @NotNull IChunkGet get, @NotNull IChunkSet set) {
        int minX = chunk.getX() << 4;
        int minZ = chunk.getZ() << 4;
        try {
            ChunkCopy copy = ChunkCopy.of(edit, blocks, minX, minZ, get, set, e -> warn(minX, minZ, e));
            if (copy.blocks() > 0) {
                edit.record(copy);
            }
        } catch (RuntimeException | LinkageError e) {
            warn(minX, minZ, e);
        }
        return set;
    }

    private void warn(int minX, int minZ, @NotNull Throwable e) {
        if (!failed.getAndSet(true)) {
            log.warn("Could not record all of a FastAsyncWorldEdit edit, first in the chunk at {}, {}", minX, minZ, e);
        }
    }

    /** The last scope a processor can run in before the world changes, in every version of FastAsyncWorldEdit. */
    private static @NotNull ProcessorScope last() {
        try {
            return ProcessorScope.valueOf("READING_SET_BLOCKS");
        } catch (IllegalArgumentException e) {
            return ProcessorScope.valueOf("READING_BLOCKS");
        }
    }
}
