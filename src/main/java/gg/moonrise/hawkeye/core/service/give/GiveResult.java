package gg.moonrise.hawkeye.core.service.give;

import gg.moonrise.hawkeye.core.service.lookup.LookupOutcome;
import org.jetbrains.annotations.NotNull;

/** Outcome of {@link ItemGiveService#give}. */
public sealed interface GiveResult {

    /**
     * The player has the item: in their inventory, and at their feet for what did not fit.
     *
     * @param material the item's namespaced material ({@code minecraft:spruce_fence})
     * @param amount   how many were given
     */
    record Given(@NotNull String material, int amount) implements GiveResult {
    }

    /** No event has that id, or the event moved no item. */
    record NoItem() implements GiveResult {
    }

    /** The event's item cannot be built on this server: an unknown material or unreadable item data. */
    record Unreadable() implements GiveResult {
    }

    /**
     * The event could not be read.
     *
     * @param problem why
     */
    record Unavailable(@NotNull LookupOutcome.Problem problem) implements GiveResult {
    }
}
