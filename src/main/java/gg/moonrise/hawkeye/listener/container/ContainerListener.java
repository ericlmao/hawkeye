package gg.moonrise.hawkeye.listener.container;

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent;
import gg.moonrise.hawkeye.config.file.LogCategory;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.capture.container.ContainerLocations;
import gg.moonrise.hawkeye.core.service.capture.container.InventoryDiff;
import gg.moonrise.hawkeye.core.service.capture.container.OpenContainers;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Players moving items into and out of containers ({@link LogCategory#CONTAINERS}): container blocks and
 * the entities that carry one ({@link ContainerLocations}: minecarts with a chest or hopper, chest boats,
 * donkeys, mules and llamas, recorded at the block the entity stands in when it is opened). Opening a
 * container starts a session with a copy of its contents. A click or drag changes the contents
 * only after the event, so it schedules a comparison on the player's thread a tick later; closing
 * compares once more and ends the session. Each comparison records the net change per kind of item
 * ({@link InventoryDiff}) as a deposit or withdrawal at the container (the left half of a double
 * chest) and makes the current contents the new snapshot, also for everyone else viewing the same
 * container, so a change is never recorded twice.
 *
 * <p>Hoppers, hopper minecarts and droppers move items in and out while a player looks. Their events
 * fire before the server moves anything, so at that moment the difference from the snapshot is still
 * the viewer's own and is recorded; from then on the session is marked automatic. Its snapshot is out of
 * date and nobody reads it: the viewer's next click or drag (fired before the click changes anything) takes
 * the current contents as the new one, and a close records nothing, so the transfer is never the player's and
 * only what really moved is skipped, however much of the item fitted. Further moves copy nothing. These events
 * run on the container's thread, which on Folia is the region of every viewer, since a viewer stands within reach.
 * What a rollback puts back or takes out, and what leaves with a container that breaks or dies
 * ({@link OpenContainers}), is treated the same way.
 *
 * <p>A furnace, brewing stand, crafter, dispenser or dropper also changes on its own while a player looks, and no
 * event tells every such change. Their sessions are automatic from the start and again after each comparison, so only
 * what changed between a click and its comparison counts for the viewer.
 *
 * <p>When two players click in the same tick, the first one's change is recorded at the second one's click,
 * before that click changes anything, so neither is taken for the other's. The same goes for a close and a
 * transfer.
 */
@SpringComponent
@RequiredArgsConstructor
public final class ContainerListener implements Listener, OpenContainers {

    /**
     * Containers that use up, make or throw out items on their own, without an event for each: burning fuel and
     * smelting, brewing, crafting and dispensing. Only what a viewer's own click changed in one is the viewer's.
     */
    private static final Set<InventoryType> WORKING = EnumSet.of(InventoryType.FURNACE, InventoryType.BLAST_FURNACE,
            InventoryType.SMOKER, InventoryType.BREWING, InventoryType.CRAFTER, InventoryType.DISPENSER,
            InventoryType.DROPPER);

    private final @NotNull EventRecorder recorder;
    private final @NotNull ServerThreads threads;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    /**
     * The same sessions by container block, so a transfer finds its viewers without looking at every session.
     * Keyed by world and block coordinates: {@code Location#hashCode} of whole block coordinates collides.
     */
    private final Map<Place, Set<Session>> viewers = new ConcurrentHashMap<>();

    /**
     * Starts a session for a container.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(@NotNull InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        UUID id = player.getUniqueId();
        if (!recorder.enabled(LogCategory.CONTAINERS, player.getWorld())) {
            end(id);
            return;
        }
        Inventory top = event.getInventory();
        ContainerLocations.of(top).ifPresentOrElse(
                location -> start(id, new Session(player, location, top, InventoryDiff.copy(top.getContents()))),
                () -> end(id));
    }

    /**
     * Schedules a comparison after a click.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onClick(@NotNull InventoryClickEvent event) {
        schedule(event.getWhoClicked());
    }

    /**
     * Schedules a comparison after a drag.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrag(@NotNull InventoryDragEvent event) {
        schedule(event.getWhoClicked());
    }

    /**
     * Schedules a comparison after a recipe is picked in the recipe book, which moves its items into the furnace
     * without a click.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRecipe(@NotNull PlayerRecipeBookClickEvent event) {
        schedule(event.getPlayer());
    }

    /**
     * Settles the sessions at both ends of an automatic transfer before it happens.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(@NotNull InventoryMoveItemEvent event) {
        if (sessions.isEmpty()) {
            return;
        }
        automatic(event.getSource());
        automatic(event.getDestination());
    }

    /**
     * Settles the sessions at a hopper before it picks up a ground item.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(@NotNull InventoryPickupItemEvent event) {
        if (!sessions.isEmpty()) {
            automatic(event.getInventory());
        }
    }

    @Override
    public void beforeChange(@NotNull Inventory inventory) {
        if (sessions.isEmpty()) {
            return;
        }
        automatic(inventory);
        // An entity that carries a container may have moved since it was opened.
        List<Session> moved = List.copyOf(inventory.getViewers()).stream()
                .map(viewer -> sessions.get(viewer.getUniqueId()))
                .filter(session -> session != null && !session.automatic && session.inventory.equals(inventory))
                .toList();
        release(moved);
    }

    /** Records what the viewers of a container did so far; what changes from now on is not theirs. */
    private void automatic(@NotNull Inventory inventory) {
        Set<Session> open = new LinkedHashSet<>();
        ContainerLocations.of(inventory).map(this::at).ifPresent(open::addAll);
        if (inventory instanceof DoubleChestInventory chest) {
            ContainerLocations.of(chest.getRightSide()).map(this::at).ifPresent(open::addAll);
        }
        // Each view once: whoever looks at one chest sees the same viewers, and a hopper asks several times a second.
        Set<Inventory> views = new LinkedHashSet<>();
        open.forEach(session -> views.addAll(parts(session.inventory)));
        views.forEach(view -> addViewers(view, open));
        release(open);
    }

    /**
     * Records what these viewers did so far; what changes from now on is not theirs. Nothing changes meanwhile, so
     * whoever sees some of the slots that another one was just compared with has no change left, and only the first
     * viewer of each view is compared.
     */
    private void release(@NotNull Collection<Session> open) {
        if (open.isEmpty()) {
            // Most hoppers move something nobody looks at while somebody else has a container open.
            return;
        }
        settle(open);
        Set<Session> compared = new HashSet<>();
        Set<View> views = new HashSet<>();
        for (Session session : open) {
            if (session.automatic) {
                continue;
            }
            if (!compared.contains(session)) {
                record(session.player, session);
            }
            if (views.add(View.of(session))) {
                compared.addAll(sharing(session));
            }
        }
        open.forEach(session -> session.automatic = true);
        // Those who see some of these slots without being asked about; seldom any.
        renew(compared, new HashMap<>());
    }

    @Override
    public void beforeBreak(@NotNull Block block) {
        if (!sessions.isEmpty() && block.getState(false) instanceof InventoryHolder holder) {
            beforeChange(holder.getInventory());
        }
    }

    /**
     * Compares one last time and ends the session.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onClose(@NotNull InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            Session session = sessions.get(player.getUniqueId());
            if (session != null) {
                // While it still counts as a viewer: what the others did must not be left to this comparison.
                settle(sharing(session));
                compare(player, session);
                end(player.getUniqueId());
            }
        }
    }

    /**
     * Drops the session of a player who leaves.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onQuit(@NotNull PlayerQuitEvent event) {
        end(event.getPlayer().getUniqueId());
    }

    /**
     * The number of open sessions.
     *
     * @return players with a container open
     */
    public int sessions() {
        return sessions.size();
    }

    /** Starts a player's session, replacing one they still had (a container opened without closing the last). */
    private void start(@NotNull UUID id, @NotNull Session session) {
        // Added inside compute, so a concurrent forget cannot drop the set between finding it and adding.
        viewers.compute(session.place, (place, open) -> {
            Set<Session> next = open != null ? open : ConcurrentHashMap.newKeySet();
            next.add(session);
            return next;
        });
        Session previous = sessions.put(id, session);
        if (previous != null) {
            forget(previous);
        }
    }

    /** Ends a player's session. */
    private @Nullable Session end(@NotNull UUID id) {
        Session session = sessions.remove(id);
        if (session != null) {
            forget(session);
        }
        return session;
    }

    private void forget(@NotNull Session session) {
        viewers.computeIfPresent(session.place, (place, open) -> {
            open.remove(session);
            return open.isEmpty() ? null : open;
        });
    }

    private void schedule(@NotNull HumanEntity viewer) {
        if (!(viewer instanceof Player player)) {
            return;
        }
        Session session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        settle(sharing(session));
        if (session.automatic) {
            session.automatic = false;
            session.snapshot = InventoryDiff.copy(session.inventory.getContents());
        }
        if (!session.pending.compareAndSet(false, true)) {
            return;
        }
        threads.runFor(player, () -> {
            if (session.pending.getAndSet(false) && sessions.get(player.getUniqueId()) == session) {
                compare(player, session);
            }
        });
    }

    /**
     * Records the change of a viewer whose click still waits for its comparison, before anything else changes the
     * container or takes a new snapshot. At most one viewer of a container ever waits, since every click settles
     * the one before it.
     */
    private void settle(@NotNull Collection<Session> open) {
        for (Session session : open) {
            if (session.pending.getAndSet(false)) {
                compare(session.player, session);
            }
        }
    }

    private @NotNull List<Session> at(@NotNull Location location) {
        return viewers.getOrDefault(Place.of(location), Set.of()).stream()
                .filter(session -> session.location.equals(location)).toList();
    }

    /**
     * The other sessions that see some of the same slots. They need not be at the same place: whoever opened a chest
     * before another one was put beside it still looks at that half alone.
     */
    private @NotNull Set<Session> sharing(@NotNull Session session) {
        Set<Session> others = new LinkedHashSet<>(at(session.location));
        parts(session.inventory).forEach(part -> addViewers(part, others));
        others.remove(session);
        return others;
    }

    /** What viewers are kept for: the halves of a double chest, or the inventory itself. */
    private static @NotNull List<Inventory> parts(@NotNull Inventory inventory) {
        return inventory instanceof DoubleChestInventory chest
                ? List.of(chest.getLeftSide(), chest.getRightSide()) : List.of(inventory);
    }

    private void addViewers(@NotNull Inventory part, @NotNull Set<Session> open) {
        for (HumanEntity viewer : List.copyOf(part.getViewers())) {
            Optional.ofNullable(sessions.get(viewer.getUniqueId())).ifPresent(open::add);
        }
    }

    private void compare(@NotNull Player player, @NotNull Session session) {
        if (session.automatic) {
            return;
        }
        // Clicks that cancel out may lie before and after another one opened it.
        ItemStack[] current = record(player, session);
        Map<List<Inventory>, ItemStack[]> copies = new HashMap<>();
        copies.put(parts(session.inventory), current);
        renew(sharing(session), copies);
    }

    /**
     * Makes the current contents the snapshot of sessions whose slots were just compared. Each gets those of its own
     * view: one of them may see a single chest where the other sees the double one, and has lost what was moved from
     * half to half. Sessions of the same view share a copy; two viewers of a double chest hold different inventories,
     * so its halves tell.
     *
     * @param copies the copies there are already, by the halves they are of
     */
    private static void renew(@NotNull Collection<Session> sessions,
            @NotNull Map<List<Inventory>, ItemStack[]> copies) {
        for (Session session : sessions) {
            if (!session.automatic) {
                session.snapshot = copies.computeIfAbsent(parts(session.inventory),
                        view -> InventoryDiff.copy(session.inventory.getContents()));
            }
        }
    }

    /** Records what changed since the snapshot as the player's and returns the new one. */
    private @Nullable ItemStack @NotNull [] record(@NotNull Player player, @NotNull Session session) {
        ItemStack[] current = InventoryDiff.copy(session.inventory.getContents());
        List<InventoryDiff.Delta> deltas = InventoryDiff.diff(session.snapshot, current);
        session.snapshot = current;
        session.automatic = session.working;
        World world = session.location.getWorld();
        if (!deltas.isEmpty() && world != null && recorder.enabled(LogCategory.CONTAINERS, world)) {
            recorder.containerChanges(Actors.of(player), session.location, deltas);
        }
        return current;
    }

    /**
     * One player's view of one container. The snapshot is read and replaced on the thread that owns
     * the container (the viewers' region), and never changed: sessions of one inventory share it. While
     * {@code automatic} is set, the contents changed since the snapshot were moved by a hopper or dropper, not by
     * the viewer, and the snapshot is not kept up to date. In a {@link #WORKING} container it is set
     * whenever no click waits for its comparison.
     */
    private static final class Session {

        private final Player player;
        private final Location location;
        private final Place place;
        private final Inventory inventory;
        private final boolean working;
        private final AtomicBoolean pending = new AtomicBoolean();
        private volatile @Nullable ItemStack @NotNull [] snapshot;
        private volatile boolean automatic;

        private Session(@NotNull Player player, @NotNull Location location, @NotNull Inventory inventory,
                @Nullable ItemStack @NotNull [] snapshot) {
            this.player = player;
            this.location = location;
            this.place = Place.of(location);
            this.inventory = inventory;
            this.snapshot = snapshot;
            this.working = WORKING.contains(inventory.getType());
            this.automatic = working;
        }
    }

    /** What decides who shares slots with a session ({@link #sharing}); the same for many viewers of one container. */
    private record View(@NotNull Location location, @NotNull List<Inventory> halves) {

        private static @NotNull View of(@NotNull Session session) {
            return new View(session.location, parts(session.inventory));
        }
    }

    /** A container's block, as the index key. */
    private record Place(@Nullable UUID world, int x, int y, int z) {

        private static @NotNull Place of(@NotNull Location location) {
            World world = location.getWorld();
            return new Place(world == null ? null : world.getUID(), location.getBlockX(), location.getBlockY(),
                    location.getBlockZ());
        }
    }
}
