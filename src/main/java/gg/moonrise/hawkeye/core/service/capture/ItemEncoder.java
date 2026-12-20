package gg.moonrise.hawkeye.core.service.capture;

import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import gg.moonrise.moss.spring.SpringComponent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * Serializes the item copies capture left for the writer ({@link DeferredPayload}), remembering the last few: a
 * hopper chain or a farm moves the same item over and over, and comparing two stacks
 * ({@link ItemStack#isSimilar}, the server's component equality) costs a small part of writing one as NBT
 * (Paper's codec, a gzip round trip). Only the writer calls it, so the lock is never contended.
 */
@SpringComponent
public final class ItemEncoder {

    /** How many recent items are remembered. */
    private static final int RECENT = 16;
    /** Larger encodings (a shulker box of written books) are not remembered. */
    private static final int MAX_REMEMBERED_BYTES = 64 * 1024;

    private final ItemStack[] items = new ItemStack[RECENT];
    private final byte[][] encoded = new byte[RECENT][];
    private int next;

    /**
     * The raw NBT of an item copy ({@link ItemBytes#serialize}), or the bytes of a similar copy of the same amount
     * serialized a moment ago. The returned array is shared and must not be changed.
     *
     * @param copy a non-empty stack nothing else changes any more
     * @return its raw NBT
     */
    public synchronized byte @NotNull [] serialize(@NotNull ItemStack copy) {
        for (int i = 0; i < RECENT; i++) {
            ItemStack known = items[i];
            if (known != null && known.getAmount() == copy.getAmount() && known.isSimilar(copy)) {
                return encoded[i];
            }
        }
        byte[] bytes = ItemBytes.serialize(copy);
        if (bytes.length <= MAX_REMEMBERED_BYTES) {
            items[next] = copy;
            encoded[next] = bytes;
            next = (next + 1) % RECENT;
        }
        return bytes;
    }
}
