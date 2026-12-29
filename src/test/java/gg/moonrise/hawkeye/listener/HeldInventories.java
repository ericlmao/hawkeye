package gg.moonrise.hawkeye.listener;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Entity;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.mockbukkit.mockbukkit.inventory.ChestInventoryMock;
import org.mockbukkit.mockbukkit.inventory.DropperInventoryMock;
import org.mockbukkit.mockbukkit.inventory.HopperInventoryMock;
import org.mockbukkit.mockbukkit.inventory.InventoryMock;

/**
 * MockBukkit inventories that answer {@code Inventory#getHolder(boolean)}, which MockBukkit 4.120 does
 * not implement and the container listeners call to avoid a block state snapshot.
 */
public final class HeldInventories {

    private HeldInventories() {
    }

    /**
     * A 27-slot chest inventory.
     *
     * @param holder its holder, or {@code null} for a virtual inventory
     * @return the inventory
     */
    public static @NotNull Inventory chest(@Nullable InventoryHolder holder) {
        return new Chest(holder);
    }

    /**
     * A 27-slot chest inventory with a title, as a plugin creates one with
     * {@code Bukkit.createInventory(holder, 27, title)}.
     *
     * @param holder its holder, or {@code null}
     * @param title  the title its views show
     * @return the inventory
     */
    public static @NotNull Inventory chest(@Nullable InventoryHolder holder, @NotNull Component title) {
        Chest chest = new Chest(holder);
        chest.setCustomTitle(title);
        return chest;
    }

    /**
     * An inventory of any type (an ender chest, another player's inventory, a workbench), since
     * MockBukkit's own ({@code getEnderChest()}, {@code createInventory}) do not answer
     * {@code getHolder(boolean)} either.
     *
     * @param holder its holder, or {@code null}
     * @param type   its type
     * @return the inventory
     */
    public static @NotNull Inventory typed(@Nullable InventoryHolder holder, @NotNull InventoryType type) {
        return new Typed(holder, type, locationOf(holder));
    }

    /**
     * An inventory at a block without a holder MockBukkit knows (a composter).
     *
     * @param location the block
     * @param type     its type
     * @return the inventory
     */
    public static @NotNull Inventory placed(@NotNull Location location, @NotNull InventoryType type) {
        return new Typed(null, type, location);
    }

    /**
     * A hopper inventory.
     *
     * @param holder its holder
     * @return the inventory
     */
    public static @NotNull Inventory hopper(@Nullable InventoryHolder holder) {
        return new Hopper(holder);
    }

    /**
     * A dropper inventory.
     *
     * @param holder its holder
     * @return the inventory
     */
    public static @NotNull Inventory dropper(@Nullable InventoryHolder holder) {
        return new Dropper(holder);
    }

    /**
     * The inventory two chests share as a double chest, which MockBukkit does not join. It answers what finding and
     * reading it asks for and nothing else.
     *
     * @param left  Bukkit's left side
     * @param right the other one
     * @return the inventory
     */
    public static @NotNull DoubleChestInventory joined(@NotNull Inventory left, @NotNull Inventory right) {
        return (DoubleChestInventory) Proxy.newProxyInstance(HeldInventories.class.getClassLoader(),
                new Class<?>[] {DoubleChestInventory.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getLeftSide" -> left;
                    case "getRightSide" -> right;
                    case "getType" -> InventoryType.CHEST;
                    case "getSize" -> left.getSize() + right.getSize();
                    case "getHolder" -> new DoubleChest((DoubleChestInventory) proxy);
                    case "getContents" -> Stream.of(left, right).flatMap(half -> Arrays.stream(half.getContents()))
                            .toArray(ItemStack[]::new);
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    /**
     * The live inventory of a container block, as Paper opens it for a player: at the block, held by it.
     *
     * @param block a barrel or single chest
     * @return a view of its contents
     */
    public static @NotNull Inventory of(@NotNull Container block) {
        return new Opened(block);
    }

    private static final class Opened extends ChestInventoryMock {

        private final Container block;

        private Opened(@NotNull Container block) {
            super(block, 27);
            this.block = block;
        }

        @Override
        public @Nullable ItemStack @NotNull [] getContents() {
            return block.getInventory().getContents();
        }

        @Override
        public @Nullable InventoryHolder getHolder(boolean useSnapshot) {
            return getHolder();
        }

        @Override
        public @NotNull Location getLocation() {
            return block.getLocation();
        }
    }

    private static final class Chest extends ChestInventoryMock {

        private Chest(@Nullable InventoryHolder holder) {
            super(holder, 27);
        }

        @Override
        public @Nullable InventoryHolder getHolder(boolean useSnapshot) {
            return getHolder();
        }

        @Override
        public @Nullable Location getLocation() {
            return locationOf(getHolder());
        }
    }

    private static final class Typed extends InventoryMock {

        private final @Nullable Location location;

        private Typed(@Nullable InventoryHolder holder, @NotNull InventoryType type, @Nullable Location location) {
            super(holder, type);
            this.location = location;
        }

        @Override
        public @Nullable InventoryHolder getHolder(boolean useSnapshot) {
            return getHolder();
        }

        @Override
        public @Nullable Location getLocation() {
            return location;
        }
    }

    private static final class Hopper extends HopperInventoryMock {

        private Hopper(@Nullable InventoryHolder holder) {
            super(holder);
        }

        @Override
        public @Nullable InventoryHolder getHolder(boolean useSnapshot) {
            return getHolder();
        }

        @Override
        public @Nullable Location getLocation() {
            return locationOf(getHolder());
        }
    }

    private static final class Dropper extends DropperInventoryMock {

        private Dropper(@Nullable InventoryHolder holder) {
            super(holder);
        }

        @Override
        public @Nullable InventoryHolder getHolder(boolean useSnapshot) {
            return getHolder();
        }

        @Override
        public @Nullable Location getLocation() {
            return locationOf(getHolder());
        }
    }

    /**
     * Where Paper places an inventory ({@code Container#getLocation}): a block container's block, a container
     * entity's position, nothing for a virtual inventory. MockBukkit answers the world spawn for a block holder.
     */
    private static @Nullable Location locationOf(@Nullable InventoryHolder holder) {
        return switch (holder) {
            case BlockState state -> state.getLocation();
            case Entity entity -> entity.getLocation();
            case null, default -> null;
        };
    }
}
