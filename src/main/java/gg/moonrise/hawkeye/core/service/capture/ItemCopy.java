package gg.moonrise.hawkeye.core.service.capture;

import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A one-item copy of a stack, taken on the event's thread, whose payload is encoded later, on the writer's thread,
 * by the first event that needs it: a transfer's withdrawal and deposit share one copy and one encoding. The copy
 * keeps the event's own stack free to change once the handler returns (Paper copies a stack's components on
 * write, so it is cheap); the encoding (Paper's NBT writer and a gzip round trip) is the costly part and no
 * longer runs on the game thread.
 */
@Slf4j
final class ItemCopy {

    private final @Nullable String container;
    private @Nullable ItemStack item;
    private byte @Nullable [] encoded;

    /**
     * Copies one of the stack's items.
     *
     * @param item      a stack with components ({@link ItemStack#hasItemMeta()}); its amount is ignored
     * @param container the label of the virtual container it moved in or out of ({@link Payload.VirtualItem}),
     *                  or {@code null} for an {@link Payload.Item}
     */
    ItemCopy(@NotNull ItemStack item, @Nullable String container) {
        this.item = item.asOne();
        this.container = container;
    }

    /**
     * The encoded payload, built on the first call; the copy is released then.
     *
     * @return the payload bytes, or {@code null} when the item could not be serialized
     */
    synchronized byte @Nullable [] encoded() {
        ItemStack copy = item;
        if (copy != null) {
            item = null;
            try {
                byte[] bytes = ItemBytes.serialize(copy);
                encoded = PayloadCodec.encode(container == null ? new Payload.Item(bytes)
                        : new Payload.VirtualItem(container, bytes));
            } catch (RuntimeException e) {
                log.warn("Could not serialize a {}; its event is recorded without the item's data", copy.getType(), e);
            }
        }
        return encoded;
    }
}
