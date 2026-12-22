package gg.moonrise.hawkeye.integration.worldedit;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.util.eventbus.Subscribe;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.edit.EditLog;
import gg.moonrise.hawkeye.core.service.capture.edit.EditRecorder;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.util.compat.ApiCondition;
import gg.moonrise.hawkeye.util.compat.ConditionalOnApi;
import gg.moonrise.moss.spring.Disableable;
import gg.moonrise.moss.spring.Enableable;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

/**
 * Records what WorldEdit and FastAsyncWorldEdit change. Both post an {@link EditSessionEvent} for every edit, undo
 * and redo included, whoever starts it, and let a listener into the chain of extents the blocks go through; this one
 * sees what really changes, after masks and limits.
 *
 * <p>WorldEdit sets its blocks one by one through that chain: {@link RecordingExtent} takes the place next to the
 * world. FastAsyncWorldEdit works on whole chunks on its own threads and hands them to processors, in the order
 * they joined: {@link ChunkEdits} joins once the edit's limits have.
 *
 * <p>Registered only when one of the plugins is installed: {@code paper-plugin.yml} puts their classes on this
 * plugin's class path.
 */
@Slf4j
@SpringComponent
@ConditionalOnApi("com.sk89q.worldedit.event.extent.EditSessionEvent")
@RequiredArgsConstructor
public final class WorldEditEdits implements Enableable, Disableable {

    private static final String[] CHUNK_PROCESSOR = {"com.fastasyncworldedit.core.queue.IBatchProcessor"};

    private final @NotNull EditRecorder recorder;
    private final AtomicBoolean warnedOfSlowPlacement = new AtomicBoolean();
    private EditedBlocks blocks;
    private boolean byChunk;
    /** When to join an edit. */
    private EditSession.Stage stage;

    @Override
    public void onEnable() {
        blocks = new EditedBlocks(recorder);
        byChunk = ApiCondition.allPresent(CHUNK_PROCESSOR, getClass().getClassLoader());
        stage = byChunk ? EditSession.Stage.BEFORE_HISTORY : EditSession.Stage.BEFORE_CHANGE;
        WorldEdit.getInstance().getEventBus().register(this);
    }

    @Override
    public void onDisable() {
        WorldEdit.getInstance().getEventBus().unregister(this);
    }

    /**
     * Joins an edit that is about to start.
     *
     * @param event the edit
     */
    @Subscribe
    public void onEdit(@NotNull EditSessionEvent event) {
        if (event.getStage() != stage || event.getWorld() == null) {
            return;
        }
        World world = Bukkit.getWorld(event.getWorld().getName());
        if (world == null) {
            return;
        }
        recorder.open(world, actor(event)).ifPresent(log -> join(event, log));
    }

    private void join(@NotNull EditSessionEvent event, @NotNull EditLog edit) {
        if (!byChunk) {
            event.setExtent(new RecordingExtent(event.getExtent(), edit, blocks));
        } else if (!ChunkEdits.join(event.getExtent(), edit, blocks) && !warnedOfSlowPlacement.getAndSet(true)) {
            log.warn("FastAsyncWorldEdit edits blocks one by one for {}, so its edits are not recorded. Set "
                    + "fast-placement to true under limits in FastAsyncWorldEdit's config.yml to record them",
                    actor(event).name());
        }
    }

    private static @NotNull Actor actor(@NotNull EditSessionEvent event) {
        return event.getActor() != null && event.getActor().isPlayer()
                ? Actor.player(event.getActor().getUniqueId(), event.getActor().getName()) : Actors.WORLDEDIT;
    }
}
