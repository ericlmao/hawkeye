package gg.moonrise.hawkeye.core.service.capture;

import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * Serializes the item copies capture left for the writer ({@link DeferredPayload}), remembering the ones used last:
 * hopper chains and farms move the same items over and over, many of them at the same time, and finding a stack by
 * its hash and comparing it ({@link ItemStack#isSimilar}, the server's component equality) costs a small part of
 * writing one as NBT (Paper's codec, a gzip round trip). Only the writer calls it, so the lock is never contended.
 */
@SpringComponent
public final class ItemEncoder {

    /** How many items are remembered. */
    private static final int REMEMBERED = 1024;
    /** How many bytes of them. */
    private static final int REMEMBERED_BYTES = 8 * 1024 * 1024;
    /** Larger encodings (a shulker box of written books) are not remembered. */
    private static final int MAX_ITEM_BYTES = 64 * 1024;

    /** The encodings by item, the one not used for longest first. */
    private final Map<Known, byte[]> encoded = new LinkedHashMap<>(16, 0.75f, true);
    private int encodedBytes;

    /**
     * The raw NBT of an item copy ({@link ItemBytes#serialize}), or the bytes of a similar copy of the same amount
     * serialized before. The returned array is shared and must not be changed.
     *
     * @param copy a non-empty stack nothing else changes any more
     * @return its raw NBT
     */
    public synchronized byte @NotNull [] serialize(@NotNull ItemStack copy) {
        Known item = new Known(copy, copy.hashCode());
        byte[] known = encoded.get(item);
        if (known != null) {
            return known;
        }
        byte[] bytes = ItemBytes.serialize(copy);
        if (bytes.length <= MAX_ITEM_BYTES) {
            encoded.put(item, bytes);
            encodedBytes += bytes.length;
            forgetOldest();
        }
        return bytes;
    }

    private void forgetOldest() {
        Iterator<byte[]> oldest = encoded.values().iterator();
        while (encoded.size() > REMEMBERED || encodedBytes > REMEMBERED_BYTES) {
            encodedBytes -= oldest.next().length;
            oldest.remove();
        }
    }

    /**
     * A stack as a key, hashed once: the hash goes through all its components.
     *
     * @param item the stack
     * @param hash its hash
     */
    private record Known(@NotNull ItemStack item, int hash) {

        @Override
        public boolean equals(Object other) {
            return other instanceof Known known && hash == known.hash && item.getAmount() == known.item.getAmount()
                    && item.isSimilar(known.item);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
