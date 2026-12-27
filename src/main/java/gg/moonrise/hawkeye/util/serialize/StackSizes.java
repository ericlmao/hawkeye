package gg.moonrise.hawkeye.util.serialize;

import java.nio.charset.StandardCharsets;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * How many of an item one slot holds, from what an event stores of the item, on any thread and without building
 * the stack.
 */
public final class StackSizes {

    /** The component that gives a stack a size of its own, as the item's NBT names it. */
    private static final byte[] OWN_SIZE = "minecraft:max_stack_size".getBytes(StandardCharsets.UTF_8);

    private StackSizes() {
    }

    /**
     * The size of a full stack: that of the item's type. An item whose components may set a size of its own, and a
     * type this server does not know, count as 1, the size that is never too large.
     *
     * @param type the type's namespaced key, as an item event's subject holds it
     * @param data the event's payload with the item's components, or {@code null} for a plain item
     * @return the size, 1 or more
     */
    public static int of(@NotNull String type, byte @Nullable [] data) {
        Material material = Material.matchMaterial(type);
        int size = material == null ? 1 : material.getMaxStackSize();
        // Searched last: most items with much data (bundles, shulker boxes, tools) do not stack anyway.
        return size <= 1 || data != null && holds(data, OWN_SIZE) ? 1 : size;
    }

    private static boolean holds(byte @NotNull [] bytes, byte @NotNull [] text) {
        for (int from = 0; from <= bytes.length - text.length; from++) {
            int at = 0;
            while (at < text.length && bytes[from + at] == text[at]) {
                at++;
            }
            if (at == text.length) {
                return true;
            }
        }
        return false;
    }
}
