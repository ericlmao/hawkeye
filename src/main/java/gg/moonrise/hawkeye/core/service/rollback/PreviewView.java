package gg.moonrise.hawkeye.core.service.rollback;

import gg.moonrise.hawkeye.core.service.rollback.ShownBlocks.Column;
import gg.moonrise.hawkeye.core.service.rollback.apply.WorldWriter;
import gg.moonrise.hawkeye.core.service.rollback.plan.ChunkPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.event.Level;

/**
 * One player's preview and what their client shows of it. One task per tick on the player's thread sends the next
 * blocks, a bounded number of them: first the planned blocks of the preview on show, then the real ones wherever
 * the client still shows a block of a preview that ended or was replaced. It remembers which blocks it sent, so a
 * preview that ends halfway takes back only those, and one that replaces another needs nothing taken back where the
 * two overlap.
 *
 * <p>Chunks that are not loaded are passed over: the client dropped them with the fake blocks, and gets the
 * real ones when it receives the chunk again. Real blocks are read on the thread that owns their chunk. When that is
 * not the player's, they arrive with a task of their own, whose blocks count towards the limit of the tick too. Nothing
 * is taken back while a preview is being applied: what was read before would hide what it changes.
 *
 * <p>Sending and reading can fail, for example in a plugin that looks at packets. What failed is tried again in a later
 * tick, after everything else, and given up when a few ticks in a row got nothing through.
 *
 * <p>Everything here holds the view's lock, for no longer than one such task.
 */
@Slf4j
@RequiredArgsConstructor
final class PreviewView {

    /**
     * The most blocks sent in one tick, whatever the configuration says. Paper collects the blocks of a chunk
     * section in a list it searches for every block, so a larger number costs more than it saves.
     */
    private static final int MOST_BLOCKS_PER_TICK = 2_000;

    /** Changes that are no blocks passed over per block that may be sent; looking at one costs next to nothing. */
    private static final int PASSED_OVER_PER_BLOCK = 10;

    /** How many ticks in a row may fail before what is left is given up. */
    private static final int MOST_FAILURES = 3;

    private final @NotNull Player player;
    private final @NotNull ServerThreads threads;
    private final @NotNull WorldWriter writer;
    private final @NotNull IntSupplier blocksPerTick;
    /** Called without the lock when there is nothing left to show or to take back. */
    private final @NotNull Runnable whenOver;

    /** The preview that can be applied, cancelled and expire. */
    private RollbackPreviews.@Nullable Preview onShow;
    /** The preview being applied: the client keeps what it shows of it, and nothing more is sent. */
    private RollbackPreviews.@Nullable Preview applying;
    /** The chunks of the preview, and the first change in them that was not sent. */
    private List<ChunkPlan> chunks = List.of();
    private int nextChunk;
    private int nextChange;
    /** The blocks the client shows of the preview, and those left over from earlier ones; no position is in both. */
    private final ShownBlocks shown = new ShownBlocks();
    private final ShownBlocks leftOver = new ShownBlocks();
    /** Real blocks being read on other threads: how many, and the blocks left over that they take back. */
    private int reading;
    private final ShownBlocks underway = new ShownBlocks();
    /** Those that were sent since the last task, and so perhaps in the tick of the next one. */
    private int sentSince;
    /** Counts the previews taken: a block read before the last one may have been changed by it. */
    private int taken;
    /** Ticks that failed since something was last sent, and whether the current one is among them. */
    private int failures;
    private boolean failed;
    private boolean scheduled;
    private boolean closed;

    boolean isOf(@NotNull Player other) {
        return player == other;
    }

    /** Whether the player is still here. One who left and came back is another player with the same id. */
    boolean isConnected() {
        return player.getServer().getPlayer(player.getUniqueId()) == player;
    }

    /** Puts a preview on show in place of the one before. */
    synchronized void show(RollbackPreviews.@NotNull Preview preview) {
        end();
        onShow = preview;
        chunks = preview.plan().chunks();
        schedule();
    }

    synchronized boolean hasPreview() {
        return onShow != null;
    }

    /** Takes the preview to apply it, if there is one. */
    synchronized @NotNull Optional<RollbackPreviews.Preview> take() {
        Optional<RollbackPreviews.Preview> preview = Optional.ofNullable(onShow);
        preview.ifPresent(shownNow -> {
            applying = shownNow;
            onShow = null;
            taken++;
        });
        return preview;
    }

    /** Puts a preview that was taken on show again and goes on sending it, unless something came between. */
    synchronized boolean putBack(RollbackPreviews.@NotNull Preview preview) {
        if (closed || applying != preview) {
            return false;
        }
        onShow = preview;
        applying = null;
        schedule();
        return true;
    }

    /** Ends a preview that the world now shows itself. */
    synchronized void applied(RollbackPreviews.@NotNull Preview preview) {
        if (applying == preview) {
            shown.clear();
            end();
            schedule();
        }
    }

    /** Ends a preview that was taken and sends the real blocks back. */
    synchronized void revert(RollbackPreviews.@NotNull Preview preview) {
        if (applying == preview) {
            end();
            schedule();
        }
    }

    /**
     * Ends the preview on show and sends the real blocks back.
     *
     * @param which whether to end it
     * @return the preview, or empty when there is none to end
     */
    synchronized @NotNull Optional<RollbackPreviews.Preview> endIf(@NotNull Predicate<RollbackPreviews.Preview> which) {
        Optional<RollbackPreviews.Preview> preview = Optional.ofNullable(onShow).filter(which);
        if (preview.isPresent()) {
            end();
            schedule();
        }
        return preview;
    }

    /** Forgets everything and sends nothing any more. */
    synchronized boolean close() {
        boolean had = onShow != null;
        closed = true;
        end();
        leftOver.clear();
        return had;
    }

    synchronized boolean isOver() {
        return onShow == null && applying == null && leftOver.isEmpty() && reading == 0 && !scheduled;
    }

    private void end() {
        onShow = null;
        applying = null;
        chunks = List.of();
        nextChunk = 0;
        nextChange = 0;
        failures = 0;
        leftOver.takeAll(shown);
    }

    private void schedule() {
        boolean unsent = hasUnsent();
        boolean untaken = applying == null && reading == 0 && !leftOver.isEmpty();
        if (closed || scheduled || !unsent && !untaken) {
            return;
        }
        scheduled = true;
        try {
            threads.runFor(player, this::sendNext);
        } catch (RuntimeException e) {
            scheduled = false;
            log.debug("Could not send the blocks of a preview to {}", player.getName(), e);
        }
    }

    private boolean hasUnsent() {
        return onShow != null && nextChunk < chunks.size();
    }

    private void sendNext() {
        synchronized (this) {
            scheduled = false;
            if (closed) {
                return;
            }
            failed = false;
            send();
            schedule();
        }
        tellWhenOver();
    }

    private void send() {
        World world = player.getWorld();
        int most = Math.clamp(blocksPerTick.getAsInt(), 1, MOST_BLOCKS_PER_TICK);
        int chunkBefore = nextChunk;
        int changeBefore = nextChange;
        Map<Column, List<Long>> covered = new LinkedHashMap<>();
        Map<Column, List<Long>> real = new LinkedHashMap<>();
        try {
            Map<BlockPosition, BlockData> blocks = new HashMap<>();
            // What is being read may arrive in this very tick.
            int left = addPlanned(world, most - sentSince - reading, blocks, covered);
            sentSince = 0;
            // After a failure not in one packet with planned blocks: a chunk that always fails would keep them back.
            if (left > 0 && reading == 0 && applying == null && (failures == 0 || blocks.isEmpty())) {
                takeReal(world, left, Math.max(1, most / 2), real);
            }
            real.forEach((column, positions) -> blocks.putAll(writer.current(world, positions)));
            sendBlocks(blocks);
        } catch (RuntimeException e) {
            nextChunk = chunkBefore;
            nextChange = changeBefore;
            covered.forEach(this::uncover);
            real.forEach(this::putBack);
            fail(e);
        }
    }

    private void sendBlocks(@NotNull Map<BlockPosition, BlockData> blocks) {
        if (!blocks.isEmpty()) {
            player.sendMultiBlockChange(blocks);
            failures = 0;
        }
    }

    /**
     * Has blocks left over from earlier previews count as such again, whose planned blocks did not get through. The
     * other planned blocks stay among those shown: some may have arrived, and are taken back in the end.
     */
    private void uncover(@NotNull Column column, @NotNull List<Long> positions) {
        positions.forEach(position -> shown.remove(column, position));
        putBack(column, positions);
    }

    /** Has real blocks taken back later after all, except where the preview shows its own block by now. */
    private void putBack(@NotNull Column column, @NotNull List<Long> positions) {
        leftOver.addLast(column, positions.stream().filter(position -> !shown.contains(column, position)).toList());
    }

    /**
     * Counts a failure once per tick. After too many in a row the rest of the preview is not sent, which can still be
     * applied; when only real blocks are left, or they fail as often again, those are given up.
     */
    private void fail(@NotNull RuntimeException e) {
        boolean again = failed;
        if (!again) {
            failed = true;
            failures++;
        }
        if (failures < MOST_FAILURES) {
            log.debug("Could not send blocks of a preview to {}, trying again", player.getName(), e);
            return;
        }
        // Each chunk of another region fails on its own.
        log.atLevel(again ? Level.DEBUG : Level.WARN).setCause(e)
                .log("Could not send the blocks of a preview to {}", player.getName());
        if (hasUnsent()) {
            nextChunk = chunks.size();
            nextChange = 0;
            failures = 0;
        } else {
            leftOver.clear();
        }
    }

    /**
     * Adds the next planned blocks. A chunk that is passed over and a block that this server does not know count as
     * one. Returns how many are left, none when it stopped for having looked at enough.
     *
     * @param covered receives where the client still shows a block of an earlier preview
     */
    private int addPlanned(@NotNull World world, int most, @NotNull Map<BlockPosition, BlockData> blocks,
            @NotNull Map<Column, List<Long>> covered) {
        int left = most;
        int look = most * PASSED_OVER_PER_BLOCK;
        while (left > 0 && onShow != null && nextChunk < chunks.size()) {
            ChunkPlan chunk = chunks.get(nextChunk);
            Column column = new Column(chunk.world(), chunk.chunkX(), chunk.chunkZ());
            List<PlannedChange> changes = chunk.changes();
            if (!isLoaded(world, column)) {
                nextChange = changes.size();
                left--;
            }
            while (left > 0 && nextChange < changes.size()) {
                if (changes.get(nextChange++) instanceof PlannedChange.SetBlock block) {
                    left--;
                    writer.blockData(block.state()).ifPresent(data -> {
                        blocks.put(Position.block(block.x(), block.y(), block.z()), data);
                        shown.add(column, block.position());
                        if (leftOver.remove(column, block.position()) || underway.contains(column, block.position())) {
                            covered.computeIfAbsent(column, key -> new ArrayList<>()).add(block.position());
                        }
                    });
                } else if (--look <= 0) {
                    left = 0;
                }
            }
            if (nextChange >= changes.size()) {
                nextChunk++;
                nextChange = 0;
            }
        }
        return left;
    }

    /**
     * Takes positions where a block is left over, and has the real blocks of other threads' chunks read there.
     *
     * @param most      how many to take, together
     * @param elsewhere how many of them may be read elsewhere. Until they arrive, that much less is sent.
     * @param here      receives those the current thread can read
     */
    private void takeReal(@NotNull World world, int most, int elsewhere, @NotNull Map<Column, List<Long>> here) {
        Map<Column, List<Long>> remote = new LinkedHashMap<>();
        int left = most;
        int away = 0;
        // After a failure one chunk at a time, so that a chunk that always fails keeps no other from being sent. Those
        // of other regions are sent one by one anyway.
        while (left > 0 && away < elsewhere && !leftOver.isEmpty() && (failures == 0 || here.isEmpty())) {
            Column column = leftOver.first().orElseThrow();
            if (!isLoaded(world, column)) {
                leftOver.remove(column);
                left--;
            } else if (threads.ownsChunk(world, column.chunkX(), column.chunkZ())) {
                List<Long> positions = leftOver.take(column, left);
                here.put(column, positions);
                left -= positions.size();
            } else {
                List<Long> positions = leftOver.take(column, Math.min(left, elsewhere - away));
                remote.put(column, positions);
                positions.forEach(position -> underway.add(column, position));
                away += positions.size();
                left -= positions.size();
            }
        }
        reading = away;
        remote.forEach((column, positions) -> readElsewhere(world, column, positions));
    }

    private void readElsewhere(@NotNull World world, @NotNull Column column, @NotNull List<Long> positions) {
        int before = taken;
        try {
            threads.runAtChunk(world, column.chunkX(), column.chunkZ(), () -> {
                try {
                    Map<BlockPosition, BlockData> real = isLoaded(world, column)
                            ? writer.current(world, positions) : Map.of();
                    threads.runFor(player, () -> sendRead(world, column, positions, real, before));
                } catch (RuntimeException e) {
                    notRead(column, positions, e);
                    tellWhenOver();
                }
            });
        } catch (RuntimeException e) {
            notRead(column, positions, e);
        }
    }

    private synchronized void notRead(@NotNull Column column, @NotNull List<Long> positions,
            @NotNull RuntimeException e) {
        arrived(column, positions);
        if (!closed) {
            putBack(column, positions);
            fail(e);
            schedule();
        }
    }

    private void arrived(@NotNull Column column, @NotNull List<Long> positions) {
        reading -= positions.size();
        positions.forEach(position -> underway.remove(column, position));
    }

    private void sendRead(@NotNull World world, @NotNull Column column, @NotNull List<Long> positions,
            @NotNull Map<BlockPosition, BlockData> real, int before) {
        synchronized (this) {
            arrived(column, positions);
            if (closed) {
                return;
            }
            if (before != taken) {
                // A preview was applied meanwhile, perhaps to these blocks: they are read again after it.
                putBack(column, positions);
            } else if (player.getWorld().equals(world)) {
                // A preview that came meanwhile may show its own block there by now.
                Map<BlockPosition, BlockData> blocks = new HashMap<>(real);
                blocks.keySet().removeIf(at -> shown.contains(column, BlockPositions.pack(at.blockX(), at.blockY(),
                        at.blockZ())));
                sentSince += blocks.size();
                try {
                    sendBlocks(blocks);
                } catch (RuntimeException e) {
                    putBack(column, positions);
                    fail(e);
                }
            }
            schedule();
        }
        tellWhenOver();
    }

    private void tellWhenOver() {
        if (isOver()) {
            whenOver.run();
        }
    }

    private static boolean isLoaded(@NotNull World world, @NotNull Column column) {
        return world.getName().equals(column.world()) && world.isChunkLoaded(column.chunkX(), column.chunkZ());
    }
}
