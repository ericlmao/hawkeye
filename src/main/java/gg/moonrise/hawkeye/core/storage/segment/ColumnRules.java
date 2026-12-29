package gg.moonrise.hawkeye.core.storage.segment;

import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The rules of an {@link EventFilter} that a unit's own columns decide (world, area, actors, actions,
 * types, container types, rolled-back state, and for an item search whether a row has a payload at all), prepared for one segment: per header world index and per palette index
 * the answer of {@link EventFilter}'s rule for that value, so a row costs an array lookup. Only the
 * columns a rule needs are decoded.
 */
public final class ColumnRules {

    private final SegmentHeader header;
    private final EventFilter filter;
    private final int[] worlds;
    private final boolean[] worldWanted;
    private final boolean[] actorWanted;
    private final boolean[] typeWanted;
    /** Indexed by the secondary column: whether the container rule keeps it; {@code null} without the rule. */
    private final boolean[] containerWanted;
    private final boolean actions;
    /** Per action code: whether the filter lists it; {@code null} when the codes are too large for a table. */
    private final boolean[] actionWanted;
    private final int lastWorld;
    private final long lastPosition;
    /** The position ranges, by header world index (-1 for a world the segment does not hold). */
    private final int[] rangeWorlds;
    private final long[] rangeFrom;
    private final long[] rangeTo;
    private final int[] rangeMinLocalX;
    private final int[] rangeMaxLocalX;
    private final boolean bounded;

    /**
     * Prepares the rules.
     *
     * @param header   the segment header
     * @param filter   the filter
     * @param palettes the segment's palettes; required when {@link #needsPalettes} says so
     * @throws IllegalArgumentException when the palettes are needed and missing
     */
    public ColumnRules(@NotNull SegmentHeader header, @NotNull EventFilter filter,
            @NotNull Optional<Palettes> palettes) {
        if (needsPalettes(filter) && palettes.isEmpty()) {
            throw new IllegalArgumentException("the filter names actors or types: the palettes are needed");
        }
        this.header = header;
        this.filter = filter;
        this.worlds = header.worldIds();
        boolean[] wanted = new boolean[worlds.length];
        boolean all = true;
        for (int i = 0; i < worlds.length; i++) {
            wanted[i] = filter.matchesWorld(worlds[i]);
            all &= wanted[i];
        }
        this.worldWanted = filter.hasArea() || all ? null : wanted;
        this.actorWanted = filter.filtersActors() ? actorRule(filter, palettes.orElseThrow().actors()) : null;
        this.typeWanted = filter.filtersTypes() ? typeRule(filter, palettes.orElseThrow().types()) : null;
        this.containerWanted = filter.filtersContainers() ? containerRule(filter, palettes.orElseThrow().types())
                : null;
        this.actions = !filter.actions().isEmpty();
        this.actionWanted = actions ? actionRule(filter) : null;
        int maxWorld = -1;
        long maxPosition = Long.MIN_VALUE;
        List<EventFilter.WorldRange> ranges = filter.positions();
        rangeWorlds = new int[ranges.size()];
        rangeFrom = new long[ranges.size()];
        rangeTo = new long[ranges.size()];
        rangeMinLocalX = new int[ranges.size()];
        rangeMaxLocalX = new int[ranges.size()];
        for (int r = 0; r < ranges.size(); r++) {
            EventFilter.WorldRange range = ranges.get(r);
            int index = indexOf(worlds, range.world());
            if (index > maxWorld || index == maxWorld && range.to() > maxPosition) {
                maxWorld = index;
                maxPosition = range.to();
            }
            rangeWorlds[r] = index;
            rangeFrom[r] = range.from();
            rangeTo[r] = range.to();
            rangeMinLocalX[r] = range.minLocalX();
            rangeMaxLocalX[r] = range.maxLocalX();
        }
        this.lastWorld = maxWorld;
        this.lastPosition = maxPosition;
        this.bounded = filter.bounds().active();
    }

    /**
     * Whether matching a filter's columns needs the palette frame.
     *
     * @param filter the filter
     * @return {@code true} when it names actors, types or container types
     */
    public static boolean needsPalettes(@NotNull EventFilter filter) {
        return filter.filtersActors() || filter.filtersTypes() || filter.filtersContainers();
    }

    /**
     * Whether every row of a segment passes the column rules but the rolled-back one: the filter has no other rule, or
     * only names every world the segment holds.
     *
     * @param header the segment header
     * @param filter the filter
     * @return {@code true} when no column has to be read
     */
    public static boolean keepsEveryRow(@NotNull SegmentHeader header, @NotNull EventFilter filter) {
        return !filter.hasArea() && !needsPalettes(filter) && filter.actions().isEmpty() && !filter.filtersPayloads()
                && Arrays.stream(header.worldIds()).allMatch(filter::matchesWorld);
    }

    /**
     * The rows of a unit whose columns pass every column rule.
     *
     * @param scan       the unit
     * @param rolledBack the segment's ascending rolled-back ordinals
     * @return ascending row numbers within the unit
     * @throws CodecException when a column is corrupt
     */
    public int @NotNull [] match(@NotNull UnitScan scan, int @NotNull [] rolledBack) {
        int rows = scan.rows();
        if (filter.hasArea() && header.unitInfo(scan.unit()).placed()) {
            // Placed rows are sorted by (world index, position): none after the area's last key can match.
            rows = lastWorld < 0 ? 0 : scan.positionsUpTo(lastWorld, lastPosition);
        }
        int[] worldIndexes = worldWanted != null || filter.hasArea() ? scan.worldIndexes() : null;
        long[] positions = filter.hasArea() ? positionsOf(scan) : null;
        boolean tupleRules = actorWanted != null || actions || typeWanted != null || containerWanted != null;
        // A unit with a tuple table answers the actor, action and type rules once per tuple.
        boolean[] tupleWanted = tupleRules && scan.hasTupleTable() ? tupleRule(scan) : null;
        int[] tuples = tupleWanted != null ? scan.rowTuples() : null;
        int[] actorIndexes = actorWanted != null && tuples == null ? scan.actorIndexes() : null;
        int[] actionCodes = actions && tuples == null ? scan.actions() : null;
        int[] subjects = typeWanted != null && tuples == null ? scan.subjects() : null;
        int[] secondaries = containerWanted != null && tuples == null ? scan.secondaries() : null;
        boolean[] withData = filter.needsPayload() ? scan.hasData() : null;
        boolean flags = filter.rollbackState() != RollbackState.ANY;
        int start = scan.start();
        int flagAt = UnitDecoder.firstAtOrAfter(rolledBack, start);
        int[] out = new int[rows];
        int size = 0;
        for (int i = 0; i < rows; i++) {
            if (worldWanted != null && !worldWanted[worldIndexes[i]]
                    || positions != null && !inPositions(worldIndexes[i], positions[i])
                    || tuples != null && !tupleWanted[tuples[i]]
                    || actorIndexes != null && !wanted(actorWanted, actorIndexes[i], "actor")
                    || actionCodes != null && !matchesAction(actionCodes[i])
                    || subjects != null && !wanted(typeWanted, subjects[i], "type")
                    || secondaries != null && !wanted(containerWanted, secondaries[i], "secondary")
                    || withData != null && !withData[i]) {
                continue;
            }
            if (flags) {
                int ordinal = start + i;
                while (flagAt < rolledBack.length && rolledBack[flagAt] < ordinal) {
                    flagAt++;
                }
                if (!filter.matchesRollback(flagAt < rolledBack.length && rolledBack[flagAt] == ordinal)) {
                    continue;
                }
            }
            out[size++] = i;
        }
        return size == out.length ? out : Arrays.copyOf(out, size);
    }

    /** Per tuple of a unit with a tuple table: whether it passes the actor, action and type rules. */
    private boolean @NotNull [] tupleRule(@NotNull UnitScan scan) {
        int[] tupleActors = actorWanted != null ? scan.tupleValues(0) : null;
        int[] tupleActions = actions ? scan.tupleValues(1) : null;
        int[] tupleSubjects = typeWanted != null ? scan.tupleValues(2) : null;
        int[] tupleSecondaries = containerWanted != null ? scan.tupleValues(3) : null;
        int count = scan.tupleCount();
        boolean[] out = new boolean[count];
        for (int t = 0; t < count; t++) {
            out[t] = (tupleActors == null || wanted(actorWanted, tupleActors[t], "actor"))
                    && (tupleActions == null || matchesAction(tupleActions[t]))
                    && (tupleSubjects == null || wanted(typeWanted, tupleSubjects[t], "type"))
                    && (tupleSecondaries == null || wanted(containerWanted, tupleSecondaries[t], "secondary"));
        }
        return out;
    }

    /**
     * {@link EventFilter#inPositions} on primitive arrays, the world given as its header index (the header's
     * world ids are distinct, so the index stands for the id).
     */
    private boolean inPositions(int worldIndex, long position) {
        int localX = (int) ((position >>> 16) & 15);
        boolean inside = false;
        for (int r = 0; r < rangeWorlds.length; r++) {
            if (rangeWorlds[r] == worldIndex && position >= rangeFrom[r] && position <= rangeTo[r]
                    && localX >= rangeMinLocalX[r] && localX <= rangeMaxLocalX[r]) {
                inside = true;
                break;
            }
        }
        if (!inside || !bounded) {
            return inside;
        }
        EventFilter.Bounds bounds = filter.bounds();
        int y = BlockPositions.y(position);
        int z = BlockPositions.z(position);
        return y >= bounds.minY() && y <= bounds.maxY() && z >= bounds.minZ() && z <= bounds.maxZ();
    }

    /** {@link EventFilter#matchesAction} without boxing the code. */
    private boolean matchesAction(int code) {
        if (actionWanted == null) {
            return filter.matchesAction(code);
        }
        return code >= 0 && code < actionWanted.length && actionWanted[code];
    }

    /** Per action code up to the largest listed: whether it is listed; {@code null} above 1,024. */
    private static boolean @Nullable [] actionRule(@NotNull EventFilter filter) {
        int max = -1;
        for (int code : filter.actions()) {
            max = Math.max(max, code);
        }
        if (max >= 1_024) {
            return null;
        }
        boolean[] wanted = new boolean[max + 1];
        for (int code : filter.actions()) {
            if (code >= 0) {
                wanted[code] = true;
            }
        }
        return wanted;
    }

    /** The positions array; for a placed unit only the rows up to the area's last key are filled. */
    private long @NotNull [] positionsOf(@NotNull UnitScan scan) {
        return header.unitInfo(scan.unit()).placed() ? scan.decodedPositions() : scan.positions();
    }

    private static int indexOf(int @NotNull [] values, int value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == value) {
                return i;
            }
        }
        return -1;
    }

    private static boolean wanted(boolean @NotNull [] rule, int index, @NotNull String what) {
        if (index >= rule.length) {
            throw new CodecException(what + " index " + index + " out of " + rule.length);
        }
        return rule[index];
    }

    private static boolean @NotNull [] actorRule(@NotNull EventFilter filter, int @NotNull [] palette) {
        boolean[] wanted = new boolean[palette.length];
        for (int i = 0; i < palette.length; i++) {
            wanted[i] = filter.matchesActor(palette[i]);
        }
        return wanted;
    }

    /** Indexed by the secondary column: 0 is no type, {@code i + 1} is palette entry {@code i}. */
    private static boolean @NotNull [] containerRule(@NotNull EventFilter filter, int @NotNull [] palette) {
        boolean[] wanted = new boolean[palette.length + 1];
        wanted[0] = filter.matchesContainer(0);
        for (int i = 0; i < palette.length; i++) {
            wanted[i + 1] = filter.matchesContainer(palette[i]);
        }
        return wanted;
    }

    /** Indexed by the subject column: 0 is no type, {@code i + 1} is palette entry {@code i}. */
    private static boolean @NotNull [] typeRule(@NotNull EventFilter filter, int @NotNull [] palette) {
        boolean[] wanted = new boolean[palette.length + 1];
        wanted[0] = filter.matchesType(0);
        for (int i = 0; i < palette.length; i++) {
            wanted[i + 1] = filter.matchesType(palette[i]);
        }
        return wanted;
    }
}
