package gg.moonrise.hawkeye.core.service.rollback.apply;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import gg.moonrise.hawkeye.core.service.capture.block.BlockContents;
import gg.moonrise.hawkeye.core.service.capture.container.OpenContainers;
import gg.moonrise.hawkeye.core.service.rollback.plan.ContainerSwap;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import gg.moonrise.hawkeye.core.service.rollback.plan.SignPatch;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignStyle;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.serialize.EntityBytes;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import gg.moonrise.hawkeye.util.serialize.TileItems;
import gg.moonrise.moss.spring.SpringComponent;
import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.Campfire;
import org.bukkit.block.Sign;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Makes one planned change in the world. Call only on the thread that owns the change's chunk.
 * Stored block states are parsed once each ({@link #blockData}) and copied for every block.
 * Blocks are set without physics, so nothing drops, flows or updates its neighbours mid-rollback.
 * Container items go into the block's inventory when it holds items ({@link BlockInventories}: containers,
 * lecterns, chiseled bookshelves, decorated pots, shelves, jukeboxes), else to the item frames and
 * armour stands there ({@link HeldItems}).
 *
 * <p>Every change answers for its events: which of them the world now reflects, and which it left alone
 * because they no longer fit ({@link Unapplied}). An item event is made in full or not at all.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class WorldWriter {

    private static final int SIGN_LINES = 4;

    /** Distinct block states remembered, parsed; a rollback writes few distinct states many times. */
    private static final int PARSED_STATES = 4_096;

    private final @NotNull JavaPlugin plugin;
    private final @NotNull EntityBytes entityBytes;
    private final @NotNull HolderBlocks holders;
    private final @NotNull OpenContainers openContainers;
    /** Parsed states, never handed out or written to themselves: every use takes a copy. */
    private final Cache<String, Optional<BlockData>> parsed = Caffeine.newBuilder().maximumSize(PARSED_STATES)
            .build();

    /** What a change did. */
    public enum Effect {
        /** A block state or sign text was written. */
        BLOCK,
        /** Items were put into or taken out of a block's inventory, an item frame or an armour stand. */
        ITEMS,
        /** An entity was spawned or removed. */
        ENTITY,
        /** Nothing had to change, or nothing could ({@link Outcome#unapplied}). */
        NONE
    }

    /**
     * What a change did and which of its events are done.
     *
     * @param effect    what it did
     * @param settled   the events the world now reflects
     * @param unapplied the events left alone, or {@code null} when there are none
     */
    public record Outcome(@NotNull Effect effect, @NotNull List<Long> settled, @Nullable Unapplied unapplied) {

        private static @NotNull Outcome done(@NotNull Effect effect, @NotNull PlannedChange change) {
            return new Outcome(effect, change.events(), null);
        }

        private static @NotNull Outcome left(Unapplied.@NotNull Reason reason, @NotNull World world,
                @NotNull PlannedChange change) {
            return new Outcome(Effect.NONE, List.of(), Unapplied.of(reason, world.getName(), change));
        }
    }

    /**
     * Makes a change.
     *
     * @param world  the world
     * @param change the change
     * @param run    what the changes of this run know of each other
     * @return what it did
     */
    public @NotNull Outcome apply(@NotNull World world, @NotNull PlannedChange change, @NotNull RunState run) {
        Block block = world.getBlockAt(change.x(), change.y(), change.z());
        return switch (change) {
            case PlannedChange.SetBlock set -> setBlock(block, set, run);
            case PlannedChange.SetSignText text -> setText(block, text);
            case PlannedChange.AdjustItems adjust -> adjust.replaced()
                    ? closed(block, adjust, adjustItems(block, adjust, run), run) : adjustItems(block, adjust, run);
            case PlannedChange.SpawnEntity spawn -> entity(spawn(world, spawn), run.limits());
            case PlannedChange.RemoveEntity remove -> entity(remove(world, remove), run.limits());
        };
    }

    /**
     * Parses a stored block state.
     *
     * @param state e.g. {@code minecraft:oak_stairs[facing=east]}
     * @return the block data, or empty when this server does not know the block or a property
     */
    public @NotNull Optional<BlockData> blockData(@NotNull String state) {
        return parsed.get(state, this::parse).map(BlockData::clone);
    }

    private @NotNull Optional<BlockData> parse(@NotNull String state) {
        try {
            return Optional.of(plugin.getServer().createBlockData(state));
        } catch (IllegalArgumentException e) {
            log.debug("Unknown block state {}", state, e);
            return Optional.empty();
        }
    }

    /**
     * The current block data at some positions of one loaded chunk (to undo a preview).
     *
     * @param world     the world
     * @param positions the packed positions to read
     * @return position to the real block data
     */
    public @NotNull Map<BlockPosition, BlockData> current(@NotNull World world, @NotNull List<Long> positions) {
        Map<BlockPosition, BlockData> blocks = new HashMap<>();
        for (long position : positions) {
            BlockPosition at = Position.block(BlockPositions.x(position), BlockPositions.y(position),
                    BlockPositions.z(position));
            blocks.put(at, world.getBlockAt(at.blockX(), at.blockY(), at.blockZ()).getBlockData());
        }
        return blocks;
    }

    /**
     * Sets a block. When it replaces a container by another one, only the recorded contents of either come and
     * go with their block: what anyone else put in since stays, in the new container, in the other half of a double
     * chest or, without room, on the ground in front of it.
     */
    private @NotNull Outcome setBlock(@NotNull Block block, @NotNull PlannedChange.SetBlock set,
            @NotNull RunState run) {
        List<RunState.Carried> carried = run.takeCarried(block);
        List<Long> events = new ArrayList<>(set.events());
        carried.forEach(items -> events.addAll(items.events()));
        Optional<BlockData> data = blockData(set.state());
        if (data.isEmpty()) {
            return new Outcome(Effect.NONE, List.of(), Unapplied.of(Unapplied.Reason.FAILED,
                    block.getWorld().getName(), set).withEvents(events.size()));
        }
        Material after = data.get().getMaterial();
        ContainerSwap swap = set.swap();
        boolean renewed = block.getType() != after || set.renewed();
        boolean holds = holders.holdsItems(after);
        Optional<Block> joined = ChestHalves.other(block);
        Optional<Block> otherHalf = joined.filter(half -> !run.goes(half));
        boolean vanishes = !holds && otherHalf.isEmpty();
        if (vanishes) {
            // Nothing holds the items that had no room any more, and they were never in here for an undo to return.
            carried.forEach(items -> run.limits().skip(items.events()));
            carried = List.of();
        }
        if (holders.holdsItems(block.getType())) {
            // Before it is emptied, which ends the loot table of a chest nobody has opened.
            run.limits().container(block.getWorld().getName(), set.position(), new UndoLimits.Displaced(
                    block.getBlockData().getAsString(), BlockContents.data(block)));
        }
        List<Payload.Slot> leaving = swap.leaving().stream()
                .flatMap(returned -> LooseItems.reversed(block, returned).stream()).toList();
        TakenOut old = renewed && holders.holdsItems(block.getType()) || !carried.isEmpty()
                ? takeOut(block, leaving, carried, joined, run) : TakenOut.NOTHING;
        // With nothing left to hold it, the rest goes too, and comes back with an undo.
        List<Payload.Slot> gone = !vanishes ? old.leaving()
                : Stream.concat(old.leaving().stream(), old.staying().slots().stream()).toList();
        if (!swap.dropped().isEmpty()) {
            gone = Stream.concat(gone.stream(), pickUp(block, swap.dropped()).stream()).toList();
        }
        if (!gone.equals(leaving)) {
            run.limits().contents(block.getWorld().getName(), set.position(), gone);
        }
        if (renewed) {
            clear(block, after);
        }
        block.setBlockData(data.get(), false);
        ChestHalves.fit(block, joined);
        if (set.data().length > 0) {
            writeData(block, set.data());
        }
        if (!set.sign().isEmpty()) {
            writeSign(block, set.sign());
        }
        refill(block, joined.isPresent(), swap, vanishes ? Map.of() : old.staying().bySlot(),
                holds ? Optional.of(block) : otherHalf, run);
        List<PlannedChange.AdjustItems> unreadable = Stream.concat(swap.arriving().stream(), swap.leaving().stream())
                .flatMap(returned -> returned.changes().stream())
                .filter(change -> BlockInventories.item(change).isEmpty()).toList();
        if (unreadable.isEmpty()) {
            return new Outcome(Effect.BLOCK, events, null);
        }
        Set<Long> failed = unreadable.stream().flatMap(change -> change.events().stream()).collect(Collectors.toSet());
        events.removeAll(failed);
        return new Outcome(Effect.BLOCK, events, Unapplied.of(Unapplied.Reason.FAILED, block.getWorld().getName(),
                unreadable.getFirst()).withEvents(failed.size()));
    }

    /**
     * Puts recorded contents into a block that was just set, and the other items that were there where they can stay.
     */
    private static void refill(@NotNull Block block, boolean joined, @NotNull ContainerSwap swap,
            @NotNull Map<Integer, ItemStack> staying, @NotNull Optional<Block> container, @NotNull RunState run) {
        if (swap.arriving().isEmpty() && staying.isEmpty()) {
            return;
        }
        List<Payload.Slot> contents = new ArrayList<>();
        for (ContainerSwap.Returned returned : swap.arriving()) {
            List<Payload.Slot> slots = LooseItems.reversed(block, returned);
            contents.addAll(slots);
            run.returned(block, slots, returned.span());
        }
        Block holder = container.orElse(block);
        run.movedOn(block, joined, holder, staying.values().stream().map(ItemStack::clone).toList(), swap.present());
        // The half to turn to when there is no room: the one that stays, or the one this chest is joined to now.
        Optional<Block> other = holder.equals(block) ? ChestHalves.other(block).filter(half -> !run.goes(half))
                : container;
        String world = block.getWorld().getName();
        long position = BlockPositions.pack(block.getX(), block.getY(), block.getZ());
        drop(block, other, BlockInventories.fill(block, contents, Map.of()), holder, run)
                .forEach(item -> run.limits().dropped(world, position,
                        new ContainerSwap.Dropped(item.getUniqueId(), item.getItemStack().getAmount())));
        drop(block, other, BlockInventories.fill(block, List.of(), staying), holder, run);
    }

    /** Puts what had no room into the other half of a double chest, and what has none there on the ground. */
    private static @NotNull List<Item> drop(@NotNull Block block, @NotNull Optional<Block> other,
            @NotNull List<ItemStack> items, @NotNull Block holder, @NotNull RunState run) {
        List<ItemStack> rest = items.isEmpty() || other.isEmpty() ? items : BlockInventories.add(other.get(), items);
        return rest.stream().map(item -> {
            run.dropped(holder, item);
            return block.getWorld().dropItem(block.getLocation().toCenterLocation(), item);
        }).toList();
    }

    /**
     * Takes away what the undone operation dropped here, as far as it still lies there.
     *
     * @return the items, for the operation that brings them back
     */
    private static @NotNull List<Payload.Slot> pickUp(@NotNull Block block,
            @NotNull List<ContainerSwap.Dropped> dropped) {
        List<Payload.Slot> found = new ArrayList<>();
        for (ContainerSwap.Dropped items : dropped) {
            if (!(block.getWorld().getEntity(items.entity()) instanceof Item item)
                    || !Bukkit.isOwnedByCurrentRegion(item)) {
                continue;
            }
            ItemStack stack = item.getItemStack();
            int amount = Math.min(items.amount(), stack.getAmount());
            found.add(new Payload.Slot(-1, ItemBytes.serialize(stack.asQuantity(amount))));
            if (amount == stack.getAmount()) {
                item.remove();
            } else {
                item.setItemStack(stack.asQuantity(stack.getAmount() - amount));
            }
        }
        return found;
    }

    /**
     * Prepares a block for another one. The server keeps the block entity, with its name, text or mob, when the new
     * block is of the same kind; and since Minecraft 1.21.5 a campfire that goes drops its food.
     */
    private static void clear(@NotNull Block block, @NotNull Material after) {
        if (Tag.CAMPFIRES.isTagged(block.getType()) && block.getState() instanceof Campfire campfire) {
            for (int slot = 0; slot < campfire.getSize(); slot++) {
                campfire.setItem(slot, null);
            }
            campfire.update(true, false);
        }
        if (block.getType() == after && block.getState(false) instanceof TileState) {
            block.setType(Material.AIR, false);
            block.setType(after, false);
        }
    }

    /**
     * Writes a spawner's mob, a head's owner, a banner's patterns, what plugins stored on a sign; a block whose data
     * cannot be read stays plain.
     */
    private static void writeData(@NotNull Block block, byte @NotNull [] data) {
        try {
            if (block.getState() instanceof Sign sign) {
                sign.getPersistentDataContainer().readFromBytes(data, true);
                sign.update(true, false);
            } else {
                TileItems.write(block, ItemBytes.deserialize(data));
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Could not restore the data of the {} at {}", block.getType(), block.getLocation(), e);
        }
    }

    /**
     * Empties a container about to be replaced, and takes over the items that had no room in it.
     */
    private @NotNull TakenOut takeOut(@NotNull Block block, @NotNull List<Payload.Slot> leaving,
            @NotNull List<RunState.Carried> carried, @NotNull Optional<Block> otherHalf, @NotNull RunState run) {
        Optional<ItemStore> store = BlockInventories.store(block);
        store.ifPresent(items -> items.beforeChange(openContainers));
        LooseItems items = LooseItems.of(store.isPresent() ? BlockInventories.empty(block) : Map.of());
        carried.forEach(more -> items.add(more.kind(), more.amount()));
        List<Payload.Slot> found = new ArrayList<>(leaving.size());
        for (Payload.Slot recorded : leaving) {
            ItemStack gone = BlockInventories.item(block, recorded);
            int left = gone.isEmpty() ? 0 : gone.getAmount() - items.take(gone, gone.getAmount());
            if (left > 0 && otherHalf.isPresent() && store.isPresent()) {
                // Moved to the other half of the double chest since, unless it is what this run put back there.
                int moved = store.get().count(gone) - run.returned(otherHalf.get(), gone);
                left -= moved > 0 ? store.get().move(gone, -Math.min(left, moved)) : 0;
            }
            if (left == 0) {
                found.add(recorded);
            } else if (left < gone.getAmount()) {
                ItemStack rest = gone.asQuantity(gone.getAmount() - left);
                found.add(new Payload.Slot(recorded.index(), ItemBytes.serialize(rest)));
            }
        }
        return new TakenOut(found, items);
    }

    /**
     * What was in a container that is replaced.
     *
     * @param leaving the recorded items that go with it, as far as they were still there
     * @param staying everything else
     */
    private record TakenOut(@NotNull List<Payload.Slot> leaving, @NotNull LooseItems staying) {

        private static final TakenOut NOTHING = new TakenOut(List.of(), LooseItems.of(Map.of()));
    }

    private static @NotNull Outcome setText(@NotNull Block block, @NotNull PlannedChange.SetSignText text) {
        if (text.sign().isEmpty()) {
            return Outcome.done(Effect.NONE, text);
        }
        return writeSign(block, text.sign()) ? Outcome.done(Effect.BLOCK, text)
                : Outcome.left(Unapplied.Reason.BLOCK_GONE, block.getWorld(), text);
    }

    private static boolean writeSign(@NotNull Block block, @NotNull SignPatch patch) {
        if (!(block.getState() instanceof Sign sign)) {
            return false;
        }
        if (patch.front()) {
            writeSide(sign.getSide(Side.FRONT), patch.sides().front());
        }
        if (patch.back()) {
            writeSide(sign.getSide(Side.BACK), patch.sides().back());
        }
        if (patch.style() != null) {
            writeStyle(sign, patch.style());
        }
        sign.update(true, false);
        return true;
    }

    private static void writeSide(@NotNull SignSide side, @NotNull List<String> lines) {
        for (int line = 0; line < SIGN_LINES; line++) {
            side.line(line, line < lines.size() ? component(lines.get(line)) : Component.empty());
        }
    }

    private static void writeStyle(@NotNull Sign sign, @NotNull SignStyle style) {
        SignSide front = sign.getSide(Side.FRONT);
        front.setColor(color(style.frontColor()));
        front.setGlowingText(style.frontGlowing());
        SignSide back = sign.getSide(Side.BACK);
        back.setColor(color(style.backColor()));
        back.setGlowingText(style.backGlowing());
        sign.setWaxed(style.waxed());
    }

    private static @NotNull DyeColor color(@NotNull String name) {
        try {
            return DyeColor.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return DyeColor.BLACK;
        }
    }

    private static @NotNull Component component(@NotNull String json) {
        try {
            return GsonComponentSerializer.gson().deserialize(json);
        } catch (RuntimeException e) {
            return Component.text(json);
        }
    }

    /**
     * Moves the items of the events that can be carried out in full ({@link ItemSelection}). Should the
     * inventory then take or give fewer than it seemed to, nothing is moved at all.
     */
    private @NotNull Outcome adjustItems(@NotNull Block block, @NotNull PlannedChange.AdjustItems adjust,
            @NotNull RunState run) {
        if (adjust.delta() == 0) {
            return Outcome.done(Effect.NONE, adjust);
        }
        Optional<ItemStack> kind = BlockInventories.item(adjust);
        if (kind.isEmpty()) {
            return Outcome.left(Unapplied.Reason.FAILED, block.getWorld(), adjust);
        }
        // Asked first: it loads the other half of a double chest, which the inventory leaves out otherwise.
        Optional<Block> otherHalf = ChestHalves.other(block);
        Optional<ItemStore> store = BlockInventories.store(block).or(() -> HeldItems.at(block));
        if (store.isEmpty()) {
            return Outcome.left(Unapplied.Reason.BLOCK_GONE, block.getWorld(), adjust);
        }
        Unapplied.Reason obstacle = adjust.delta() > 0 ? Unapplied.Reason.NO_ROOM : Unapplied.Reason.ITEMS_GONE;
        int arriving = adjust.changes().stream().mapToInt(event -> Math.max(0, event.delta())).sum();
        ToIntFunction<PlannedChange.ItemEvent> outOfReach =
                event -> run.outOfReach(block, kind.get(), block, event.event())
                        + otherHalf.map(half -> run.outOfReach(half, kind.get(), block, event.event())).orElse(0);
        ItemSelection selection = ItemSelection.of(adjust.changes(), store.get().count(kind.get()),
                store.get().room(kind.get(), arriving), outOfReach);
        if (selection.delta() != 0) {
            store.get().beforeChange(openContainers);
            int moved = store.get().move(kind.get(), selection.delta());
            if (moved != Math.abs(selection.delta())) {
                store.get().move(kind.get(), selection.delta() > 0 ? -moved : moved);
                return Outcome.left(obstacle, block.getWorld(), adjust);
            }
            taken(block, otherHalf, kind.get(), selection, run);
        }
        Effect effect = selection.delta() == 0 ? Effect.NONE : Effect.ITEMS;
        List<Long> settled = selection.applied().stream().map(PlannedChange.ItemEvent::event).toList();
        if (selection.left().isEmpty()) {
            return new Outcome(effect, settled, null);
        }
        if (owed(selection.left()) <= 0 && selection.left().stream().filter(event -> event.delta() < 0)
                .anyMatch(event -> outOfReach.applyAsInt(event) > 0 && outOfReach.applyAsInt(event)
                        == run.elsewhere(block, kind.get(), block, event.event())
                        + otherHalf.map(half -> run.elsewhere(half, kind.get(), block, event.event())).orElse(0))) {
            // Gone before the ones that are here came back. The next run would not know that, and take these for them.
            return writtenOff(effect, adjust, selection.left(), run);
        }
        int missing = Math.abs(selection.left().stream().mapToInt(PlannedChange.ItemEvent::delta).sum());
        return new Outcome(effect, settled, new Unapplied(obstacle, block.getWorld().getName(), block.getX(),
                block.getY(), block.getZ(), adjust.material(), missing, selection.left().size()));
    }

    /** Notes which of the items put back by this run were just taken out again. */
    private static void taken(@NotNull Block block, @NotNull Optional<Block> otherHalf, @NotNull ItemStack kind,
            @NotNull ItemSelection selection, @NotNull RunState run) {
        int left = -selection.delta();
        for (PlannedChange.ItemEvent event : selection.applied()) {
            int part = Math.min(left, -event.delta());
            if (part > 0) {
                int rest = run.taken(block, kind, part, block, event.event());
                if (otherHalf.isPresent()) {
                    rest = run.taken(otherHalf.get(), kind, rest, block, event.event());
                }
                left -= part - rest;
            }
        }
    }

    /**
     * Ends the item events of a container that is replaced next, for another run of the same command would apply
     * them to the container put back. What could not be taken out of it is gone, and what had no room in it goes
     * along with the rest of its items. The events left count together: a withdrawal is only owed what the deposits
     * next to it did not bring in.
     */
    private static @NotNull Outcome closed(@NotNull Block block, @NotNull PlannedChange.AdjustItems adjust,
            @NotNull Outcome outcome, @NotNull RunState run) {
        if (outcome.unapplied() == null) {
            return outcome;
        }
        Set<Long> settled = new HashSet<>(outcome.settled());
        List<PlannedChange.ItemEvent> left = adjust.changes().stream()
                .filter(event -> !settled.contains(event.event())).toList();
        int owed = owed(left);
        if (owed <= 0) {
            return writtenOff(outcome.effect(), adjust, left, run);
        }
        Optional<ItemStack> kind = BlockInventories.item(adjust);
        if (kind.isEmpty()) {
            return outcome;
        }
        run.carry(block, new RunState.Carried(kind.get(), owed,
                left.stream().map(PlannedChange.ItemEvent::event).toList()));
        return new Outcome(outcome.effect(), outcome.settled(), null);
    }

    private static int owed(@NotNull List<PlannedChange.ItemEvent> events) {
        return events.stream().mapToInt(PlannedChange.ItemEvent::delta).sum();
    }

    /** Ends events whose items are gone for good: they are settled, and an undo does not create the items. */
    private static @NotNull Outcome writtenOff(@NotNull Effect effect, @NotNull PlannedChange.AdjustItems adjust,
            @NotNull List<PlannedChange.ItemEvent> left, @NotNull RunState run) {
        run.limits().skip(left.stream().map(PlannedChange.ItemEvent::event).toList());
        return Outcome.done(effect, adjust);
    }

    /** Only a rollback changes entities, so an undo has nothing to do for them. */
    private static @NotNull Outcome entity(@NotNull Outcome outcome, @NotNull UndoLimits limits) {
        limits.skip(outcome.settled());
        return outcome;
    }

    private @NotNull Outcome spawn(@NotNull World world, @NotNull PlannedChange.SpawnEntity spawn) {
        Entity entity = entityBytes.deserialize(spawn.entity(), world);
        if (!entity.spawnAt(RespawnLocations.of(entity, world, spawn.x(), spawn.y(), spawn.z()))) {
            return Outcome.left(Unapplied.Reason.FAILED, world, spawn);
        }
        settle(entity);
        return Outcome.done(Effect.ENTITY, spawn);
    }

    /**
     * Puts a respawned entity at rest: snapshots from earlier builds still carry the moment of the kill
     * (burning, falling, moving, zero health).
     */
    private static void settle(@NotNull Entity entity) {
        entity.setVelocity(new Vector());
        entity.setFallDistance(0);
        entity.setFireTicks(0);
        if (entity instanceof LivingEntity living && living.getHealth() <= 0) {
            living.setHealth(maxHealth().map(living::getAttribute).map(AttributeInstance::getValue).orElse(1.0));
        }
    }

    /**
     * The max health attribute, looked up by key: Minecraft 1.21.2 renamed it from {@code generic.max_health}
     * to {@code max_health}, and Paper renamed the constant with it.
     */
    private static @NotNull Optional<Attribute> maxHealth() {
        return Stream.of("max_health", "generic.max_health").map(NamespacedKey::minecraft)
                .map(Registry.ATTRIBUTE::get).filter(Objects::nonNull).findFirst();
    }

    /** Removes an entity owned by the current region; one that is gone already is done. Never a player. */
    private @NotNull Outcome remove(@NotNull World world, @NotNull PlannedChange.RemoveEntity remove) {
        Entity entity = world.getEntity(remove.entity());
        if (entity == null || entity instanceof Player) {
            return Outcome.done(Effect.NONE, remove);
        }
        if (!plugin.getServer().isOwnedByCurrentRegion(entity)) {
            return Outcome.left(Unapplied.Reason.OUT_OF_REACH, world, remove);
        }
        if (entity instanceof InventoryHolder holder) {
            // Its items drop, which closes it for whoever has it open.
            openContainers.beforeChange(holder.getInventory());
        }
        entity.remove();
        return Outcome.done(Effect.ENTITY, remove);
    }
}
