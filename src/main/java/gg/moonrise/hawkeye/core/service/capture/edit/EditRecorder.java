package gg.moonrise.hawkeye.core.service.capture.edit;

import gg.moonrise.hawkeye.config.file.LogCategory;
import gg.moonrise.hawkeye.core.queue.event.EventQueue;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.capture.block.BlockContents;
import gg.moonrise.hawkeye.core.service.capture.container.OpenContainers;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Records the edits of tools that change many blocks at once without Bukkit events (WorldEdit,
 * FastAsyncWorldEdit). An integration opens an {@link EditLog} per edit and tells it every block before and after,
 * from whatever thread the tool works on; nothing here reads the world.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class EditRecorder {

    private final @NotNull EventRecorder recorder;
    private final @NotNull EventClock clock;
    private final @NotNull EventQueue queue;
    private final @NotNull OpenContainers viewers;

    /**
     * Starts recording an edit. Call it on the thread that starts the edit: one started on a thread that runs the
     * game never waits for the writer ({@link EditLog#awaitRoom}).
     *
     * @param world the world it changes
     * @param actor who makes it
     * @return the log, or empty when edits are not recorded in this world
     */
    public @NotNull Optional<EditLog> open(@NotNull World world, @NotNull Actor actor) {
        return recorder.enabled(LogCategory.WORLDEDIT, world)
                ? Optional.of(new EditLog(clock, queue, viewers, world, actor, !Bukkit.isPrimaryThread()))
                : Optional.empty();
    }

    /**
     * A block state as edits use it. Parsing is slow next to recording a change: keep the result per state.
     *
     * @param state the state string ({@code minecraft:chest[facing=north]})
     * @return the block, holding nothing
     * @throws IllegalArgumentException when the server does not know the state
     */
    public @NotNull EditedBlock block(@NotNull String state) {
        BlockData data = Bukkit.createBlockData(state);
        return new EditedBlock(data.getAsString(), data, BlockContents.canHoldContents(data.getMaterial()), null);
    }

    /**
     * A block with what its block entity holds. NBT that cannot be read is logged and left out.
     *
     * @param block the block
     * @param tile  the block entity's uncompressed NBT, or {@code null} for none
     * @return the block holding it
     */
    public @NotNull EditedBlock block(@NotNull EditedBlock block, byte @Nullable [] tile) {
        if (tile == null || !block.hasContents()) {
            return block;
        }
        BlockData data = block.data();
        try {
            return block.holding(TileNbt.payload(data.getMaterial().getKey().getKey(),
                    data.getPlacementMaterial().getKey().toString(), tile, Bukkit.getUnsafe().getDataVersion())
                    .orElse(null));
        } catch (RuntimeException e) {
            log.warn("Could not read what a {} in an edit holds; it is recorded without it", block.state(), e);
            return block;
        }
    }
}
