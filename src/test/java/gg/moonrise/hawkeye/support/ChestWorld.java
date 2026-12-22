package gg.moonrise.hawkeye.support;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Chest;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.mockbukkit.mockbukkit.block.BlockMock;
import org.mockbukkit.mockbukkit.block.state.ChestStateMock;
import org.mockbukkit.mockbukkit.inventory.InventoryMock;
import org.mockbukkit.mockbukkit.world.Coordinate;
import org.mockbukkit.mockbukkit.world.WorldMock;

/**
 * A world in which two chests that face north join to a double chest as on a server: each half keeps its own 27 slots,
 * and the inventory of either covers both. MockBukkit joins none.
 */
public final class ChestWorld extends WorldMock {

    private static final int HALF = 27;

    private final Map<Coordinate, ChestBlock> blocks = new HashMap<>();

    /**
     * A world to be added to the server.
     *
     * @param name its name
     */
    public ChestWorld(@NotNull String name) {
        setName(name);
    }

    @Override
    public @NotNull BlockMock getBlockAt(int x, int y, int z) {
        return blocks.computeIfAbsent(new Coordinate(x, y, z), at -> new ChestBlock(new Location(this, x, y, z)));
    }

    @Override
    public @NotNull BlockMock getBlockAt(@NotNull Coordinate at) {
        return getBlockAt(at.x, at.y, at.z);
    }

    @Override
    public @NotNull BlockMock getBlockAt(@NotNull Location at) {
        return getBlockAt(at.getBlockX(), at.getBlockY(), at.getBlockZ());
    }

    /**
     * What a chest holds in its own slots, without the other half.
     *
     * @param block    the chest
     * @param material the kind of item
     * @return how many
     */
    public static int count(@NotNull Block block, @NotNull Material material) {
        return Arrays.stream(((ChestBlock) block).items).filter(item -> item != null && item.getType() == material)
                .mapToInt(ItemStack::getAmount).sum();
    }

    /** A block with the slots of a chest, as long as it is one. */
    private static final class ChestBlock extends BlockMock {

        private ItemStack[] items = new ItemStack[HALF];

        private ChestBlock(@NotNull Location at) {
            super(Material.AIR, at);
        }

        @Override
        public void setBlockData(@NotNull BlockData data, boolean applyPhysics) {
            Material before = getType();
            super.setBlockData(data, applyPhysics);
            if (before != getType()) {
                items = new ItemStack[HALF];
            }
        }

        @Override
        public @NotNull BlockState getState() {
            return getType() == Material.CHEST ? new ChestState(this) : super.getState();
        }

        @Override
        public @NotNull BlockState getState(boolean useSnapshot) {
            return getType() == Material.CHEST ? new ChestState(this) : super.getState(useSnapshot);
        }

        private @NotNull Optional<ChestBlock> joined() {
            return half(this).map(half -> (ChestBlock) getRelative(half == Chest.Type.LEFT ? 1 : -1, 0, 0))
                    .filter(other -> half(other).filter(half -> half != half(this).orElseThrow()).isPresent());
        }

        private static @NotNull Optional<Chest.Type> half(@NotNull Block block) {
            return block.getBlockData() instanceof Chest chest && chest.getType() != Chest.Type.SINGLE
                    ? Optional.of(chest.getType()) : Optional.empty();
        }
    }

    /** The live state of a chest. */
    private static final class ChestState extends ChestStateMock {

        private final ChestBlock chest;

        private ChestState(@NotNull ChestBlock chest) {
            super((Block) chest);
            this.chest = chest;
        }

        @Override
        public @NotNull Inventory getBlockInventory() {
            return new Slots(chest.items);
        }

        @Override
        public @NotNull Inventory getInventory() {
            return chest.joined().map(other -> other.getX() > chest.getX() ? new Slots(chest.items, other.items)
                    : new Slots(other.items, chest.items)).orElseGet(() -> new Slots(chest.items));
        }

        @Override
        public @NotNull ChestStateMock getSnapshot() {
            return new ChestState(chest);
        }

        @Override
        public @NotNull ChestStateMock copy() {
            return new ChestState(chest);
        }
    }

    /** A view of one half's slots, or of both. */
    private static final class Slots extends InventoryMock {

        private final ItemStack[][] halves;

        private Slots(@NotNull ItemStack @NotNull []... halves) {
            super(null, HALF * halves.length, InventoryType.CHEST);
            this.halves = halves;
        }

        @Override
        public @Nullable ItemStack getItem(int index) {
            return halves[index / HALF][index % HALF];
        }

        @Override
        public void setItem(int index, @Nullable ItemStack item) {
            halves[index / HALF][index % HALF] = item == null || item.isEmpty() ? null : item.clone();
        }

        @Override
        public @Nullable ItemStack @NotNull [] getContents() {
            return Stream.of(halves).flatMap(Arrays::stream).toArray(ItemStack[]::new);
        }

        @Override
        public @Nullable ItemStack @NotNull [] getStorageContents() {
            return getContents();
        }

        @Override
        public void clear() {
            IntStream.range(0, getSize()).forEach(slot -> setItem(slot, null));
        }

        @Override
        public @NotNull HashMap<Integer, ItemStack> addItem(@NotNull ItemStack... items) {
            HashMap<Integer, ItemStack> rest = new HashMap<>();
            for (int index = 0; index < items.length; index++) {
                int left = fill(items[index], items[index].getAmount(), false);
                left = fill(items[index], left, true);
                if (left > 0) {
                    rest.put(index, items[index].asQuantity(left));
                }
            }
            return rest;
        }

        private int fill(@NotNull ItemStack item, int amount, boolean empty) {
            int left = amount;
            for (int slot = 0; slot < getSize() && left > 0; slot++) {
                ItemStack there = getItem(slot);
                if (empty ? there == null : there != null && there.isSimilar(item)) {
                    int before = there == null ? 0 : there.getAmount();
                    int put = Math.min(left, item.getMaxStackSize() - before);
                    setItem(slot, item.asQuantity(before + put));
                    left -= put;
                }
            }
            return left;
        }

        @Override
        public @NotNull HashMap<Integer, ItemStack> removeItem(@NotNull ItemStack... items) {
            HashMap<Integer, ItemStack> rest = new HashMap<>();
            for (int index = 0; index < items.length; index++) {
                int left = items[index].getAmount();
                for (int slot = 0; slot < getSize() && left > 0; slot++) {
                    ItemStack there = getItem(slot);
                    if (there != null && there.isSimilar(items[index])) {
                        int taken = Math.min(left, there.getAmount());
                        setItem(slot, there.asQuantity(there.getAmount() - taken));
                        left -= taken;
                    }
                }
                if (left > 0) {
                    rest.put(index, items[index].asQuantity(left));
                }
            }
            return rest;
        }
    }
}
