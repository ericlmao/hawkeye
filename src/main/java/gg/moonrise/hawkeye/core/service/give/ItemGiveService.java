package gg.moonrise.hawkeye.core.service.give;

import gg.moonrise.hawkeye.core.service.lookup.LookupOutcome;
import gg.moonrise.hawkeye.core.service.lookup.LookupService;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Gives a player the item an event moved ({@code /hawkeye give}): the stack a drop, pickup or container
 * transaction recorded, built again from the event's material, amount and item data. The event is read by
 * its id on the query pool; the item is built and handed over on the player's own thread.
 *
 * <p>An id is unique in its shard only (the node id is a server's registration number there), so an event of
 * another server is addressed by id and server name: the read then covers that server's shard and world scope
 * instead of this server's, and only an event that server recorded is given.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class ItemGiveService {

    /**
     * The most stacks one event gives: a full inventory. An imported or damaged row can claim any amount, and
     * what does not fit is dropped into the world.
     */
    public static final int MAX_STACKS = 36;

    private final @NotNull LookupService lookupService;
    private final @NotNull ServerThreads threads;

    /**
     * Gives a player the item of an event.
     *
     * @param player  who gets it
     * @param id      the event's id
     * @param server  the name of the server that recorded the event, or {@code null} for whichever server's
     *                event this server's own world scope holds under that id
     * @param network whether the player may read other servers ({@code hawkeye.network}); without it only
     *                this server's world scope is read, which also holds its imported history
     * @return the outcome; never completed when the player leaves before the item is handed over
     */
    public @NotNull CompletableFuture<GiveResult> give(@NotNull Player player, long id, @Nullable String server,
            boolean network) {
        if (id <= 0 || id == Long.MAX_VALUE) {
            return CompletableFuture.completedFuture(new GiveResult.NoItem());
        }
        ServerScope scope = server != null && network ? new ServerScope.Named(Set.of(server))
                : new ServerScope.Local();
        CompletableFuture<GiveResult> result = new CompletableFuture<>();
        // The newest event below id + 1 is the event itself, when it exists.
        lookupService.page(at(id, scope), id + 1, 1).whenComplete((outcome, error) -> {
            if (error != null) {
                log.error("Could not read event {} to give its item", id, error);
                result.complete(failed(reason(error)));
                return;
            }
            switch (outcome) {
                case LookupOutcome.Page page -> page.events().stream()
                        .filter(event -> event.id() == id && (server == null || event.server().equals(server)))
                        .findFirst()
                        .ifPresentOrElse(event -> hand(player, event, result), () -> result.complete(missing(page)));
                case LookupOutcome.Count count -> result.complete(new GiveResult.NoItem());
                case LookupOutcome.Problem problem -> result.complete(new GiveResult.Unavailable(problem));
            }
        });
        return result;
    }

    /** The scope's events in the millisecond the id was made in. */
    private static @NotNull LookupQuery at(long id, @NotNull ServerScope scope) {
        long millis = EventIds.epochMillis(id);
        return new LookupQuery(scope, new Area.Everywhere(), new TimeWindow(millis, millis), Set.of(), Set.of(),
                Set.of(), Set.of(), Set.of(), RollbackState.ANY);
    }

    /** No event matched: there is none, unless a shard that may hold it could not be read. */
    private static @NotNull GiveResult missing(@NotNull LookupOutcome.Page page) {
        return page.warnings().stream().findFirst()
                .map(warning -> failed(warning.shard() + ": " + warning.reason()))
                .orElseGet(GiveResult.NoItem::new);
    }

    /** Hands the event's item over on the player's thread and completes the result there. */
    private void hand(@NotNull Player player, @NotNull StoredEvent event, @NotNull CompletableFuture<GiveResult> result) {
        if (!event.hasItem()) {
            result.complete(new GiveResult.NoItem());
            return;
        }
        threads.runFor(player, () -> {
            try {
                result.complete(hand(player, event));
            } catch (RuntimeException e) {
                log.error("Could not give {} the item of event {}", player.getName(), event.id(), e);
                result.complete(failed(reason(e)));
            }
        });
    }

    private static @NotNull GiveResult failed(@NotNull String reason) {
        return new GiveResult.Unavailable(new LookupOutcome.Failed(reason));
    }

    private static @NotNull String reason(@NotNull Throwable error) {
        return Objects.requireNonNullElse(error.getMessage(), error.getClass().getSimpleName());
    }

    /** Builds the event's stacks and hands them over; on the player's thread. */
    private @NotNull GiveResult hand(@NotNull Player player, @NotNull StoredEvent event) {
        Optional<ItemStack> built = item(event);
        if (built.isEmpty()) {
            return new GiveResult.Unreadable();
        }
        ItemStack one = built.get();
        int stackSize = Math.max(1, one.getMaxStackSize());
        int amount = (int) Math.min(event.amount(), (long) MAX_STACKS * stackSize);
        List<ItemStack> stacks = new ArrayList<>();
        for (int left = amount; left > 0; left -= stackSize) {
            ItemStack stack = one.clone();
            stack.setAmount(Math.min(left, stackSize));
            stacks.add(stack);
        }
        player.getInventory().addItem(stacks.toArray(ItemStack[]::new)).values()
                .forEach(rest -> player.getWorld().dropItem(player.getLocation(), rest));
        log.info("{} gave themselves {}x {} from event {}", player.getName(), amount, event.subject(), event.id());
        return new GiveResult.Given(event.subject(), amount);
    }

    /** One of the event's item, or empty when this server cannot build it. */
    private static @NotNull Optional<ItemStack> item(@NotNull StoredEvent event) {
        try {
            Optional<byte[]> nbt = event.payload().flatMap(Payload::itemNbt);
            if (nbt.isPresent()) {
                ItemStack item = ItemBytes.deserialize(nbt.get());
                return item.isEmpty() ? Optional.empty() : Optional.of(item.asOne());
            }
            Material material = Material.matchMaterial(event.subject());
            return material == null || !material.isItem() || material.isAir() ? Optional.empty()
                    : Optional.of(new ItemStack(material));
        } catch (RuntimeException e) {
            log.debug("Could not build the item of event {} ({})", event.id(), event.subject(), e);
            return Optional.empty();
        }
    }
}
