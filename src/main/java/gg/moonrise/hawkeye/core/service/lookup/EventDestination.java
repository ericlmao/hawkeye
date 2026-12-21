package gg.moonrise.hawkeye.core.service.lookup;

import gg.moonrise.hawkeye.entity.event.StoredEvent;
import org.jetbrains.annotations.NotNull;

/** The position's owner, or its scope for display when ownership is unknown. */
public record EventDestination(@NotNull String label, boolean assigned) {

    public static @NotNull EventDestination recorder(@NotNull StoredEvent event) {
        return new EventDestination(event.server(), true);
    }
}
