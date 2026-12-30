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
        rows.sort(Comparator.comparingLong(EventRow::id));
        dropDuplicates(rows);
        return rows;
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
