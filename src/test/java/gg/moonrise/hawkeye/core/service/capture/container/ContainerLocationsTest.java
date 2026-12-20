package gg.moonrise.hawkeye.core.service.capture.container;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.listener.HeldInventories;
import java.lang.reflect.Proxy;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.DecoratedPot;
import org.bukkit.entity.Donkey;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Villager;
import org.bukkit.entity.boat.OakChestBoat;
import org.bukkit.entity.minecart.HopperMinecart;
import org.bukkit.entity.minecart.StorageMinecart;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

public class ContainerLocationsTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void containersAreRecordedAtTheirBlockAndOtherHoldersHaveNone() {
        Block barrel = world.getBlockAt(3, 64, -7);
        barrel.setType(Material.BARREL);
        assertEquals(barrel.getLocation(), ContainerLocations.of((Container) barrel.getState()).orElseThrow());

        Location at = new Location(world, 10.7, 65.2, -4.3);
        Location block = new Location(world, 10, 65, -5);
        assertEquals(block, ContainerLocations.of(world.spawn(at, StorageMinecart.class)).orElseThrow());
        assertEquals(block, ContainerLocations.of(world.spawn(at, HopperMinecart.class)).orElseThrow());
        assertEquals(block, ContainerLocations.of(world.spawn(at, OakChestBoat.class)).orElseThrow());
        assertEquals(block, ContainerLocations.of(world.spawn(at, Donkey.class)).orElseThrow());

        // From an inventory: a block's inventory names its block, an entity's goes through its holder.
        assertEquals(barrel.getLocation(), ContainerLocations.of(HeldInventories.chest((Container) barrel.getState()))
                .orElseThrow());
        assertEquals(block, ContainerLocations.of(HeldInventories.hopper(world.spawn(at, HopperMinecart.class)))
                .orElseThrow());
        assertTrue(ContainerLocations.of(HeldInventories.hopper(null)).isEmpty());
        // A double chest at its left half, as through its holder.
        Block left = world.getBlockAt(5, 64, 2);
        left.setType(Material.CHEST);
        Inventory leftSide = HeldInventories.chest((Container) left.getState());
        Inventory doubleChest = (Inventory) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {DoubleChestInventory.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getLeftSide" -> leftSide;
                    case "getType" -> InventoryType.CHEST;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        assertEquals(left.getLocation(), ContainerLocations.of(doubleChest).orElseThrow());
        // A hopper fills a decorated pot, but on Paper a pot is not a container and is not recorded (MockBukkit's
        // pot state is one, so the pot here is Paper's interface alone).
        Location potAt = new Location(world, 6, 64, 2);
        InventoryHolder pot = (InventoryHolder) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {DecoratedPot.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getLocation" -> potAt.clone();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        assertTrue(ContainerLocations.of(HeldInventories.typed(pot, InventoryType.DECORATED_POT)).isEmpty());

        InventoryHolder player = server.addPlayer("Alex");
        assertTrue(ContainerLocations.of(player).isEmpty());
        assertTrue(ContainerLocations.of(world.spawn(new Location(world, 0, 64, 0), Villager.class)).isEmpty());
        assertTrue(ContainerLocations.of(world.spawn(new Location(world, 0, 64, 0), Horse.class)).isEmpty());
        assertTrue(ContainerLocations.of((InventoryHolder) null).isEmpty());
    }
}
