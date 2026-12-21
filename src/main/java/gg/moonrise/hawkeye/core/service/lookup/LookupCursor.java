package gg.moonrise.hawkeye.core.service.lookup;

import gg.moonrise.hawkeye.entity.event.StoredEvent;
import java.util.Comparator;
import org.jetbrains.annotations.NotNull;

/**
 * Events sort by descending id, then ascending recorder name; oldest first is the exact reverse (ascending id, then
 * descending recorder name). Different shards may allocate the very same id. A bare id excludes all its ties, as in
 * the public API.
 */
public record LookupCursor(long id, @NotNull String server) {

    /** Newest first: descending id, then ascending recorder name. */
    private static final Comparator<StoredEvent> NEWEST_FIRST = Comparator.comparingLong(StoredEvent::id).reversed()
            .thenComparing(StoredEvent::server);

    public LookupCursor(long id) {
        this(id, "");
    }

    public static @NotNull LookupCursor after(@NotNull StoredEvent event) {
        return new LookupCursor(event.id(), event.server());
    }

    /**
     * The order of a page.
     *
     * @param newestFirst newest first, or oldest first
     * @return the comparator
     */
    public static @NotNull Comparator<StoredEvent> order(boolean newestFirst) {
        return newestFirst ? NEWEST_FIRST : NEWEST_FIRST.reversed();
    }

    /**
     * Whether an event lies beyond this cursor in a page's order; id 0 is no bound.
     *
     * @param event       the event
     * @param newestFirst the page's order
     * @return {@code true} when it does
     */
    public boolean includes(@NotNull StoredEvent event, boolean newestFirst) {
        if (id == 0) {
            return true;
        }
        if (event.id() != id) {
            return newestFirst ? event.id() < id : event.id() > id;
        }
        if (server.isEmpty()) {
            return false;
        }
        int byServer = event.server().compareTo(server);
        return newestFirst ? byServer > 0 : byServer < 0;
    }
}
