package gg.moonrise.hawkeye.core.storage.index;

import gg.moonrise.hawkeye.core.storage.index.place.IdRuns;
import java.util.Map;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What the segment index says a read has to look at ({@link SegmentIndex#readPlan}): the segments, when it
 * narrows the filter at all, and for some of them only some units (from the item text part,
 * {@link TextRow}).
 */
public final class ReadPlan {

    private static final ReadPlan EVERYTHING = new ReadPlan(null, Map.of());

    private final @Nullable IdRuns segments;
    private final Map<Long, Long> units;

    private ReadPlan(@Nullable IdRuns segments, @NotNull Map<Long, Long> units) {
        this.segments = segments;
        this.units = Map.copyOf(units);
    }

    /**
     * A plan that narrows nothing: every candidate segment's header decides.
     *
     * @return the plan
     */
    public static @NotNull ReadPlan everything() {
        return EVERYTHING;
    }

    /**
     * A plan naming segments.
     *
     * @param segments the segment ids (some may no longer exist)
     * @param units    per segment, the units that can hold a match; a segment not listed may match in any
     * @return the plan
     */
    public static @NotNull ReadPlan of(@NotNull IdRuns segments, @NotNull Map<Long, Long> units) {
        return new ReadPlan(segments, units);
    }

    /**
     * The segments, when the index narrows the read.
     *
     * @return the segment ids, or empty when every segment is a candidate
     */
    public @NotNull Optional<IdRuns> segments() {
        return Optional.ofNullable(segments);
    }

    /**
     * The units of a segment that can hold a match.
     *
     * @param segment the segment id
     * @return a mask of {@link TextGrams#unitBit}s, or {@link TextRow#EVERY_UNIT}
     */
    public long units(long segment) {
        return units.getOrDefault(segment, TextRow.EVERY_UNIT);
    }
}
