package gg.moonrise.hawkeye.core.service.capture;

import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * An event's payload as copies taken on the event's thread, encoded later, on the writer's thread or one that works
 * ahead of it, by the first event that needs it (a transfer's withdrawal and deposit share one). Copying a stack is cheap (Paper copies a
 * stack's components on write); serializing it (the server's NBT codec) is the costly part and no
 * longer runs on the game thread. The copies are released once encoded.
 *
 * <p>A copy is as deep as the server makes it: components are immutable values except a plugin that changes a
 * stack's custom data in place through the server's internals, which would race with the writer.
 */
@Slf4j
public abstract sealed class DeferredPayload {

    private static final byte[] NOTHING = {};

    private volatile boolean done;
    private byte @Nullable [] encoded;
    private int leftOut;

    /**
     * A payload already built (a sign's text), with no items to serialize: the writer only encodes it.
     *
     * @param payload the payload
     * @return it, deferred in name only
     */
    public static @NotNull DeferredPayload ready(@NotNull Payload payload) {
        return new Ready(payload);
    }

    /**
     * One item of a moved stack ({@link Payload.Item}).
     *
     * @param item a stack with components; its amount is ignored
     * @return the payload
     */
    public static @NotNull DeferredPayload item(@NotNull ItemStack item) {
        return new OneItem(item.asOne(), null);
    }

    /**
     * One item of a stack moved in or out of a virtual container ({@link Payload.VirtualItem}). When the item cannot
     * be serialized the event keeps the container's label without the item.
     *
     * @param container the inventory's label
     * @param item      a stack with components; its amount is ignored
     * @return the payload
     */
    public static @NotNull DeferredPayload virtualItem(@NotNull String container, @NotNull ItemStack item) {
        return new OneItem(item.asOne(), container);
    }

    /**
     * What a block holds ({@link Payload.Inventory}), or nothing when no slot holds an item and there is no data.
     *
     * @param slots copies of the non-empty slots
     * @param data  an item carrying the block's own data, or {@code null} for none
     * @return the payload
     */
    public static @NotNull DeferredPayload inventory(@NotNull List<ItemSlot> slots, @Nullable ItemStack data) {
        return new BlockHeld(List.copyOf(slots), data);
    }

    /**
     * What a player carried ({@link Payload.Snapshot}).
     *
     * @param detail what the moment was, or empty
     * @param slots  copies of the non-empty slots
     * @return the payload
     */
    public static @NotNull DeferredPayload snapshot(@NotNull String detail, @NotNull List<ItemSlot> slots) {
        return new Carried(List.copyOf(slots), detail);
    }

    /**
     * The encoded payload, built on the first call. A slot that cannot be serialized is left out (a snapshot's
     * items in it are counted in {@link #leftOut}); a payload that cannot be built at all is logged and left out
     * of the event.
     *
     * @param items the writer's item serializer
     * @return the payload bytes, or {@code null} for none
     */
    public final synchronized byte @Nullable [] encoded(@NotNull ItemEncoder items) {
        if (!done) {
            leftOut = 0;
            Payload payload;
            try {
                payload = build(items);
            } catch (Exception | LinkageError | AssertionError | VirtualMachineError e) {
                // A serializer's error must not stop the writer, which would lose the batch it was taking.
                log.warn("Could not serialize an event's items; it is recorded without them", e);
                payload = fallback();
            }
            finish(payload);
        }
        return encoded;
    }

    /**
     * The encoded payload with its items left out when it is not encoded yet, as when they cannot be serialized
     * (a snapshot keeps its detail and counts its items in {@link #leftOut}); an encoded payload is returned as
     * it is.
     *
     * @return the payload bytes, or {@code null} for none
     */
    public final synchronized byte @Nullable [] encodedWithoutItems() {
        if (!done) {
            leftOut = 0;
            finish(withoutItems());
        }
        return encoded;
    }

    /**
     * Whether no item is left to serialize, so {@link #encoded} loses nothing to {@link #encodedWithoutItems}.
     *
     * @return {@code true} for a payload built without items, or after the first {@link #encoded} or
     *         {@link #encodedWithoutItems}
     */
    public final boolean isEncoded() {
        return done || this instanceof Ready;
    }

    private void finish(@Nullable Payload payload) {
        encoded = payload == null ? null : PayloadCodec.encode(payload);
        // Last: when the encoding fails, the copies are still there for another attempt.
        done = true;
        release();
    }

    /**
     * Items left out of a snapshot because their slot could not be serialized.
     *
     * @return the count, after {@link #encoded}
     */
    public final synchronized int leftOut() {
        return leftOut;
    }

    /** Builds the payload from the copies. */
    abstract @Nullable Payload build(@NotNull ItemEncoder items);

    /** What is recorded when {@link #build} fails. */
    @Nullable Payload fallback() {
        return null;
    }

    /** What is recorded when there is no time left to serialize the items. */
    @Nullable Payload withoutItems() {
        return fallback();
    }

    /** Drops the copies once the payload is encoded. */
    abstract void release();

    /**
     * A copy of a non-empty slot.
     *
     * @param index the slot index
     * @param item  a copy of the slot's stack, with its amount
     */
    public record ItemSlot(int index, @NotNull ItemStack item) {

        /**
         * Copies a slot's stack.
         *
         * @param index the slot index
         * @param item  the stack, left as it is
         * @return the copy
         */
        public static @NotNull ItemSlot copy(int index, @NotNull ItemStack item) {
            return new ItemSlot(index, item.clone());
        }
    }

    private static final class Ready extends DeferredPayload {

        private @Nullable Payload payload;

        Ready(@NotNull Payload payload) {
            this.payload = payload;
        }

        @Override
        @Nullable Payload build(@NotNull ItemEncoder items) {
            return payload;
        }

        @Override
        @Nullable Payload withoutItems() {
            return payload;
        }

        @Override
        void release() {
            payload = null;
        }
    }

    private static final class OneItem extends DeferredPayload {

        private final @Nullable String container;
        private @Nullable ItemStack item;

        OneItem(@NotNull ItemStack item, @Nullable String container) {
            this.item = item;
            this.container = container;
        }

        @Override
        @Nullable Payload build(@NotNull ItemEncoder items) {
            byte[] bytes = items.serialize(Objects.requireNonNull(item));
            return container == null ? new Payload.Item(bytes) : new Payload.VirtualItem(container, bytes);
        }

        @Override
        @Nullable Payload fallback() {
            return container == null ? null : new Payload.VirtualItem(container, new byte[0]);
        }

        @Override
        void release() {
            item = null;
        }
    }

    private static final class BlockHeld extends DeferredPayload {

        private @Nullable List<ItemSlot> slots;
        private @Nullable ItemStack data;

        BlockHeld(@NotNull List<ItemSlot> slots, @Nullable ItemStack data) {
            this.slots = slots;
            this.data = data;
        }

        @Override
        @Nullable Payload build(@NotNull ItemEncoder items) {
            List<Payload.Slot> built = serialized(Objects.requireNonNull(slots), items);
            byte[] own = data == null ? NOTHING : serialized(data, items).orElse(NOTHING);
            return built.isEmpty() && own.length == 0 ? null : new Payload.Inventory(built, own);
        }

        @Override
        void release() {
            slots = null;
            data = null;
        }
    }

    private static final class Carried extends DeferredPayload {

        private final @NotNull String detail;
        private @Nullable List<ItemSlot> slots;

        Carried(@NotNull List<ItemSlot> slots, @NotNull String detail) {
            this.slots = slots;
            this.detail = detail;
        }

        @Override
        @NotNull Payload build(@NotNull ItemEncoder items) {
            List<ItemSlot> carried = Objects.requireNonNull(slots);
            List<Payload.Slot> built = serialized(carried, items);
            Set<Integer> kept = built.stream().map(Payload.Slot::index).collect(Collectors.toSet());
            // A snapshot's amount counts the items it holds.
            carried.stream().filter(slot -> !kept.contains(slot.index())).forEach(this::leaveOut);
            return new Payload.Snapshot(detail, built);
        }

        @Override
        @NotNull Payload withoutItems() {
            Objects.requireNonNull(slots).forEach(this::leaveOut);
            return new Payload.Snapshot(detail, List.of());
        }

        @Override
        void release() {
            slots = null;
        }
    }

    private static @NotNull List<Payload.Slot> serialized(@NotNull List<ItemSlot> slots, @NotNull ItemEncoder items) {
        List<Payload.Slot> built = new ArrayList<>(slots.size());
        for (ItemSlot slot : slots) {
            serialized(slot.item(), items).ifPresent(bytes -> built.add(new Payload.Slot(slot.index(), bytes)));
        }
        return built;
    }

    private static @NotNull Optional<byte[]> serialized(@NotNull ItemStack item, @NotNull ItemEncoder items) {
        try {
            return Optional.of(items.serialize(item));
        } catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
            log.debug("Could not serialize a {}; the event is recorded without it", item.getType(), e);
            return Optional.empty();
        } catch (OutOfMemoryError e) {
            log.warn("No memory to serialize an item; its event is recorded without it", e);
            return Optional.empty();
        }
    }

    /**
     * Counts items of a slot left out; called under the lock {@link #encoded} or {@link #encodedWithoutItems} holds.
     */
    final void leaveOut(@NotNull ItemSlot slot) {
        leftOut += slot.item().getAmount();
    }
}
