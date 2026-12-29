package gg.moonrise.hawkeye.core.service.rollback.plan;

import gg.moonrise.hawkeye.core.service.rollback.RollbackMode;
import gg.moonrise.hawkeye.core.service.rollback.RollbackOrigin;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignSides;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jetbrains.annotations.NotNull;

/**
 * Collects the events of one rollback or restore, page by page, and turns them into a
 * {@link RollbackPlan}. The result does not depend on the order events are added in. Not
 * thread-safe: one builder per operation, fed from one thread.
 *
 * <p>Per block position a rollback puts back the "before" of the oldest matching event (the broken
 * block of a break, the replaced block of a place or change) and a restore the "after" of the newest
 * (what a break left, the placed or changed block). Sign edits only change text: a rollback writes
 * each side as it was before the oldest edit that changed it, a restore as it was after the newest.
 * A broken container gets its recorded contents back and a broken sign its text.
 *
 * <p>Container changes are summed per kind of item, each sum keeping the events it is made of. When a container
 * was broken and replaced, they are divided by the container they happened in ({@link ContainerHistory}): the
 * changes of the one standing there now are reversed first, then it is replaced, then the changes of the one put
 * back follow. Changes in containers that came and went in between go with the block change.
 *
 * <p>Entities change on rollback only: a killed or removed entity is spawned again from its recorded
 * bytes, and a placed or spawned one is removed by its UUID. A restore leaves entity events alone and
 * flagged, because it cannot tell the respawned entity from the original.
 */
public final class PlanBuilder {

    private static final String AIR = "minecraft:air";
    private static final Set<String> ITEM_ENTITIES = Set.of("minecraft:item_frame", "minecraft:glow_item_frame",
            "minecraft:armor_stand", "minecraft:chest_minecart", "minecraft:hopper_minecart", "minecraft:donkey",
            "minecraft:mule", "minecraft:llama", "minecraft:trader_llama");
    private static final byte[] NO_ITEM = new byte[0];

    private final @NotNull RollbackMode mode;
    private final @NotNull PlanOptions options;
    private final @NotNull ItemBlocks itemBlocks;
    private final @NotNull UndoLimits limits;
    private final Map<BlockKey, Site> sites = new HashMap<>();
    private final List<Located> respawns = new ArrayList<>();
    /** The events of the respawns of entities that hold items, by position. */
    private final Map<BlockKey, List<Long>> removedEntities = new HashMap<>();
    private final List<Located> removals = new ArrayList<>();

    /**
     * An empty builder.
     *
     * @param mode       rollback or restore
     * @param options    what to include and where to start
     * @param itemBlocks which block states hold items
     * @param limits     what the undone operation left for this one, empty when it is not an undo
     */
    public PlanBuilder(@NotNull RollbackMode mode, @NotNull PlanOptions options, @NotNull ItemBlocks itemBlocks,
            @NotNull UndoLimits limits) {
        this.mode = mode;
        this.options = options;
        this.itemBlocks = itemBlocks;
        this.limits = limits;
    }

    /**
     * Adds a matching event; events that rollback and restore do not reverse are ignored.
     *
     * @param event the event
     */
    public void add(@NotNull StoredEvent event) {
        if (!event.action().reversible()) {
            return;
        }
        switch (event.action().family()) {
            case BLOCK -> site(event).blocks().add(event);
            case CONTAINER -> addItems(event);
            case ENTITY -> addEntity(event);
            default -> {
                // Item, message, session and snapshot actions are never reversible.
            }
        }
    }

    /**
     * Builds the plan from everything added so far.
     *
     * @return the plan
     */
    public @NotNull RollbackPlan build() {
        Map<ChunkKey, ChunkChanges> chunks = new HashMap<>();
        sites.entrySet().stream()
                .filter(site -> !limits.superseded(site.getKey().world(), site.getKey().position()))
                .forEach(site -> plan(chunk(chunks, site.getKey().world(), site.getKey().position()), site.getKey(),
                        site.getValue()));
        respawns.forEach(located -> chunk(chunks, located.world(), located.change().position()).respawns()
                .add(located.change()));
        removals.forEach(located -> chunk(chunks, located.world(), located.change().position()).removals()
                .add(located.change()));
        List<ChunkPlan> ordered = chunks.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(chunkOrder()))
                .map(entry -> entry.getValue().plan(entry.getKey(), mode == RollbackMode.ROLLBACK))
                .toList();
        return new RollbackPlan(mode, ordered);
    }

    private @NotNull Site site(@NotNull StoredEvent event) {
        return sites.computeIfAbsent(new BlockKey(event.world(), event.position()),
                key -> new Site(new ArrayList<>(2), new ArrayList<>(0)));
    }

    /** Plans one position: its block, and the items of the containers that stood there. */
    private void plan(@NotNull ChunkChanges chunk, @NotNull BlockKey key, @NotNull Site site) {
        long position = key.position();
        List<StoredEvent> history = oldestFirst(site.blocks());
        List<StoredEvent> items = oldestFirst(site.items());
        List<StoredEvent> changes = history.stream().filter(event -> event.action() != Action.SIGN_EDIT).toList();
        boolean rollback = mode == RollbackMode.ROLLBACK;
        if (changes.isEmpty()) {
            if (!history.isEmpty()) {
                chunk.blocks().add(new PlannedChange.SetSignText(position, rollback
                        ? textBefore(history) : textAfter(history), ids(history)));
            }
            (rollback ? chunk.items() : chunk.itemsFirst()).addAll(adjustments(position, items, false));
            return;
        }
        List<StoredEvent> ofEntities = heldByEntities(key, changes, items);
        Set<Long> entityEvents = Set.copyOf(ids(ofEntities));
        chunk.entityItems().addAll(adjustments(position, ofEntities, false));
        ContainerHistory containers = ContainerHistory.of(mode, changes.stream().map(PlanBuilder::step).toList(),
                items.stream().filter(item -> !entityEvents.contains(item.id())).toList(), itemBlocks);
        String standing = rollback ? after(changes.getLast()) : before(changes.getFirst());
        String recorded = rollback ? before(changes.getFirst()) : after(changes.getLast());
        Optional<UndoLimits.Displaced> displaced = limits.container(key.world(), position);
        boolean stands = itemBlocks.holdsItems(standing);
        boolean holds = itemBlocks.holdsItems(displaced.map(UndoLimits.Displaced::state).orElse(recorded));
        boolean goes = stands && !holds;
        boolean returnsFirst = !rollback && !stands && holds;
        for (PlannedChange.AdjustItems change : adjustments(position, containers.current(), true)) {
            // What was put in through half a double chest can lie in the other half, which is back by then.
            (goes && change.delta() < 0 ? chunk.items() : chunk.replaced()).add(change);
        }
        List<Long> events = new ArrayList<>(ids(history));
        events.addAll(ids(containers.between()));
        Stream.concat(containers.arriving().stream(), containers.leaving().stream())
                .forEach(held -> events.addAll(ids(held.items())));
        for (List<StoredEvent> lifetime : containers.strays()) {
            for (PlannedChange.AdjustItems stray : adjustments(position, lifetime, !rollback)) {
                // What was stolen from a container that is gone belongs into the one a rollback puts back, and a
                // restore takes it out of there again. What was put into it is gone with it.
                if (rollback ? stray.delta() <= 0 : stray.delta() >= 0) {
                    events.addAll(stray.events());
                } else {
                    (rollback ? chunk.items() : chunk.replaced()).add(stray);
                }
            }
        }
        List<ContainerSwap.Returned> arriving = arriving(key, containers.arriving());
        List<ContainerSwap.Returned> leaving = returned(position, containers.leaving());
        // What is in a container that an undone operation set can be from any time: that one put it there.
        List<ContainerSwap.Dropped> dropped = limits.dropped(key.world(), position);
        ContainerSwap swap = arriving.isEmpty() && leaving.isEmpty() && dropped.isEmpty() && !stands
                && containers.present().equals(ContainerSwap.Span.ALWAYS) ? ContainerSwap.NONE
                : new ContainerSwap(arriving, leaving, displaced.isPresent() ? ContainerSwap.Span.ALWAYS
                : containers.present(), goes, dropped);
        PlannedChange.SetBlock set = setBlock(position, history, swap, events);
        (goes ? chunk.goingContainers() : returnsFirst ? chunk.containersFirst() : chunk.blocks())
                .add(displaced.map(found -> new PlannedChange.SetBlock(position, found.state(),
                        set.renewed() || !type(found.state()).equals(type(standing)) ? found.data() : NO_ITEM,
                        SignPatch.NONE, swap, set.renewed(), events)).orElse(set));
        (returnsFirst ? chunk.itemsFirst() : chunk.items()).addAll(adjustments(position, containers.result(), false));
    }

    /**
     * The item events of a frame, a stand or a chest minecart that comes back: it was removed at a time when no
     * container stood at the position.
     */
    private @NotNull List<StoredEvent> heldByEntities(@NotNull BlockKey key, @NotNull List<StoredEvent> changes,
            @NotNull List<StoredEvent> items) {
        List<StoredEvent> held = new ArrayList<>();
        // Removals, changes and items all go by time, so a place with very many of them is walked through once.
        int change = 0;
        int item = 0;
        for (long until : removedEntities.getOrDefault(key, List.of()).stream().sorted().toList()) {
            while (change < changes.size() && changes.get(change).id() < until) {
                change++;
            }
            String standing = change == 0 ? before(changes.getFirst()) : after(changes.get(change - 1));
            if (itemBlocks.holdsItems(standing)) {
                continue;
            }
            long since = change == 0 ? Long.MIN_VALUE : changes.get(change - 1).id();
            for (; item < items.size() && items.get(item).id() < until; item++) {
                if (items.get(item).id() > since) {
                    held.add(items.get(item));
                }
            }
        }
        return held;
    }

    /** What the containers that come back held; for an undo, what the undone operation found in them. */
    private @NotNull List<ContainerSwap.Returned> arriving(@NotNull BlockKey key,
            @NotNull List<ContainerHistory.Held> recorded) {
        return limits.contents(key.world(), key.position()).map(found -> List.of(new ContainerSwap.Returned(found,
                ContainerSwap.Span.ALWAYS, List.of(), List.of())))
                .orElseGet(() -> returned(key.position(), recorded));
    }

    private static @NotNull List<ContainerSwap.Returned> returned(long position,
            @NotNull List<ContainerHistory.Held> recorded) {
        return recorded.stream().map(held -> new ContainerSwap.Returned(held.slots(), held.span(),
                adjustments(position, held.items(), false, RollbackMode.ROLLBACK), held.brought())).toList();
    }

    private @NotNull List<PlannedChange.AdjustItems> adjustments(long position, @NotNull List<StoredEvent> events,
            boolean replaced) {
        return adjustments(position, events, replaced, mode);
    }

    /** The item events of one container, summed per kind of item. */
    private static @NotNull List<PlannedChange.AdjustItems> adjustments(long position,
            @NotNull List<StoredEvent> events, boolean replaced, @NotNull RollbackMode mode) {
        Map<ItemKey, List<PlannedChange.ItemEvent>> kinds = new LinkedHashMap<>();
        for (StoredEvent event : events) {
            // A rollback takes deposited items out and puts withdrawn ones back; a restore does the opposite.
            boolean out = (event.action() == Action.CONTAINER_DEPOSIT) == (mode == RollbackMode.ROLLBACK);
            byte[] item = payload(event).orElse(null) instanceof Payload.Item stack ? stack.bytes() : NO_ITEM;
            kinds.computeIfAbsent(new ItemKey(event.subject(), ByteBuffer.wrap(item)), key -> new ArrayList<>(1))
                    .add(new PlannedChange.ItemEvent(event.id(), out ? -event.amount() : event.amount()));
        }
        List<PlannedChange.AdjustItems> changes = new ArrayList<>(kinds.size());
        kinds.forEach((kind, parts) -> changes.add(new PlannedChange.AdjustItems(position, kind.material(),
                bytes(kind.item()), parts, replaced)));
        return changes;
    }

    private void addItems(@NotNull StoredEvent event) {
        if (options.restoreContainers() && event.amount() > 0 && !event.subject().isEmpty()) {
            site(event).items().add(event);
        }
    }

    private void addEntity(@NotNull StoredEvent event) {
        // A restore cannot tell a respawned entity from the original, so it leaves entity events alone and
        // flagged.
        if (mode != RollbackMode.ROLLBACK || !options.restoreEntities()) {
            return;
        }
        Optional<Payload> payload = payload(event);
        switch (event.action()) {
            case ENTITY_KILL, ENTITY_REMOVE -> {
                if (payload.orElse(null) instanceof Payload.Entity entity) {
                    respawns.add(new Located(event.world(), new PlannedChange.SpawnEntity(event.position(),
                            entity.bytes(), event.id())));
                    if (holdsItems(event.subject())) {
                        removedEntities.computeIfAbsent(new BlockKey(event.world(), event.position()),
                                key -> new ArrayList<>(1)).add(event.id());
                    }
                }
            }
            case ENTITY_SPAWN -> {
                if (payload.orElse(null) instanceof Payload.EntityRef ref) {
                    removals.add(new Located(event.world(), new PlannedChange.RemoveEntity(event.position(),
                            ref.uuid(), event.id())));
                }
            }
            default -> {
                // The other entity actions (shear, name, leash, tame, dye) are not reversible.
            }
        }
    }

    /** Whether what was put into an entity of this type is recorded at the block it is in. */
    private static boolean holdsItems(@NotNull String entity) {
        return ITEM_ENTITIES.contains(entity) || entity.endsWith("chest_boat") || entity.endsWith("chest_raft");
    }

    private @NotNull PlannedChange.SetBlock setBlock(long position, @NotNull List<StoredEvent> history,
            @NotNull ContainerSwap swap, @NotNull List<Long> events) {
        boolean rollback = mode == RollbackMode.ROLLBACK;
        // Read from the state to set: oldest first for a rollback, newest first for a restore.
        List<StoredEvent> order = rollback ? history : history.reversed();
        StoredEvent nearest = order.stream().filter(event -> event.action() != Action.SIGN_EDIT).findFirst()
                .orElseThrow();
        int end = 0;
        while (end < order.size() && keepsBlock(order.get(end))) {
            end++;
        }
        // The event that broke (rollback) or placed (restore) the block set here knows what it held; text edits on
        // the way there are newer (rollback) or older (restore) than the text to write.
        Optional<StoredEvent> edge = end < order.size() ? Optional.of(order.get(end)) : Optional.empty();
        SignPatch edits = rollback ? textBefore(order.subList(0, end))
                : nearest.action() == Action.BLOCK_BREAK ? SignPatch.NONE
                : textAfter(order.subList(0, end).reversed());
        Held held = edge.filter(event -> (event.action() == Action.BLOCK_BREAK) == rollback).map(PlanBuilder::held)
                .orElse(Held.NOTHING);
        boolean renewed = history.stream().anyMatch(event -> event.action() == Action.BLOCK_BREAK
                || event.action() == Action.BLOCK_PLACE || changedWithData(event));
        return new PlannedChange.SetBlock(position, rollback ? before(nearest) : after(nearest), held.data(),
                held.sign().overriddenBy(edits), swap, renewed, events);
    }

    /** Whether a change (a paste over a solid block) brought a block with data of its own. */
    private static boolean changedWithData(@NotNull StoredEvent event) {
        return event.action() == Action.BLOCK_CHANGE && payload(event).isPresent();
    }

    /** Whether the block stayed the same one, with its own data, through an event: an edit, or water poured in. */
    private boolean keepsBlock(@NotNull StoredEvent event) {
        if (event.action() == Action.SIGN_EDIT) {
            return true;
        }
        String before = before(event);
        String after = after(event);
        return event.action() == Action.BLOCK_CHANGE && !changedWithData(event) && (type(before).equals(type(after))
                || itemBlocks.holdsItems(before) && itemBlocks.holdsItems(after));
    }

    private static @NotNull String type(@NotNull String state) {
        int properties = state.indexOf('[');
        return properties < 0 ? state : state.substring(0, properties);
    }

    /** What the block an event broke or placed held beyond its items. */
    private static @NotNull Held held(@NotNull StoredEvent event) {
        return switch (payload(event).orElse(null)) {
            case Payload.Sign sign -> new Held(sign.data(), SignPatch.full(textOf(sign), sign.style()));
            case Payload.Inventory inventory -> new Held(inventory.data(), SignPatch.NONE);
            case null, default -> Held.NOTHING;
        };
    }

    /** A block change as the container history reads it. */
    private static ContainerHistory.@NotNull BlockStep step(@NotNull StoredEvent event) {
        List<Payload.Slot> contents = payload(event).orElse(null) instanceof Payload.Inventory inventory
                ? inventory.slots() : List.of();
        boolean broke = event.action() == Action.BLOCK_BREAK;
        return new ContainerHistory.BlockStep(event.id(), before(event), after(event), broke ? contents : List.of(),
                broke ? List.of() : contents);
    }

    private static @NotNull String before(@NotNull StoredEvent event) {
        return event.action() == Action.BLOCK_BREAK ? event.subject() : secondaryOrAir(event);
    }

    private static @NotNull String after(@NotNull StoredEvent event) {
        return event.action() == Action.BLOCK_BREAK ? secondaryOrAir(event) : event.subject();
    }

    /** Each side as it was before the oldest of these edits that changed it. */
    private static @NotNull SignPatch textBefore(@NotNull List<StoredEvent> edits) {
        SidePicker picker = new SidePicker();
        edits.forEach(edit -> picker.offer(edit, true));
        return picker.patch();
    }

    /** Each side as it was after the newest of these edits that changed it. */
    private static @NotNull SignPatch textAfter(@NotNull List<StoredEvent> edits) {
        SidePicker picker = new SidePicker();
        edits.reversed().forEach(edit -> picker.offer(edit, false));
        return picker.patch();
    }

    /** The text of a broken or placed sign: on one of the two sides of the change, the other one empty. */
    private static @NotNull SignSides textOf(@NotNull Payload.Sign sign) {
        return sign.after().isEmpty() ? sign.before() : sign.after();
    }

    private static @NotNull String secondaryOrAir(@NotNull StoredEvent event) {
        return event.secondaryValue().filter(state -> !state.isEmpty()).orElse(AIR);
    }

    private static @NotNull Optional<Payload> payload(@NotNull StoredEvent event) {
        try {
            return event.payload();
        } catch (RuntimeException e) {
            // A payload this build cannot read restores like an event without one.
            return Optional.empty();
        }
    }

    private static @NotNull List<StoredEvent> oldestFirst(@NotNull List<StoredEvent> events) {
        return events.stream().sorted(Comparator.comparingLong(StoredEvent::id)).toList();
    }

    private static @NotNull List<Long> ids(@NotNull List<StoredEvent> events) {
        return events.stream().map(StoredEvent::id).toList();
    }

    private static byte @NotNull [] bytes(@NotNull ByteBuffer buffer) {
        byte[] out = new byte[buffer.remaining()];
        buffer.duplicate().get(out);
        return out;
    }

    private static @NotNull ChunkChanges chunk(@NotNull Map<ChunkKey, ChunkChanges> chunks, @NotNull String world,
            long position) {
        return chunks.computeIfAbsent(new ChunkKey(world, BlockPositions.chunkX(position),
                BlockPositions.chunkZ(position)), key -> new ChunkChanges(new ArrayList<>(), new ArrayList<>(),
                new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
                new ArrayList<>(), new ArrayList<>()));
    }

    private @NotNull Comparator<ChunkKey> chunkOrder() {
        Comparator<ChunkKey> fixed = Comparator.comparing(ChunkKey::world)
                .thenComparingInt(ChunkKey::chunkX)
                .thenComparingInt(ChunkKey::chunkZ);
        Optional<RollbackOrigin> origin = options.originValue();
        if (origin.isEmpty()) {
            return fixed;
        }
        String world = origin.get().world();
        int originX = origin.get().x() >> 4;
        int originZ = origin.get().z() >> 4;
        Comparator<ChunkKey> otherWorldsLast = Comparator.comparing(key -> !key.world().equals(world));
        return otherWorldsLast
                .thenComparingLong(key -> key.world().equals(world) ? distance(key, originX, originZ) : 0L)
                .thenComparing(fixed);
    }

    private static long distance(@NotNull ChunkKey key, int chunkX, int chunkZ) {
        long dx = (long) key.chunkX() - chunkX;
        long dz = (long) key.chunkZ() - chunkZ;
        return dx * dx + dz * dz;
    }

    /** Picks, per sign side, the first offered edit that changed it. */
    private static final class SidePicker {

        private List<String> front = List.of();
        private List<String> back = List.of();
        private boolean frontSet;
        private boolean backSet;

        private void offer(@NotNull StoredEvent edit, boolean before) {
            if (!(payload(edit).orElse(null) instanceof Payload.Sign sign)) {
                return;
            }
            SignSides chosen = before ? sign.before() : sign.after();
            if (!frontSet && !sign.before().front().equals(sign.after().front())) {
                front = chosen.front();
                frontSet = true;
            }
            if (!backSet && !sign.before().back().equals(sign.after().back())) {
                back = chosen.back();
                backSet = true;
            }
        }

        private @NotNull SignPatch patch() {
            return new SignPatch(new SignSides(front, back), frontSet, backSet, null);
        }
    }

    /** A block's own data and sign text. */
    private record Held(byte @NotNull [] data, @NotNull SignPatch sign) {

        private static final Held NOTHING = new Held(NO_ITEM, SignPatch.NONE);
    }

    private record BlockKey(@NotNull String world, long position) {
    }

    /** The events of one position. */
    private record Site(@NotNull List<StoredEvent> blocks, @NotNull List<StoredEvent> items) {
    }

    private record ItemKey(@NotNull String material, @NotNull ByteBuffer item) {
    }

    private record ChunkKey(@NotNull String world, int chunkX, int chunkZ) {
    }

    private record Located(@NotNull String world, @NotNull PlannedChange change) {
    }

    /**
     * The changes of one chunk by the step they belong to. Half a double chest may hold what is recorded at the other,
     * so containers that go come after the item removals of a rollback. A restore puts items in where they were before
     * a container was replaced or broken beside them: after the containers that come back, before all others change.
     * The items of entities come last of the items, when no container is in their place any more.
     */
    private record ChunkChanges(@NotNull List<PlannedChange> replaced, @NotNull List<PlannedChange> containersFirst,
            @NotNull List<PlannedChange> itemsFirst, @NotNull List<PlannedChange> blocks,
            @NotNull List<PlannedChange> goingContainers, @NotNull List<PlannedChange> respawns,
            @NotNull List<PlannedChange> items, @NotNull List<PlannedChange> entityItems,
            @NotNull List<PlannedChange> removals) {

        /** Items are taken out before others are put in, so a swap in a full chest finds its slot free again. */
        private static final Comparator<PlannedChange> TAKEN_OUT_FIRST =
                Comparator.comparingInt(change -> takesOut(change) ? 0 : 1);

        private static boolean takesOut(@NotNull PlannedChange change) {
            return change instanceof PlannedChange.AdjustItems items && items.delta() < 0;
        }

        private @NotNull ChunkPlan plan(@NotNull ChunkKey key, boolean rollback) {
            Comparator<PlannedChange> byPosition = Comparator.comparingLong(PlannedChange::position);
            Map<Boolean, List<PlannedChange>> moves = items.stream().sorted(byPosition)
                    .collect(Collectors.partitioningBy(ChunkChanges::takesOut));
            List<PlannedChange> changes = new ArrayList<>(replaced.size() + containersFirst.size() + itemsFirst.size()
                    + blocks.size() + goingContainers.size() + respawns.size() + items.size() + entityItems.size()
                    + removals.size());
            replaced.stream().sorted(TAKEN_OUT_FIRST.thenComparing(byPosition)).forEach(changes::add);
            containersFirst.stream().sorted(byPosition).forEach(changes::add);
            itemsFirst.stream().sorted(TAKEN_OUT_FIRST.thenComparing(byPosition)).forEach(changes::add);
            blocks.stream().sorted(byPosition).forEach(changes::add);
            changes.addAll(respawns);
            changes.addAll(moves.get(true));
            if (!rollback) {
                changes.addAll(moves.get(false));
            }
            goingContainers.stream().sorted(byPosition).forEach(changes::add);
            if (rollback) {
                changes.addAll(moves.get(false));
            }
            entityItems.stream().sorted(TAKEN_OUT_FIRST).forEach(changes::add);
            changes.addAll(removals);
            return new ChunkPlan(key.world(), key.chunkX(), key.chunkZ(), changes);
        }
    }
}
