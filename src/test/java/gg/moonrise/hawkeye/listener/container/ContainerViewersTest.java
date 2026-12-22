package gg.moonrise.hawkeye.listener.container;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.block.BlockCapture;
import gg.moonrise.hawkeye.core.service.capture.container.OpenContainers;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.HeldInventories;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.minecart.StorageMinecart;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.inventory.PlayerInventoryViewMock;

/** {@link ContainerListener}'s index of open sessions by container. */
public class ContainerViewersTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private PlayerMock player;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        world = server.addSimpleWorld("world");
        player = server.addPlayer("Alex");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    /**
     * A container opened without closing the last one (no close event) replaces the session; the old container
     * is no longer watched, so a hopper move there compares nothing and records nothing for the player.
     */
    @Test
    public void aSessionReplacedWithoutACloseNoLongerWatchesItsContainer() {
        Inventory first = HeldInventories.chest(holder(0, 64, 0, Material.CHEST));
        Inventory second = HeldInventories.chest(holder(5, 64, 0, Material.CHEST));
        player.openInventory(first);
        server.getPluginManager().callEvent(new InventoryOpenEvent(new PlayerInventoryViewMock(player, second)));
        first.setItem(3, new ItemStack(Material.EMERALD, 5));
        Inventory hopper = HeldInventories.hopper(holder(0, 63, 0, Material.HOPPER));
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(first, new ItemStack(Material.EMERALD), hopper,
                false));

        assertTrue(Recorded.events(Action.CONTAINER_WITHDRAW, Action.CONTAINER_DEPOSIT).isEmpty());

        second.setItem(0, new ItemStack(Material.DIAMOND, 2));
        player.closeInventory();
        StoredEvent deposit = Recorded.only(Action.CONTAINER_DEPOSIT);
        assertEquals(5, deposit.x(), "the replacing session is still watched");
    }

    /** The items that leave with a container are not taken by whoever has it open. */
    @Test
    public void whatLeavesWithABrokenContainerIsNotTheViewersWithdrawal() {
        Block block = world.getBlockAt(7, 64, 0);
        block.setType(Material.BARREL);
        // MockBukkit places a block's own inventory at the world spawn, so the spawn is where the barrel is.
        world.setSpawnLocation(block.getLocation());
        Inventory barrel = ((Container) block.getState()).getInventory();
        barrel.setItem(0, new ItemStack(Material.DIAMOND, 5));
        player.openInventory(HeldInventories.of((Container) block.getState()));
        barrel.setItem(1, new ItemStack(Material.EMERALD, 2));

        TestPlugins.bean(BlockCapture.class).broken(Actors.EXPLOSION, block);
        barrel.clear();
        player.closeInventory();

        List<StoredEvent> own = Recorded.events(Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW);
        assertEquals(List.of("minecraft:emerald"), own.stream().map(StoredEvent::subject).toList(),
                "only what the viewer put in before it broke");
    }

    /** Nor when the removal itself is not recorded. */
    @Test
    public void whatLeavesWithAContainerIsNotTheViewersWithdrawalWhenBreaksAreNotLogged() {
        TestPlugins.writeConfig(plugin, "logging:\n  block-break: false\n  explosions: false\n"
                + "  entity-changes: false\n");
        TestPlugins.reload();
        Block block = world.getBlockAt(7, 64, 0);
        world.setSpawnLocation(block.getLocation());
        Creeper creeper = world.spawn(block.getLocation(), Creeper.class);
        for (Event removal : List.of(new BlockBreakEvent(block, server.addPlayer("Bob")),
                new EntityExplodeEvent(creeper, block.getLocation(), new ArrayList<>(List.of(block)), 1,
                        ExplosionResult.DESTROY),
                new EntityChangeBlockEvent(creeper, block, Material.AIR.createBlockData()))) {
            block.setType(Material.BARREL);
            Inventory barrel = ((Container) block.getState()).getInventory();
            barrel.setItem(0, new ItemStack(Material.DIAMOND, 5));
            player.openInventory(HeldInventories.of((Container) block.getState()));

            server.getPluginManager().callEvent(removal);
            barrel.clear();
            block.setType(Material.AIR);
            player.closeInventory();

            assertEquals(List.of(), Recorded.events(Action.BLOCK_BREAK, Action.CONTAINER_WITHDRAW),
                    removal.getEventName());
        }
    }

    /** Whoever comes first among the viewers: the minecart has left the block where both opened it. */
    @Test
    public void aClickInAMinecartThatMovedStaysWithTheOneWhoMadeIt() {
        PlayerMock bob = server.addPlayer("Bob");
        StorageMinecart minecart = world.spawn(new Location(world, 3.5, 64, 3.5), StorageMinecart.class);
        Inventory inside = HeldInventories.typed(minecart, InventoryType.CHEST);
        bob.openInventory(inside);
        player.openInventory(inside);
        minecart.teleport(new Location(world, 9.5, 64, 3.5));

        server.getPluginManager().callEvent(new InventoryClickEvent(player.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        inside.addItem(new ItemStack(Material.DIAMOND, 10));
        TestPlugins.bean(OpenContainers.class).beforeChange(inside);
        inside.clear();
        bob.closeInventory();
        player.closeInventory();

        assertEquals("Alex", Recorded.only(Action.CONTAINER_DEPOSIT).actor().name());
        assertEquals(List.of(), Recorded.events(Action.CONTAINER_WITHDRAW));
    }

    private InventoryHolder holder(int x, int y, int z, Material material) {
        Block block = world.getBlockAt(x, y, z);
        block.setType(material);
        return (InventoryHolder) block.getState();
    }
}
