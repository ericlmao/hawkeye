package gg.moonrise.hawkeye.core.service.rollback.plan;

import org.jetbrains.annotations.NotNull;

/**
 * Tells the planner which block states hold items (a chest, a furnace, a lectern, a jukebox), so it knows when
 * a container came to stand at a position and when it went.
 */
@FunctionalInterface
public interface ItemBlocks {

    /**
     * Whether a block holds items.
     *
     * @param state a block state ({@code minecraft:barrel[facing=up,open=false]})
     * @return {@code false} for a block without an inventory and for a state this server does not know
     */
    boolean holdsItems(@NotNull String state);
}
