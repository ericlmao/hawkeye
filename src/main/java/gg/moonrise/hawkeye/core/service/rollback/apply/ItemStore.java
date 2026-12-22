package gg.moonrise.hawkeye.core.service.rollback.apply;

import gg.moonrise.hawkeye.core.service.capture.container.OpenContainers;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * Something at a block position that items go into and come out of: a block's inventory, a jukebox, or the
 * frames, stands and chest carriers standing there. Use it only on the thread that owns the block, and only
 * for the change at hand: it reads the live world.
 */
interface ItemStore {

    /**
     * How many items like this one it holds.
     *
     * @param kind the item, any amount
     * @return the count
     */
    int count(@NotNull ItemStack kind);

    /**
     * How many more items like this one it takes.
     *
     * @param kind   the item, any amount
     * @param wanted stop counting here
     * @return the room, at most {@code wanted}
     */
    int room(@NotNull ItemStack kind, int wanted);

    /**
     * Puts items in ({@code delta > 0}) or takes them out ({@code delta < 0}), as many as possible.
     *
     * @param kind  the item, any amount
     * @param delta how many
     * @return how many moved
     */
    int move(@NotNull ItemStack kind, int delta);

    /** Called right before items move, so players looking at them are not taken for the mover. */
    default void beforeChange(@NotNull OpenContainers viewers) {
    }
}
