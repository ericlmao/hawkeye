package gg.moonrise.hawkeye.integration.worldedit;

import com.fastasyncworldedit.core.nbt.FaweCompoundTag;
import com.fastasyncworldedit.core.queue.IBlocks;
import com.fastasyncworldedit.core.queue.IChunkGet;
import com.fastasyncworldedit.core.queue.IChunkSet;
import com.sk89q.worldedit.world.block.BlockState;
import gg.moonrise.hawkeye.core.service.capture.edit.EditLog;
import gg.moonrise.hawkeye.core.service.capture.edit.EditedBlock;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedEdit;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.enginehub.linbus.tree.LinCompoundTag;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What a FastAsyncWorldEdit edit sets in one chunk, copied while FastAsyncWorldEdit holds the chunk: the blocks and
 * block entities it changes, before and after, and the time. The writer makes the events from it, a section at a
 * time. Only what changes is kept: an edit that sets one block here and there would otherwise hold whole sections for
 * them, and the queue counts blocks.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class ChunkCopy implements QueuedEdit {

    /** The value of a block a chunk leaves as it is. */
    private static final char UNTOUCHED = 0;
    /** The state behind a block value of 0 in the world. */
    private static final char AIR = 1;
    private static final int SECTION_BLOCKS = 4096;

    private final @NotNull EditLog edit;
    private final @NotNull EditedBlocks states;
    private final int minX;
    private final int minZ;
    private final long stamp;
    private final @NotNull Consumer<Throwable> failed;
    private final Deque<Section> sections = new ArrayDeque<>();
    private final Map<Integer, LinCompoundTag> tilesBefore = new HashMap<>();
    private final Map<Integer, LinCompoundTag> tilesAfter = new HashMap<>();
    private int blocks;

    /**
     * Copies what is about to be set.
     *
     * @param edit   the edit's log
     * @param states the known block states
     * @param minX   the chunk's lowest block x
     * @param minZ   the chunk's lowest block z
     * @param get    the chunk as it is
     * @param set    what is set in it
     * @param failed told when a block cannot be recorded
     * @return the copy
     */
    static @NotNull ChunkCopy of(@NotNull EditLog edit, @NotNull EditedBlocks states, int minX, int minZ,
            @NotNull IChunkGet get, @NotNull IChunkSet set, @NotNull Consumer<Throwable> failed) {
        ChunkCopy copy = new ChunkCopy(edit, states, minX, minZ, edit.stamp(), failed);
        Map<Integer, FaweCompoundTag> tilesBefore = tiles(get);
        Map<Integer, FaweCompoundTag> tilesAfter = tiles(set);
        // A mask keeps a block but not the data that was to go with it: that is loaded into the block left there.
        Set<Integer> reloaded = new HashSet<>(tilesAfter.keySet());
        reloaded.retainAll(tilesBefore.keySet());
        for (int layer = get.getMinSectionPosition(); layer <= get.getMaxSectionPosition(); layer++) {
            char[] after = set.hasSection(layer) ? set.loadIfPresent(layer) : null;
            if (after == null && touches(reloaded, layer)) {
                after = new char[SECTION_BLOCKS];
            }
            if (after != null) {
                copy.add(layer, get.load(layer), after, tilesBefore, tilesAfter);
            }
        }
        return copy;
    }

    private void add(int layer, char @Nullable [] before, char @NotNull [] after,
            @NotNull Map<Integer, FaweCompoundTag> oldTiles, @NotNull Map<Integer, FaweCompoundTag> newTiles) {
        short[] places = new short[SECTION_BLOCKS];
        char[] from = new char[SECTION_BLOCKS];
        char[] to = new char[SECTION_BLOCKS];
        int changed = 0;
        for (int index = 0; index < SECTION_BLOCKS; index++) {
            int place = place(layer, index);
            if (after[index] == UNTOUCHED && (oldTiles.isEmpty() || newTiles.isEmpty()
                    || !oldTiles.containsKey(place) || !newTiles.containsKey(place))) {
                continue;
            }
            // Read now: a block entity in the world gives its NBT as it is when asked. Setting a block replaces its
            // block entity, also when the state stays the same.
            boolean held = copy(oldTiles, tilesBefore, place) | copy(newTiles, tilesAfter, place);
            char old = before == null || before[index] == UNTOUCHED ? AIR : before[index];
            char now = after[index] == UNTOUCHED ? old : after[index];
            if (held || now != old) {
                places[changed] = (short) index;
                from[changed] = old;
                to[changed++] = now;
            }
        }
        if (changed > 0) {
            sections.add(new Section(layer, Arrays.copyOf(places, changed), Arrays.copyOf(from, changed),
                    Arrays.copyOf(to, changed)));
            blocks += changed;
        }
    }

    private static boolean touches(@NotNull Set<Integer> places, int layer) {
        return !places.isEmpty() && places.stream().anyMatch(place -> place >> 12 == layer);
    }

    private static boolean copy(@NotNull Map<Integer, FaweCompoundTag> tiles,
            @NotNull Map<Integer, LinCompoundTag> to, int place) {
        FaweCompoundTag tile = tiles.isEmpty() ? null : tiles.get(place);
        if (tile == null) {
            return false;
        }
        to.put(place, tile.linTag());
        return true;
    }

    @Override
    public int blocks() {
        return blocks;
    }

    @Override
    public int left() {
        return sections.stream().mapToInt(section -> section.places().length).sum();
    }

    @Override
    public boolean take(@NotNull List<PendingEvent> events) {
        Section section = sections.poll();
        if (section != null) {
            for (int i = 0; i < section.places().length; i++) {
                addEvents(section, i, events);
            }
        }
        return !sections.isEmpty();
    }

    private void addEvents(@NotNull Section section, int i, @NotNull List<PendingEvent> events) {
        int index = section.places()[i];
        int place = place(section.layer(), index);
        try {
            EditedBlock before = block(section.from()[i], tilesBefore.get(place));
            EditedBlock after = block(section.to()[i], tilesAfter.get(place));
            events.addAll(edit.change(stamp, minX + (index & 15), place >> 8, minZ + (index >> 4 & 15), before,
                    after));
        } catch (RuntimeException | LinkageError e) {
            failed.accept(e);
        }
    }

    private @NotNull EditedBlock block(char state, @Nullable LinCompoundTag tile) {
        return states.holding(states.of(BlockState.getFromOrdinal(state)), tile);
    }

    /** A chunk's block entities by their place in it; their positions may be in the world or in the chunk. */
    private static @NotNull Map<Integer, FaweCompoundTag> tiles(@NotNull IBlocks blocks) {
        Map<Integer, FaweCompoundTag> tiles = new HashMap<>();
        blocks.tiles().forEach((position, tile) ->
                tiles.put(position.y() << 8 | (position.z() & 15) << 4 | position.x() & 15, tile));
        return tiles;
    }

    /** A block's place in the chunk: its height above the lowest 8 bits, which count through the layer. */
    private static int place(int layer, int index) {
        return (layer << 4) + (index >> 8) << 8 | index & 0xFF;
    }

    /**
     * The blocks of a section that change.
     *
     * @param layer  its height in sections
     * @param places their places in the section
     * @param from   their states before
     * @param to     their states after
     */
    private record Section(int layer, short @NotNull [] places, char @NotNull [] from, char @NotNull [] to) {
    }
}
