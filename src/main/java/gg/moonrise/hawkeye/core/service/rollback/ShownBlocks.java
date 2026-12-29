package gg.moonrise.hawkeye.core.service.rollback;

import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.TreeMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Positions at which a client shows something else than the world holds, by chunk in the order they were first
 * added. A chunk section costs at most 512 bytes however many of its blocks are in here. Not safe for use by several
 * threads at once.
 */
final class ShownBlocks {

    private static final int SECTION_SHIFT = 4;
    private static final int LOCAL_MASK = 15;
    private static final int Y_SHIFT = 8;
    private static final int Z_SHIFT = 4;

    private final SequencedMap<Column, Map<Integer, BitSet>> columns = new LinkedHashMap<>();

    /**
     * A chunk.
     *
     * @param world  the world name
     * @param chunkX chunk x
     * @param chunkZ chunk z
     */
    record Column(@NotNull String world, int chunkX, int chunkZ) {
    }

    void add(@NotNull Column column, long position) {
        columns.computeIfAbsent(column, key -> new TreeMap<>())
                .computeIfAbsent(section(position), key -> new BitSet())
                .set(index(position));
    }

    /** Adds positions of one chunk and makes it the last one that {@link #first} returns. */
    void addLast(@NotNull Column column, @NotNull List<Long> positions) {
        positions.forEach(position -> add(column, position));
        Map<Integer, BitSet> sections = columns.remove(column);
        if (sections != null) {
            columns.put(column, sections);
        }
    }

    /** Moves everything another set holds into this one. */
    void takeAll(@NotNull ShownBlocks other) {
        other.columns.forEach((column, sections) -> {
            Map<Integer, BitSet> own = columns.putIfAbsent(column, sections);
            if (own != null) {
                sections.forEach((section, blocks) -> own.merge(section, blocks, (kept, added) -> {
                    kept.or(added);
                    return kept;
                }));
            }
        });
        other.columns.clear();
    }

    boolean contains(@NotNull Column column, long position) {
        BitSet blocks = blocks(column, position);
        return blocks != null && blocks.get(index(position));
    }

    /** Takes a position out and returns whether it was in here. */
    boolean remove(@NotNull Column column, long position) {
        BitSet blocks = blocks(column, position);
        if (blocks == null || !blocks.get(index(position))) {
            return false;
        }
        blocks.clear(index(position));
        if (blocks.isEmpty()) {
            Map<Integer, BitSet> sections = columns.get(column);
            sections.remove(section(position));
            if (sections.isEmpty()) {
                columns.remove(column);
            }
        }
        return true;
    }

    void remove(@NotNull Column column) {
        columns.remove(column);
    }

    @NotNull Optional<Column> first() {
        return columns.isEmpty() ? Optional.empty() : Optional.of(columns.firstEntry().getKey());
    }

    /**
     * Takes positions of one chunk out.
     *
     * @param column the chunk
     * @param most   how many at most, at least 1
     * @return the packed positions
     */
    @NotNull List<Long> take(@NotNull Column column, int most) {
        List<Long> taken = new ArrayList<>();
        Map<Integer, BitSet> sections = columns.getOrDefault(column, Map.of());
        Iterator<Map.Entry<Integer, BitSet>> remaining = sections.entrySet().iterator();
        while (remaining.hasNext() && taken.size() < most) {
            Map.Entry<Integer, BitSet> section = remaining.next();
            BitSet blocks = section.getValue();
            int index = blocks.nextSetBit(0);
            while (index >= 0 && taken.size() < most) {
                blocks.clear(index);
                taken.add(BlockPositions.pack((column.chunkX() << SECTION_SHIFT) | index & LOCAL_MASK,
                        (section.getKey() << SECTION_SHIFT) | index >> Y_SHIFT,
                        (column.chunkZ() << SECTION_SHIFT) | index >> Z_SHIFT & LOCAL_MASK));
                index = blocks.nextSetBit(index + 1);
            }
            if (index < 0) {
                remaining.remove();
            }
        }
        if (sections.isEmpty()) {
            columns.remove(column);
        }
        return taken;
    }

    boolean isEmpty() {
        return columns.isEmpty();
    }

    void clear() {
        columns.clear();
    }

    private @Nullable BitSet blocks(@NotNull Column column, long position) {
        Map<Integer, BitSet> sections = columns.get(column);
        return sections == null ? null : sections.get(section(position));
    }

    private static int section(long position) {
        return BlockPositions.y(position) >> SECTION_SHIFT;
    }

    private static int index(long position) {
        return (BlockPositions.y(position) & LOCAL_MASK) << Y_SHIFT
                | (BlockPositions.z(position) & LOCAL_MASK) << Z_SHIFT
                | BlockPositions.x(position) & LOCAL_MASK;
    }
}
