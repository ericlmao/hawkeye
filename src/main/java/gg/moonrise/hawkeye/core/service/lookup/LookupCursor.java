package gg.moonrise.hawkeye.core.service.lookup;

import gg.moonrise.hawkeye.entity.event.StoredEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Events sort by descending id, then ascending recorder name. Different shards may allocate the very
 * same id. A bare id excludes all its ties, as in the public API.
 */
public record LookupCursor(long id, @NotNull String server) {

    public LookupCursor(long id) {
        this(id, "");
    }

    public static @NotNull LookupCursor after(@NotNull StoredEvent event) {
        return new LookupCursor(event.id(), event.server());
    }

    public boolean includes(@NotNull StoredEvent event) {
        return id == 0 || event.id() < id
                || (event.id() == id && !server.isEmpty() && event.server().compareTo(server) > 0);
    }
}
