package gg.moonrise.hawkeye.core.service.capture.edit;

import gg.moonrise.hawkeye.core.queue.event.EventQueue;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.capture.block.BlockChange;
import gg.moonrise.hawkeye.core.service.capture.block.BlockChanges;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The events of one edit ({@link EditRecorder#open}). Safe to use from the several threads an edit runs on.
 */
public final class EditLog {

    private final @NotNull EventClock clock;
    private final @NotNull EventQueue queue;
    private final @NotNull String world;
    private final @NotNull Actor actor;
    private final boolean mayWait;

    /**
     * A log for one edit.
     *
     * @param clock   the capture clock
     * @param queue   the write queue
     * @param world   the world name
     * @param actor   who makes the edit
     * @param mayWait whether the edit may be held up while the writer catches up
     */
    EditLog(@NotNull EventClock clock, @NotNull EventQueue queue, @NotNull String world, @NotNull Actor actor,
            boolean mayWait) {
        this.clock = clock;
        this.queue = queue;
        this.world = world;
        this.actor = actor;
        this.mayWait = mayWait;
    }

    /**
     * Holds an edit up while the write queue is more than half full, so a large one is recorded whole instead of
     * overflowing the queue. Does nothing for an edit started on a thread that runs the game, nor on one.
     */
    public void awaitRoom() {
        if (mayWait && !Bukkit.isPrimaryThread()) {
            queue.awaitRoom();
        }
    }

    /**
     * The events of one changed block, stamped now but not recorded yet: a tool that only learns afterwards whether
     * the block changed passes them to {@link #record} then, and what the change set off in the world still comes
     * after it. A block that held something is recorded as broken, with what it held, and then placed.
     *
     * @param x      block x
     * @param y      block y
     * @param z      block z
     * @param before the block before
     * @param after  the block after
     * @return the events in order, none when nothing changed
     */
    public @NotNull List<PendingEvent> change(int x, int y, int z, @NotNull EditedBlock before,
            @NotNull EditedBlock after) {
        boolean sameState = before.state().equals(after.state());
        if (!BlockPositions.contains(x, y, z)
                || sameState && Objects.equals(before.contents(), after.contents())) {
            return List.of();
        }
        long position = BlockPositions.pack(x, y, z);
        if (before.contents() == null && !sameState) {
            Optional<BlockChange> change = BlockChanges.classify(before.data(), after.data());
            if (change.isEmpty()) {
                return List.of();
            }
            Action action = change.get().action();
            return List.of(action == Action.BLOCK_BREAK
                    ? event(position, action, before.state(), after.state(), null)
                    : event(position, action, after.state(), before.state(), after.contents()));
        }
        boolean removed = after.data().getMaterial().isAir();
        String left = removed ? after.state() : BlockChanges.remains(before.data());
        List<PendingEvent> events = new ArrayList<>(2);
        events.add(event(position, Action.BLOCK_BREAK, before.state(), left, before.contents()));
        if (!removed && !after.state().equals(left)) {
            events.add(event(position, Action.BLOCK_PLACE, after.state(), left, after.contents()));
        }
        return events;
    }

    /**
     * Records events of {@link #change}.
     *
     * @param events the events
     */
    public void record(@NotNull List<PendingEvent> events) {
        events.forEach(queue::offer);
    }

    private @NotNull PendingEvent event(long position, @NotNull Action action, @NotNull String subject,
            @NotNull String secondary, @Nullable Payload payload) {
        return new PendingEvent(clock.next(), world, position, actor, action, subject, secondary, 0,
                payload == null ? null : PayloadCodec.encode(payload));
    }
}
