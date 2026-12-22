package gg.moonrise.hawkeye.core.service.capture.container;

import org.bukkit.block.Block;
import org.bukkit.inventory.Inventory;
import org.jetbrains.annotations.NotNull;

/**
 * Hears that something else than a click is about to change a container (a rollback, the block breaking), so what
 * it moves is not taken for the work of a player who has that container open. Implemented where players' open
 * containers are watched.
 */
public interface OpenContainers {

    /** Nobody has a container open. */
    OpenContainers NONE = new OpenContainers() {
        @Override
        public void beforeChange(@NotNull Inventory inventory) {
        }

        @Override
        public void beforeBreak(@NotNull Block block) {
        }
    };

    /**
     * Records what the viewers did so far, and treats the change that follows as not theirs. Called on the thread
     * that owns the container, right before the change.
     *
     * @param inventory the container's inventory, both halves of a double chest
     */
    void beforeChange(@NotNull Inventory inventory);

    /**
     * {@link #beforeChange} for a block about to go with everything in it. Does nothing for one without an
     * inventory.
     *
     * @param block the block, still in the world
     */
    void beforeBreak(@NotNull Block block);
}
