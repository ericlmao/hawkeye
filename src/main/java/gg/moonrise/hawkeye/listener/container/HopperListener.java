package gg.moonrise.hawkeye.listener.container;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.config.file.LogCategory;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.capture.container.ContainerLocations;
import gg.moonrise.hawkeye.core.service.capture.container.InventorySpace;
import gg.moonrise.hawkeye.core.service.capture.container.TransferSpace;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * Automatic transfers ({@link LogCategory#HOPPERS}, off by default): an item a hopper, hopper minecart
 * or dropper moves is a withdrawal at the source container and a deposit at the destination container
 * ({@link ContainerLocations}: a minecart's end is its block), by {@link Actors#HOPPER} or
 * {@link Actors#DISPENSER}, counting only what the destination takes. A ground item a hopper or hopper
 * minecart picks up is a deposit at the hopper (the minecart's block) by {@link Actors#HOPPER}, counting only
 * what fits. These events are among the busiest on a server, so the global switch is read before anything else.
 */
@SpringComponent
@RequiredArgsConstructor
public final class HopperListener implements Listener {

    private final @NotNull EventRecorder recorder;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull ServerThreads threads;

    /**
     * Records both ends of a transfer, counting only what fits in the destination. The event fires before the item
     * moves, also for a try that moves nothing: a hopper minecart pulls every tick without checking that it is full,
     * and the server fires the event for every slot of the container above it, so a full minecart under a chest of
     * unstackable items made two events per slot per tick for items that never moved. A hopper does not ask either
     * whether the block it faces takes the item ({@link TransferSpace}): one that holds a shulker box against another
     * shulker box tries for ever. Only a brewing stand itself knows some items, so those are recorded once they are
     * in it.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(@NotNull InventoryMoveItemEvent event) {
        if (!configProvider.get().logging().enabled(LogCategory.HOPPERS)) {
            return;
        }
        Optional<Location> source = ContainerLocations.of(event.getSource());
        Optional<Location> destination = ContainerLocations.of(event.getDestination());
        Optional<Location> any = source.or(() -> destination);
        if (any.isEmpty() || any.get().getWorld() == null
                || !recorder.enabled(LogCategory.HOPPERS, any.get().getWorld())) {
            return;
        }
        ItemStack item = event.getItem();
        Actor actor = event.getInitiator().getType() == InventoryType.DROPPER ? Actors.DISPENSER : Actors.HOPPER;
        int moved = TransferSpace.room(event.getInitiator(), event.getDestination(), item);
        if (moved > 0) {
            recorder.transfer(actor, source.orElse(null), destination.orElse(null), item, moved);
            return;
        }
        int possible = TransferSpace.possibleRoom(event.getInitiator(), event.getDestination(), item);
        if (possible > 0) {
            whenArrived(event, destination.orElse(any.get()), item.clone(), possible,
                    arrived -> recorder.transfer(actor, source.orElse(null), destination.orElse(null), arrived,
                            arrived.getAmount()));
        }
    }

    /** Looks a tick later whether the item is there. A stand needs far longer to brew with it. */
    private void whenArrived(@NotNull InventoryMoveItemEvent event, @NotNull Location location,
            @NotNull ItemStack item, int possible, @NotNull Consumer<ItemStack> record) {
        Inventory initiator = event.getInitiator();
        Inventory stand = event.getDestination();
        int before = TransferSpace.heldInReach(initiator, stand, item);
        threads.runAtChunk(location.getWorld(), location.getBlockX() >> 4, location.getBlockZ() >> 4, () -> {
            int arrived = Math.min(possible, TransferSpace.heldInReach(initiator, stand, item) - before);
            if (arrived > 0) {
                item.setAmount(arrived);
                record.accept(item);
            }
        });
    }

    /**
     * Records a ground item a hopper or hopper minecart picks up. The event fires before the item
     * moves, and the hopper takes only what fits (it retries every tick while nothing fits), so only
     * that part is recorded.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(@NotNull InventoryPickupItemEvent event) {
        if (!configProvider.get().logging().enabled(LogCategory.HOPPERS)) {
            return;
        }
        Inventory inventory = event.getInventory();
        Optional<Location> hopper = ContainerLocations.of(inventory);
        if (hopper.isEmpty() || hopper.get().getWorld() == null
                || !recorder.enabled(LogCategory.HOPPERS, hopper.get().getWorld())) {
            return;
        }
        ItemStack item = event.getItem().getItemStack();
        int moved = InventorySpace.room(inventory, item);
        if (moved > 0) {
            recorder.container(Action.CONTAINER_DEPOSIT, Actors.HOPPER, hopper.get(), item, moved);
        }
    }
}
