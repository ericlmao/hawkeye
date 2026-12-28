package gg.moonrise.hawkeye.listener.container;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.HeldInventories;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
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
import org.mockbukkit.mockbukkit.inventory.InventoryMock;

public class ContainerListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private PlayerMock player;
    private Inventory chest;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        world = server.addSimpleWorld("world");
        player = server.addPlayer("Alex");
        Block block = world.getBlockAt(2, 64, -3);
        block.setType(Material.CHEST);
        chest = HeldInventories.chest((InventoryHolder) block.getState());
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aViewersClicksDragsAndCloseAreRecordedOnceAtTheContainerAndTheSessionEndsWithTheViewer() {
        ContainerListener listener = TestPlugins.bean(ContainerListener.class);
        chest.setItem(0, new ItemStack(Material.STONE, 10));
        player.openInventory(chest);
        chest.setItem(0, new ItemStack(Material.STONE, 4));
        chest.setItem(1, new ItemStack(Material.DIAMOND, 2));
        click(player);
        server.getScheduler().performOneTick();
        List<StoredEvent> events = Recorded.at(2, Action.CONTAINER_WITHDRAW, Action.CONTAINER_DEPOSIT);
        assertEquals(2, events.size());
        StoredEvent withdrawal = events.get(0);
        assertEquals(Action.CONTAINER_WITHDRAW, withdrawal.action());
        assertEquals("minecraft:stone", withdrawal.subject());
        assertEquals(6, withdrawal.amount());
        assertEquals("Alex", withdrawal.actor().name());
        assertEquals(-3, withdrawal.z());
        StoredEvent deposit = events.get(1);
        assertEquals(Action.CONTAINER_DEPOSIT, deposit.action());
        assertEquals("minecraft:diamond", deposit.subject());
        assertEquals(2, deposit.amount());
        player.closeInventory();

        Inventory dragged = chestAt(10);
        player.openInventory(dragged);
        dragged.setItem(0, new ItemStack(Material.COAL, 4));
        dragged.setItem(1, new ItemStack(Material.COAL, 4));
        server.getPluginManager().callEvent(new InventoryDragEvent(player.getOpenInventory(), null,
                new ItemStack(Material.COAL, 8), false, Map.of(0, dragged.getItem(0), 1, dragged.getItem(1))));
        server.getScheduler().performOneTick();
        StoredEvent drag = Recorded.onlyAt(10, Action.CONTAINER_DEPOSIT);
        assertEquals("minecraft:coal", drag.subject());
        assertEquals(8, drag.amount());
        player.closeInventory();

        Inventory closing = chestAt(20);
        player.openInventory(closing);
        click(player);
        closing.addItem(new ItemStack(Material.DIAMOND, 3));
        server.getScheduler().performOneTick();
        closing.addItem(new ItemStack(Material.DIAMOND, 1));
        player.closeInventory();
        server.getScheduler().performOneTick();
        assertEquals(List.of(3, 1), Recorded.at(20, Action.CONTAINER_DEPOSIT).stream().map(StoredEvent::amount)
                .toList(), "closing compares once more");
        assertEquals(0, listener.sessions());

        PlayerMock other = server.addPlayer("Steve");
        Inventory shared = chestAt(30);
        player.openInventory(shared);
        other.openInventory(shared);
        shared.addItem(new ItemStack(Material.EMERALD, 5));
        click(player);
        server.getScheduler().performOneTick();
        click(other);
        server.getScheduler().performOneTick();
        StoredEvent once = Recorded.onlyAt(30, Action.CONTAINER_DEPOSIT);
        assertEquals("Alex", once.actor().name(), "seen by two viewers, recorded once");
        assertEquals(5, once.amount());
        // Both click before the comparison a tick later: each keeps what they did.
        click(player);
        shared.addItem(new ItemStack(Material.IRON_INGOT, 2));
        click(other);
        shared.addItem(new ItemStack(Material.GOLD_INGOT, 3));
        server.getScheduler().performOneTick();
        assertEquals(List.of("Alex minecraft:iron_ingot", "Steve minecraft:gold_ingot"),
                Recorded.at(30, Action.CONTAINER_DEPOSIT).stream().skip(1)
                        .map(event -> event.actor().name() + " " + event.subject()).toList());
        click(player);
        shared.removeItem(new ItemStack(Material.EMERALD, 5));
        // Closed before the click was compared.
        other.closeInventory();
        server.getScheduler().performOneTick();
        assertEquals("Alex", Recorded.onlyAt(30, Action.CONTAINER_WITHDRAW).actor().name());
        other.openInventory(shared);
        player.closeInventory();
        assertEquals(1, listener.sessions());
        other.disconnect();
        assertEquals(0, listener.sessions(), "quitting drops the session");

        TestPlugins.writeConfig(plugin, "logging:\n  containers: false\n");
        TestPlugins.reload();
        player.openInventory(chestAt(40));
        assertEquals(0, listener.sessions(), "containers off starts no session");
    }

    @Test
    public void hopperMovesWhileAChestIsOpenAreNotTheViewersButTheViewersOwnChangesAre() {
        Inventory pulledFrom = chestAt(50);
        pulledFrom.setItem(0, new ItemStack(Material.DIAMOND, 10));
        player.openInventory(pulledFrom);
        Inventory below = HeldInventories.hopper(holder(50, 63, -3, Material.HOPPER));
        ItemStack pulled = new ItemStack(Material.DIAMOND, 10);
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(pulledFrom, pulled, below, false));
        pulledFrom.removeItem(pulled.clone());
        below.addItem(pulled.clone());
        click(player);
        server.getScheduler().performOneTick();
        player.closeInventory();
        assertTrue(Recorded.at(50, Action.CONTAINER_WITHDRAW, Action.CONTAINER_DEPOSIT).isEmpty(),
                "a hopper pulling while the chest is open");

        Inventory pushedInto = chestAt(60);
        player.openInventory(pushedInto);
        click(player);
        pushedInto.setItem(5, new ItemStack(Material.EMERALD, 4));
        Inventory above = HeldInventories.hopper(holder(60, 65, -3, Material.HOPPER));
        above.setItem(0, new ItemStack(Material.IRON_INGOT, 1));
        ItemStack pushed = new ItemStack(Material.IRON_INGOT, 1);
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(above, pushed, pushedInto, true));
        above.removeItem(pushed.clone());
        pushedInto.addItem(pushed.clone());
        server.getScheduler().performOneTick();
        player.closeInventory();
        StoredEvent deposit = Recorded.onlyAt(60, Action.CONTAINER_DEPOSIT);
        assertEquals("Alex", deposit.actor().name(), "a deposit before a hopper move in the same tick");
        assertEquals("minecraft:emerald", deposit.subject());
        assertEquals(4, deposit.amount());
        assertTrue(Recorded.at(60, Action.CONTAINER_WITHDRAW).isEmpty());

        Inventory again = chestAt(70);
        again.setItem(0, new ItemStack(Material.DIAMOND, 10));
        player.openInventory(again);
        Inventory drain = HeldInventories.hopper(holder(70, 63, -3, Material.HOPPER));
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(again, new ItemStack(Material.DIAMOND),
                drain, false));
        again.removeItem(new ItemStack(Material.DIAMOND));
        click(player);
        again.removeItem(new ItemStack(Material.DIAMOND, 3));
        server.getScheduler().performOneTick();
        StoredEvent withdrawal = Recorded.onlyAt(70, Action.CONTAINER_WITHDRAW);
        assertEquals("Alex", withdrawal.actor().name(), "a click after an automatic move");
        assertEquals(3, withdrawal.amount());
        player.closeInventory();

        Inventory open = HeldInventories.hopper(holder(80, 64, -3, Material.HOPPER));
        player.openInventory(open);
        Item item = world.dropItem(new Location(world, 80, 65, -3), new ItemStack(Material.GOLD_NUGGET, 8));
        server.getPluginManager().callEvent(new InventoryPickupItemEvent(open, item));
        open.addItem(item.getItemStack().clone());
        player.closeInventory();
        assertTrue(Recorded.at(80, Action.CONTAINER_DEPOSIT).isEmpty(), "a ground item picked up by an open hopper");

        Inventory openedAlone = chestAt(91);
        player.openInventory(openedAlone);
        Inventory joined = HeldInventories.joined(chestAt(90), openedAlone);
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(above, pushed, joined, true));
        openedAlone.addItem(pushed.clone());
        player.closeInventory();
        assertTrue(Recorded.at(91, Action.CONTAINER_DEPOSIT).isEmpty(),
                "a hopper filling a chest that became half of a double chest after it was opened");
        assertAFurnaceWorkingWhileItIsOpenIsNotTheViewers();
    }

    private void assertAFurnaceWorkingWhileItIsOpenIsNotTheViewers() {
        Inventory furnace = HeldInventories.typed(holder(110, 64, -3, Material.FURNACE), InventoryType.FURNACE);
        furnace.setItem(0, new ItemStack(Material.IRON_ORE, 10));
        player.openInventory(furnace);
        furnace.setItem(0, new ItemStack(Material.IRON_ORE, 8));
        furnace.setItem(2, new ItemStack(Material.IRON_INGOT, 2));
        click(player);
        furnace.setItem(2, null);
        server.getScheduler().performOneTick();
        furnace.setItem(0, new ItemStack(Material.IRON_ORE, 7));
        furnace.setItem(2, new ItemStack(Material.IRON_INGOT, 1));
        new PlayerRecipeBookClickEvent(player, NamespacedKey.minecraft("gold_ingot"), false).callEvent();
        furnace.setItem(1, new ItemStack(Material.COAL, 4));
        server.getScheduler().performOneTick();
        furnace.setItem(1, new ItemStack(Material.COAL, 3));
        // A hopper pulls before the click is compared.
        click(player);
        furnace.setItem(0, new ItemStack(Material.IRON_ORE, 1));
        ItemStack ingot = new ItemStack(Material.IRON_INGOT);
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(furnace, ingot,
                HeldInventories.hopper(holder(110, 63, -3, Material.HOPPER)), false));
        furnace.setItem(2, null);
        server.getScheduler().performOneTick();
        player.closeInventory();

        assertEquals(List.of("CONTAINER_WITHDRAW minecraft:iron_ore 6", "CONTAINER_WITHDRAW minecraft:iron_ingot 2",
                "CONTAINER_DEPOSIT minecraft:coal 4"),
                Recorded.at(110, Action.CONTAINER_WITHDRAW, Action.CONTAINER_DEPOSIT).stream()
                        .map(event -> event.action() + " " + event.subject() + " " + event.amount())
                        .sorted(Comparator.reverseOrder()).toList());
    }

    @Test
    public void aHalfOpenedAloneAndTheDoubleChestItBecameRecordEachChangeOnce() {
        PlayerMock steve = server.addPlayer("Steve");
        InventoryMock left = (InventoryMock) chestAt(100);
        InventoryMock right = (InventoryMock) chestAt(101);
        player.openInventory(right);
        steve.openInventory(HeldInventories.joined(left, right));
        // Whoever opens a double chest is a viewer of both halves.
        left.addViewer(steve);
        right.addViewer(steve);

        click(steve);
        right.addItem(new ItemStack(Material.DIAMOND, 5));
        server.getScheduler().performOneTick();
        // From half to half, which is nothing to record.
        click(steve);
        right.removeItem(new ItemStack(Material.DIAMOND, 4));
        left.addItem(new ItemStack(Material.DIAMOND, 4));
        server.getScheduler().performOneTick();
        click(player);
        right.addItem(new ItemStack(Material.EMERALD, 3));
        // Before Alex's click was compared.
        click(steve);
        left.addItem(new ItemStack(Material.COAL, 2));
        server.getScheduler().performOneTick();
        player.closeInventory();
        steve.closeInventory();

        assertEquals(List.of("Steve minecraft:diamond 5", "Steve minecraft:coal 2", "Alex minecraft:emerald 3"),
                Recorded.byX(Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW).stream()
                        .map(event -> event.actor().name() + " " + event.subject() + " " + event.amount()).toList());
    }

    private Inventory chestAt(int x) {
        return HeldInventories.chest(holder(x, 64, -3, Material.CHEST));
    }

    private InventoryHolder holder(int x, int y, int z, Material material) {
        Block block = world.getBlockAt(x, y, z);
        block.setType(material);
        return (InventoryHolder) block.getState();
    }

    private void click(PlayerMock viewer) {
        server.getPluginManager().callEvent(new InventoryClickEvent(viewer.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
    }
}
