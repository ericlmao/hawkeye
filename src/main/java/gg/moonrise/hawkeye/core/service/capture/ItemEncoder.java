package gg.moonrise.hawkeye.core.service.capture;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import gg.moonrise.hawkeye.util.serialize.RawItemNbt;
import gg.moonrise.moss.spring.SpringComponent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * Serializes the item copies capture left for the writer ({@link DeferredPayload}), remembering the ones used last:
 * hopper chains and farms move the same items over and over, many of them at the same time, and finding a stack by
 * its hash and comparing it ({@link ItemStack#isSimilar}, the server's component equality) costs a small part of
 * writing one as NBT ({@link RawItemNbt}). The writer and the threads that encode ahead of it call it
 * at the same time.
 */
@SpringComponent
public final class ItemEncoder {

    /** How many bytes of encodings are remembered. */
    private static final int REMEMBERED_BYTES = 8 * 1024 * 1024;
    /** The least an item counts for, so that at most 4,096 are remembered: each keeps its stack's components too. */
    private static final int LEAST_BYTES = REMEMBERED_BYTES / 4096;
    /** Larger encodings (a shulker box of written books) are not remembered. */
    private static final int MAX_ITEM_BYTES = 64 * 1024;

    private final Cache<Known, byte[]> encoded = Caffeine.newBuilder()
            .maximumWeight(REMEMBERED_BYTES)
            .weigher((Known item, byte[] bytes) -> Math.max(LEAST_BYTES, bytes.length))
            .executor(Runnable::run)
            .build();
    private final RawItemNbt nbt = new RawItemNbt();

    /**
     * The raw NBT of an item copy ({@link ItemBytes#serialize}), or the bytes of a similar copy of the same amount
     * serialized before. The returned array is shared and must not be changed.
     *
     * @param copy a non-empty stack nothing else changes any more
     * @return its raw NBT
     */
    public byte @NotNull [] serialize(@NotNull ItemStack copy) {
        Known item = new Known(copy, copy.hashCode());
        byte[] known = encoded.getIfPresent(item);
        if (known != null) {
            return known;
        }
        // Not inside the cache, which would hold up other items; two threads may both encode a new one.
        byte[] bytes = nbt.serialize(copy);
        if (bytes.length <= MAX_ITEM_BYTES) {
            encoded.put(item, bytes);
        }
        return bytes;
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
