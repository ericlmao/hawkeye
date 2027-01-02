package gg.moonrise.hawkeye.core.storage.archive;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * The rows that a read of every match has found so far, and whether there are more than its caller can use: then the
 * read ends. An event can come twice, from the hot table and from a segment it was packed into since, or from two
 * segments of which one replaced the other. It counts once.
 */
@RequiredArgsConstructor
public final class FoundRows {

    /** Fewer rows than this are sorted in well under a millisecond either way. */
    private static final int MANY = 4_096;

    /** Rows whose ids rise or fall for this long are merged about as fast as they are sorted by bytes. */
    private static final int LONG_RUN = 1_024;

    /** When no more than one row in so many lies outside such runs, all of them are merged. */
    private static final int SCATTERED_PART = 8;

    /** What sorting by bytes needs for a row at most, until it has ended. */
    private static final long BYTES_PER_ROW = 24;

    /** The most it may need: this part of the heap, and never more than the megabytes below. Merging needs far less. */
    private static final long HEAP_PART = 32;
    private static final long MOST_BYTES = 64L * 1024 * 1024;

    private final long most;
    private final @NotNull List<EventRow> rows = new ArrayList<>();
    /** Whether an event can be among them twice. */
    private boolean repeated;
    private boolean tooMany;

    /**
     * Adds a row of the hot table, unless there are too many already. A read of that table returns an event once.
     *
     * @param row the row
     * @return whether the read should go on
     */
    public boolean add(@NotNull EventRow row) {
        if (tooMany) {
            return false;
        }
        rows.add(row);
        return roomLeft();
    }

    /**
     * Adds rows of a segment, unless there are too many already.
     *
     * @param more the rows
     * @return whether the read should go on
     */
    public boolean addAll(@NotNull List<EventRow> more) {
        if (tooMany) {
            return false;
        }
        repeated = true;
        rows.addAll(more);
        return roomLeft();
    }

    private boolean roomLeft() {
        if (rows.size() > most && repeated) {
            // Only now is it worth finding those that came twice.
            sorted();
        }
        tooMany = rows.size() > most;
        return !tooMany;
    }

    /**
     * Whether more events were found than asked for.
     *
     * @return {@code true} when the read ended early
     */
    public boolean tooMany() {
        return tooMany;
    }

    /**
     * What was found.
     *
     * @return the rows as they came
     */
    public @NotNull List<EventRow> rows() {
        return rows;
    }

    /**
     * What was found, each event once.
     *
     * @return the rows, oldest first
     */
    public @NotNull List<EventRow> sorted() {
        if (fits(rows.size()) && scattered(rows)) {
            sortByBytes(rows);
        } else {
            rows.sort(Comparator.comparingLong(EventRow::id));
        }
        dropDuplicates(rows);
        return rows;
    }

    /** Whether so many rows are worth sorting by bytes, and leave the heap enough room for it. */
    private static boolean fits(int size) {
        return size >= MANY
                && size * BYTES_PER_ROW <= Math.min(MOST_BYTES, Runtime.getRuntime().maxMemory() / HEAP_PART);
    }

    /**
     * Whether many of the rows are in no order: an area is read by position, which scatters the ids. The newest page
     * and what the archive adds are long runs, before and after those, and merging needs only one look at them.
     */
    private static boolean scattered(@NotNull List<EventRow> rows) {
        int most = rows.size() / SCATTERED_PART;
        int scattered = 0;
        int start = 0;
        boolean rising = true;
        long previous = rows.getFirst().id();
        for (int i = 1; i < rows.size(); i++) {
            long id = rows.get(i).id();
            if (id != previous && (id > previous) != rising) {
                rising = !rising;
                if (i - start < LONG_RUN) {
                    scattered += i - start;
                    if (scattered > most) {
                        return true;
                    }
                }
                start = i;
            }
            previous = id;
        }
        return false;
    }

    /**
     * Sorts by id, equal ones staying in their order: a radix sort by one byte after another, the lowest first. A
     * comparison of two rows waits for memory twice, and a hundred thousand rows need two million. This looks at each
     * id once and then only at arrays of {@link #BYTES_PER_ROW} a row.
     */
    private static void sortByBytes(@NotNull List<EventRow> rows) {
        EventRow[] found = rows.toArray(EventRow[]::new);
        long[] ids = new long[found.length];
        int[] order = new int[found.length];
        long differing = 0;
        for (int i = 0; i < found.length; i++) {
            // With the sign turned round, the bytes of a negative id are lower than those of any other.
            ids[i] = found[i].id() ^ Long.MIN_VALUE;
            order[i] = i;
            differing |= ids[i] ^ ids[0];
        }
        int[] sorted = new int[found.length];
        for (int shift = 0; shift < Long.SIZE; shift += Byte.SIZE) {
            if ((differing >>> shift & 0xFF) == 0) {
                continue;
            }
            // Where the next row with each value of this byte goes.
            int[] next = new int[257];
            for (long id : ids) {
                next[(int) (id >>> shift & 0xFF) + 1]++;
            }
            for (int value = 1; value < next.length; value++) {
                next[value] += next[value - 1];
            }
            for (int row : order) {
                sorted[next[(int) (ids[row] >>> shift & 0xFF)]++] = row;
            }
            int[] swapped = order;
            order = sorted;
            sorted = swapped;
        }
        for (int i = 0; i < found.length; i++) {
            rows.set(i, found[order[i]]);
        }
    }

    /**
     * Drops the second of two equal ids.
     *
     * @param sorted the rows, ordered by id in either direction
     */
    public static void dropDuplicates(@NotNull List<EventRow> sorted) {
        long[] previous = {-1};
        sorted.removeIf(row -> {
            boolean again = row.id() == previous[0];
            previous[0] = row.id();
            return again;
        });
    }
}
