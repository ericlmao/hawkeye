package gg.moonrise.hawkeye.core.service.capture.edit;

import gg.moonrise.hawkeye.core.queue.event.EventQueue;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.capture.block.BlockChange;
import gg.moonrise.hawkeye.core.service.capture.block.BlockChanges;
import gg.moonrise.hawkeye.core.service.capture.container.OpenContainers;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedEdit;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The events of one edit ({@link EditRecorder#open}). Safe to use from the several threads an edit runs on.
 */
public final class EditLog {

    private final @NotNull EventClock clock;
    private final @NotNull EventQueue queue;
    private final @NotNull OpenContainers viewers;
    private final @NotNull World world;
    private final @NotNull Actor actor;
    private final boolean mayWait;
    /** Whether blocks of this edit were queued. */
    private volatile boolean queued;

    /**
     * A log for one edit.
     *
     * @param clock   the capture clock
     * @param queue   the write queue
     * @param viewers the containers players have open
     * @param world   the world
     * @param actor   who makes the edit
     * @param mayWait whether the edit may be held up while the writer catches up
     */
    EditLog(@NotNull EventClock clock, @NotNull EventQueue queue, @NotNull OpenContainers viewers,
            @NotNull World world, @NotNull Actor actor, boolean mayWait) {
        this.clock = clock;
        this.queue = queue;
        this.viewers = viewers;
        this.world = world;
        this.actor = actor;
        this.mayWait = mayWait;
    }

    /**
     * Holds an edit up while edits take more than half of their room in the write queue, so a large one is recorded
     * whole instead of overflowing it. Call it before each piece of the edit and at its end, never while holding a
     * lock the game may want. Does nothing for an edit started on a thread that runs the game, nor on one.
     */
    public void awaitRoom() {
        if (waits(true)) {
            queue.awaitRoom();
        }
    }

    /**
     * Whether this edit is to wait for room now. Tools also open one only to read the world (a copy to the clipboard,
     * a count), which should not wait for what others changed; whether an edit is one of them shows only once it has
     * queued a block.
     *
     * @param unchanged whether it waits before it has queued a block too: needed where nothing makes it wait at its
     *                  end, or many small edits in a row would fill the memory
     * @return {@code true} when the queue is too full for this edit to go on
     */
    public boolean waits(boolean unchanged) {
        return mayWait && (unchanged || queued) && queue.crowded() && !Bukkit.isPrimaryThread();
    }

    /**
     * Tells the players who have the container at a block open that what the edit does to it is not their work. Call
     * it before the edit empties or replaces one on a thread that runs the game; elsewhere it does nothing.
     *
     * @param x block x
     * @param y block y
     * @param z block z
     */
    public void beforeChange(int x, int y, int z) {
        if (Bukkit.isPrimaryThread()) {
            viewers.beforeBreak(world.getBlockAt(x, y, z));
        }
    }

    /**
     * The time of a change, for {@link #change}. Take it before the world changes: what the change sets off there
     * then comes after it, whenever the change itself is recorded.
     *
     * @return the stamp
     */
    public long stamp() {
        return clock.next();
    }

    /**
     * The events of one changed block, not recorded yet: a tool that only learns afterwards whether the block
     * changed passes them to {@link #record(List)} then. A block that held something is recorded as broken, with
     * what it held, and then placed.
     *
     * @param stamp  when it changed ({@link #stamp})
     * @param x      block x
     * @param y      block y
     * @param z      block z
     * @param before the block before
     * @param after  the block after
     * @return the events in order, none when nothing changed
     */
    public @NotNull List<PendingEvent> change(long stamp, int x, int y, int z, @NotNull EditedBlock before,
            @NotNull EditedBlock after) {
        boolean sameState = before.state().equals(after.state());
        if (!BlockPositions.contains(x, y, z)
                || sameState && Objects.equals(before.contents(), after.contents())) {
            return List.of();
        }
        long position = BlockPositions.pack(x, y, z);
        // Two blocks of one kind, one of which holds something, are recorded as broken and placed: a change would say
        // that the block stayed and kept what it held.
        boolean refilled = after.contents() != null && before.data().getMaterial() == after.data().getMaterial();
        if (before.contents() == null && !sameState && !refilled) {
            Optional<BlockChange> change = BlockChanges.classify(before.data(), after.data());
            if (change.isEmpty()) {
                return List.of();
            }
            Action action = change.get().action();
            return List.of(action == Action.BLOCK_BREAK
                    ? event(stamp, position, action, before.state(), after.state(), null)
                    : event(stamp, position, action, after.state(), before.state(), after.contents()));
        }
        boolean removed = after.data().getMaterial().isAir();
        String left = removed ? after.state() : BlockChanges.remains(before.data());
        List<PendingEvent> events = new ArrayList<>(2);
        events.add(event(stamp, position, Action.BLOCK_BREAK, before.state(), left, before.contents()));
        if (!removed && !after.state().equals(left)) {
            events.add(event(stamp, position, Action.BLOCK_PLACE, after.state(), left, after.contents()));
        }
        return events;
    }

    /**
     * Records events of {@link #change}. They take the room of single events, for which no edit waits.
     *
     * @param events the events
     */
    public void record(@NotNull List<PendingEvent> events) {
        events.forEach(queue::offer);
    }

    /**
     * Records many blocks at once; their events are made on the writer's thread. Never waits.
     *
     * @param blocks the blocks
     */
    public void record(@NotNull QueuedEdit blocks) {
        queued = true;
        queue.offer(blocks, mayWait);
    }

    private @NotNull PendingEvent event(long stamp, long position, @NotNull Action action, @NotNull String subject,
            @NotNull String secondary, @Nullable Payload payload) {
        return new PendingEvent(stamp, world.getName(), position, actor, action, subject, secondary, 0,
                payload == null ? null : PayloadCodec.encode(payload));
    }
}
