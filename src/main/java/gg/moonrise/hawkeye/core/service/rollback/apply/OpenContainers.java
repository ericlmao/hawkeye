package gg.moonrise.hawkeye.core.service.rollback.apply;

import org.bukkit.inventory.Inventory;
import org.jetbrains.annotations.NotNull;

/**
 * Hears that a rollback is about to change a container, so what it moves is not taken for the work of a player
 * who has that container open. Implemented where players' open containers are watched.
 */
@FunctionalInterface
public interface OpenContainers {

    /** Nobody has a container open. */
    OpenContainers NONE = inventory -> {
    };

    /**
     * Records what the viewers did so far, and treats the change that follows as not theirs. Called on the thread
     * that owns the container, right before the change.
     *
     * @param inventory the container's inventory, both halves of a double chest
     */
    void beforeChange(@NotNull Inventory inventory);
}
