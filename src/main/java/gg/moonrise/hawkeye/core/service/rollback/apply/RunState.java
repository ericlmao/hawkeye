package gg.moonrise.hawkeye.core.service.rollback.apply;

import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.entity.payload.Payload;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * What the changes of one run have to know of each other, for as long as it runs. Used by several region threads at
 * once on Folia, each for the blocks it owns and their neighbours.
 */
@RequiredArgsConstructor
public final class RunState {

    private final @NotNull UndoLimits limits;
    private final Map<Place, List<Carried>> carried = new ConcurrentHashMap<>();
    private final Map<Place, List<Payload.Slot>> restored = new ConcurrentHashMap<>();

    /**
     * Where undoing the run must differ from its events.
     *
     * @return the limits, filled while the run goes on
     */
    @NotNull UndoLimits limits() {
        return limits;
    }

    /**
     * Keeps items that have no room in a container that is replaced next: they go where the rest of it goes, or an
     * open event would later put them into the container that comes back.
     *
     * @param block the container
     * @param items the items and their events
     */
    void carry(@NotNull Block block, @NotNull Carried items) {
        carried.computeIfAbsent(Place.of(block), place -> new ArrayList<>()).add(items);
    }

    /**
     * Hands over what was kept for a block.
     *
     * @param block the block about to be replaced
     * @return the items, none the second time
     */
    @NotNull List<Carried> takeCarried(@NotNull Block block) {
        List<Carried> items = carried.isEmpty() ? null : carried.remove(Place.of(block));
        return items == null ? List.of() : items;
    }

    /**
     * Notes the recorded items put back into half of a double chest.
     *
     * @param half     the half
     * @param contents its recorded slots
     */
    void restored(@NotNull Block half, @NotNull List<Payload.Slot> contents) {
        restored.put(Place.of(half), contents);
    }

    /**
     * How much of a kind of item this run put back into a half: that is not what is missing from the other half.
     *
     * @param half the half
     * @param kind the kind of item
     * @return the amount
     */
    int restored(@NotNull Block half, @NotNull ItemStack kind) {
        return restored.isEmpty() ? 0 : restored.getOrDefault(Place.of(half), List.of()).stream()
                .map(slot -> BlockInventories.item(half, slot)).filter(kind::isSimilar)
                .mapToInt(ItemStack::getAmount).sum();
    }

    /**
     * Items on their way out of a container.
     *
     * @param kind   the kind of item
     * @param amount how many
     * @param events the events they belong to, settled once the items are somewhere
     */
    record Carried(@NotNull ItemStack kind, int amount, @NotNull List<Long> events) {
    }

    private record Place(@NotNull UUID world, int x, int y, int z) {

        private static @NotNull Place of(@NotNull Block block) {
            return new Place(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }
    }
}
