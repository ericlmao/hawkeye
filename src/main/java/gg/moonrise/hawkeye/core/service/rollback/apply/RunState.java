package gg.moonrise.hawkeye.core.service.rollback.apply;

import com.google.common.base.Suppliers;
import gg.moonrise.hawkeye.core.service.rollback.plan.ContainerSwap;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;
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
    private final Map<Place, List<Arrival>> arrivals = new ConcurrentHashMap<>();
    /** Where the run removes a container for good. */
    private final Set<Place> going = ConcurrentHashMap.newKeySet();

    /**
     * The state of a run of a plan.
     *
     * @param plan   the plan
     * @param limits where undoing the run must differ from its events, filled while it goes on
     * @return the state
     */
    static @NotNull RunState of(@NotNull RollbackPlan plan, @NotNull UndoLimits limits) {
        RunState run = new RunState(limits);
        plan.chunks().forEach(chunk -> chunk.changes().forEach(change -> {
            if (change instanceof PlannedChange.SetBlock set && set.swap().goes()) {
                run.going.add(new Place(chunk.world(), set.position()));
            }
        }));
        return run;
    }

    /**
     * Where undoing the run must differ from its events.
     *
     * @return the limits, filled while the run goes on
     */
    @NotNull UndoLimits limits() {
        return limits;
    }

    /**
     * Whether this run removes the container at a block for good, so that nothing can be put there for safety.
     *
     * @param block the block
     * @return {@code true} when it does
     */
    boolean goes(@NotNull Block block) {
        return !going.isEmpty() && going.contains(Place.of(block));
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
     * Notes recorded contents put back into a container.
     *
     * @param block the container
     * @param slots the contents
     * @param span  when they were in it
     */
    void returned(@NotNull Block block, @NotNull List<Payload.Slot> slots, ContainerSwap.@NotNull Span span) {
        if (!slots.isEmpty()) {
            arrived(block, new Arrival(Suppliers.memoize(() -> slots.stream()
                    .map(slot -> BlockInventories.item(block, slot)).toList()), true, Place.of(block), false, span));
        }
    }

    /**
     * Notes items that moved on from a container that was replaced.
     *
     * @param from   where that one stood
     * @param joined whether it was half of a double chest: players move items between the halves as they like, so
     *               they can have been put in through the other half at any time
     * @param to     where they are now
     * @param items  the items, for this run state alone: it counts them down
     * @param span   when they were put into the replaced container
     */
    void movedOn(@NotNull Block from, boolean joined, @NotNull Block to, @NotNull List<ItemStack> items,
            ContainerSwap.@NotNull Span span) {
        if (!items.isEmpty()) {
            arrived(to, new Arrival(() -> items, false, Place.of(from), joined, span));
        }
    }

    private void arrived(@NotNull Block block, @NotNull Arrival arrival) {
        arrivals.computeIfAbsent(Place.of(block), place -> new ArrayList<>(1)).add(arrival);
    }

    /**
     * Notes that items of the last arrivals had no room after all. All of one change together: a thousand containers
     * can have stood in one place, and going through all they held once for every stack would hold the server up.
     *
     * @param block the container
     * @param items the items that are not in it
     */
    void dropped(@NotNull Block block, @NotNull List<ItemStack> items) {
        List<Arrival> here = arrivals.get(Place.of(block));
        if (here == null) {
            return;
        }
        Map<ItemStack, Long> left = new HashMap<>();
        items.forEach(item -> left.merge(item.asOne(), (long) item.getAmount(), Long::sum));
        for (int last = here.size() - 1; last >= 0 && !left.isEmpty(); last--) {
            // What is left of them all fits into the container, so few stay to be asked by later changes.
            if (here.get(last).takeAll(left)) {
                here.remove(last);
            }
        }
    }

    /**
     * How much of a kind of item this run put back into a container: that is not what is missing from the other half
     * of a double chest.
     *
     * @param block the container
     * @param kind  the kind of item
     * @return the amount
     */
    int returned(@NotNull Block block, @NotNull ItemStack kind) {
        return arrivals(block).filter(Arrival::recorded)
                .mapToInt(arrival -> arrival.count(kind)).sum();
    }

    /**
     * What this run put into a container, as the item events of one change see it.
     *
     * @param containers the container, for a double chest both halves
     * @param kind       the kind of item
     * @param at         where the events happened: the half they are recorded at
     * @return the items, good until something else arrives
     */
    @NotNull Reach reach(@NotNull List<Block> containers, @NotNull ItemStack kind, @NotNull Block at) {
        return new Reach(containers.stream().flatMap(this::arrivals).toList(), kind, Place.of(at));
    }

    private @NotNull Stream<Arrival> arrivals(@NotNull Block block) {
        return arrivals.isEmpty() ? Stream.empty()
                : arrivals.getOrDefault(Place.of(block), List.of()).stream();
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

    /**
     * Items this run put into a container and did not take out again, and the place and time of the container they
     * were in before.
     *
     * @param items    the items left, read from the recorded contents once an event asks for them
     * @param recorded whether they are recorded contents, not items that moved on
     * @param from     where the container they were in stood
     * @param joined   whether that was half of a double chest
     * @param span     when they were in it
     */
    private record Arrival(@NotNull Supplier<List<ItemStack>> items, boolean recorded, @NotNull Place from,
            boolean joined, ContainerSwap.@NotNull Span span) {

        /** Whether an event can have moved these items: they were in the container at that time. */
        private boolean reaches(boolean here, long event) {
            return here ? span.contains(event) : joined || span.containsElsewhere(event);
        }

        private int take(@NotNull ItemStack kind, int amount) {
            if (amount <= 0) {
                return 0;
            }
            int left = amount;
            for (ItemStack item : items.get()) {
                if (left > 0 && kind.isSimilar(item)) {
                    int part = Math.min(left, item.getAmount());
                    item.setAmount(item.getAmount() - part);
                    left -= part;
                }
            }
            return amount - left;
        }

        /**
         * Takes items of several kinds.
         *
         * @param wanted how many of each kind, by one such item; counted down, without the kinds that are done
         * @return whether nothing is left here
         */
        private boolean takeAll(@NotNull Map<ItemStack, Long> wanted) {
            boolean empty = true;
            for (ItemStack item : items.get()) {
                if (!item.isEmpty()) {
                    wanted.computeIfPresent(item.asOne(), (kind, amount) -> {
                        int part = (int) Math.min(amount, item.getAmount());
                        item.setAmount(item.getAmount() - part);
                        return amount > part ? amount - part : null;
                    });
                    empty &= item.isEmpty();
                }
            }
            return empty;
        }

        private int count(@NotNull ItemStack kind) {
            return items.get().stream().filter(kind::isSimilar).mapToInt(ItemStack::getAmount).sum();
        }
    }

    /**
     * The items of one kind that this run put into a container, for the many events one change can have: they are
     * counted once, not for every event.
     */
    static final class Reach {

        private final List<Arrival> arrivals;
        private final ItemStack kind;
        /** Per arrival: whether its items were in the container the events happened at. */
        private final boolean[] here;
        /** Per arrival: how many of the kind are left; -1 until an event asks, which reads recorded contents. */
        private final int[] counts;

        private Reach(@NotNull List<Arrival> arrivals, @NotNull ItemStack kind, @NotNull Place at) {
            this.arrivals = arrivals;
            this.kind = kind;
            this.here = new boolean[arrivals.size()];
            this.counts = new int[arrivals.size()];
            for (int i = 0; i < here.length; i++) {
                here[i] = arrivals.get(i).from().equals(at);
                counts[i] = -1;
            }
        }

        /**
         * How many of the items an event cannot have moved, because they were elsewhere at the time.
         *
         * @param event the event id
         * @return the amount
         */
        int outOfReach(long event) {
            int sum = 0;
            for (int i = 0; i < here.length; i++) {
                if (!arrivals.get(i).reaches(here[i], event)) {
                    sum += count(i);
                }
            }
            return sum;
        }

        /**
         * How many of {@link #outOfReach} were elsewhere for sure; for the rest the event ids do not say.
         *
         * @param event the event id
         * @return the amount
         */
        int elsewhere(long event) {
            int sum = 0;
            for (int i = 0; i < here.length; i++) {
                Arrival arrival = arrivals.get(i);
                if (here[i] ? !arrival.span().contains(event)
                        : !arrival.joined() && arrival.span().excludesElsewhere(event)) {
                    sum += count(i);
                }
            }
            return sum;
        }

        /**
         * Notes that an event took items out again, first of those that it can have moved: they are not in the way of
         * another event any more.
         *
         * @param event  the event id
         * @param amount how many it took
         * @return how many of them this run had put in
         */
        int taken(long event, int amount) {
            int left = amount;
            for (int i = 0; i < here.length && left > 0; i++) {
                if (arrivals.get(i).reaches(here[i], event) && count(i) > 0) {
                    int part = arrivals.get(i).take(kind, left);
                    counts[i] -= part;
                    left -= part;
                }
            }
            return amount - left;
        }

        private int count(int arrival) {
            if (counts[arrival] < 0) {
                counts[arrival] = arrivals.get(arrival).count(kind);
            }
            return counts[arrival];
        }
    }

    private record Place(@NotNull String world, long position) {

        private static @NotNull Place of(@NotNull Block block) {
            return new Place(block.getWorld().getName(),
                    BlockPositions.pack(block.getX(), block.getY(), block.getZ()));
        }
    }
}
