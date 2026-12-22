package gg.moonrise.hawkeye.core.service.rollback;

import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.util.Arrays;
import java.util.Collection;
import java.util.function.LongPredicate;
import org.jetbrains.annotations.NotNull;

/**
 * The events an operation is about: those of a preview, or those an operation changed, for undo. Kept as plain
 * numbers, since a large rollback has a million of them.
 */
public final class EventIdSet {

    private final long @NotNull [] sorted;

    private EventIdSet(long @NotNull [] sorted) {
        this.sorted = sorted;
    }

    /**
     * Copies some ids.
     *
     * @param ids the event ids, in any order, each once
     * @return the set
     */
    public static @NotNull EventIdSet of(@NotNull Collection<Long> ids) {
        return new EventIdSet(ids.stream().mapToLong(Long::longValue).sorted().toArray());
    }

    /**
     * Whether an event is one of them.
     *
     * @param id the event id
     * @return {@code true} when it is
     */
    public boolean contains(long id) {
        return Arrays.binarySearch(sorted, id) >= 0;
    }

    /**
     * The ids that pass a test.
     *
     * @param test the test
     * @return a set of those
     */
    public @NotNull EventIdSet filter(@NotNull LongPredicate test) {
        return new EventIdSet(Arrays.stream(sorted).filter(test).toArray());
    }

    /**
     * How many there are.
     *
     * @return the count
     */
    public int size() {
        return sorted.length;
    }

    /**
     * The time they span, so a query for them reads no more than it has to.
     *
     * @return the window
     */
    public @NotNull TimeWindow window() {
        return sorted.length == 0 ? TimeWindow.ALL : new TimeWindow(EventIds.epochMillis(sorted[0]),
                EventIds.epochMillis(sorted[sorted.length - 1]));
    }
}
