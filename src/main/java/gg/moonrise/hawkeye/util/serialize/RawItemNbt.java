package gg.moonrise.hawkeye.util.serialize;

import java.io.ByteArrayOutputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Gives the bytes of {@link ItemBytes#serialize} in less than half of its time: the server's item codec writes the NBT
 * uncompressed, while {@link ItemStack#serializeAsBytes} gzips it only for Hawkeye to unpack it again.
 *
 * <p>No API gives an item's NBT uncompressed, so this looks the server's own classes up by name (the same from Paper
 * 1.21.1 to 26.4) and does what that method does before it compresses. What is stored must never depend on it: on a
 * server without one of the names, for an item the codec refuses, and once one of the first items differs from what the
 * API gives, the API serializes instead.
 */
@Slf4j
public final class RawItemNbt {

    /** How many of the first items the API serializes too, to compare. */
    private static final int COMPARED = 64;

    private final AtomicInteger compared = new AtomicInteger();
    private volatile @Nullable ServerCodec server = ServerCodec.find();

    /**
     * Serializes an item. Any thread may call it.
     *
     * @param item a non-empty item stack
     * @return its raw NBT, as {@link ItemBytes#serialize} gives it
     */
    public byte @NotNull [] serialize(@NotNull ItemStack item) {
        ServerCodec codec = server;
        byte[] raw = codec == null ? null : codec.serialize(item);
        if (raw != null && compared.get() >= COMPARED) {
            return raw;
        }
        byte[] bytes = ItemBytes.serialize(item);
        if (raw != null) {
            compared.incrementAndGet();
            if (!Arrays.equals(raw, bytes)) {
                server = null;
                log.warn("This server writes items in another way than its API; they are serialized through the API, "
                        + "which is slower");
            }
        }
        return bytes;
    }

    /**
     * The server's item codec.
     *
     * @param tag   from an {@link ItemStack} to its {@code CompoundTag} with the data version
     * @param write writes a {@code CompoundTag} to a {@link DataOutput}
     */
    private record ServerCodec(@NotNull MethodHandle tag, @NotNull MethodHandle write) {

        private static @Nullable ServerCodec find() {
            try {
                Class<?> stack = Class.forName("net.minecraft.world.item.ItemStack");
                Class<?> compound = Class.forName("net.minecraft.nbt.CompoundTag");
                Class<?> dynamicOps = Class.forName("com.mojang.serialization.DynamicOps");
                Class<?> dataResult = Class.forName("com.mojang.serialization.DataResult");
                Class<?> registries = Class.forName("net.minecraft.core.HolderLookup$Provider");
                Object registry = Class.forName("org.bukkit.craftbukkit.CraftRegistry")
                        .getMethod("getMinecraftRegistry").invoke(null);
                Object ops = registries.getMethod("createSerializationContext", dynamicOps).invoke(registry,
                        Class.forName("net.minecraft.nbt.NbtOps").getField("INSTANCE").get(null));

                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                MethodHandle unwrap = lookup.findStatic(
                        Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack"), "unwrap",
                        MethodType.methodType(stack, ItemStack.class));
                MethodHandle encode = MethodHandles.insertArguments(
                        lookup.findVirtual(Class.forName("com.mojang.serialization.Encoder"), "encodeStart",
                                MethodType.methodType(dataResult, dynamicOps, Object.class)),
                        0, stack.getField("CODEC").get(null), ops);
                MethodHandle result = lookup.findVirtual(dataResult, "getOrThrow",
                        MethodType.methodType(Object.class));
                MethodHandle version = lookup.findStatic(Class.forName("net.minecraft.nbt.NbtUtils"),
                        "addCurrentDataVersion", MethodType.methodType(compound, compound));
                MethodHandle write = lookup.findStatic(Class.forName("net.minecraft.nbt.NbtIo"), "write",
                        MethodType.methodType(void.class, compound, DataOutput.class));

                MethodHandle tag = unwrap.asType(unwrap.type().changeReturnType(Object.class));
                for (MethodHandle next : new MethodHandle[] {encode, result, version}) {
                    tag = MethodHandles.filterReturnValue(tag,
                            next.asType(MethodType.methodType(Object.class, Object.class)));
                }
                return new ServerCodec(tag,
                        write.asType(MethodType.methodType(void.class, Object.class, DataOutput.class)));
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                log.debug("The server's item codec was not found; items are serialized through the API", e);
                return null;
            }
        }

        private byte @Nullable [] serialize(@NotNull ItemStack item) {
            try {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream(1024);
                Object compound = (Object) tag.invokeExact(item);
                write.invokeExact(compound, (DataOutput) new DataOutputStream(bytes));
                return bytes.toByteArray();
            } catch (VirtualMachineError e) {
                throw e;
            } catch (Throwable e) {
                // The API refuses such an item too, with a message of its own.
                return null;
            }
        }
    }
}
