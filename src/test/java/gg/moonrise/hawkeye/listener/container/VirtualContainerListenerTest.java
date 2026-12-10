package gg.moonrise.hawkeye.listener.container;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.listener.HeldInventories;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/**
 * MockBukkit's own ender chest ({@code getEnderChest()}) and {@code createInventory} inventories do not
 * answer {@code getHolder(boolean)}, so these tests open {@link HeldInventories} of the same type and
 * holder, as Paper builds them (an ender chest's holder is its owner).
 */
public class VirtualContainerListenerTest {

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
        player.setLocation(new Location(world, 4.5, 70, -8.5));
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aViewersOwnMovesAreRecordedWhereTheyStandButMenuRepaintsTheirOwnDropsAndSwitchedOffWorldsAreNot() {
        VirtualContainerListener listener = TestPlugins.bean(VirtualContainerListener.class);
        Inventory ender = HeldInventories.typed(player, InventoryType.ENDER_CHEST);
        player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 10));
        player.openInventory(ender);
        player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 4));
        ender.setItem(3, new ItemStack(Material.DIAMOND, 6));
        click(player);
        server.getScheduler().performOneTick();
        StoredEvent deposit = Recorded.only(Action.VIRTUAL_DEPOSIT);
        assertEquals("minecraft:diamond", deposit.subject());
        assertEquals(6, deposit.amount());
        assertEquals("Alex", deposit.actor().name());
        assertEquals(List.of(4, 70, -9), List.of(deposit.x(), deposit.y(), deposit.z()));
        assertEquals("ender_chest", virtual(deposit).container());
        assertTrue(Recorded.events(Action.VIRTUAL_WITHDRAW, Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW)
                .isEmpty());
        assertEquals(1, listener.sessions());
        assertEquals(0, TestPlugins.bean(ContainerListener.class).sessions(), "an ender chest is no block session");
        player.closeInventory();

        stand(10);
        Inventory closing = HeldInventories.typed(player, InventoryType.ENDER_CHEST);
        closing.setItem(0, new ItemStack(Material.EMERALD, 12));
        player.openInventory(closing);
        closing.setItem(0, new ItemStack(Material.EMERALD, 2));
        player.getInventory().setItem(5, new ItemStack(Material.EMERALD, 10));
        player.closeInventory();
        StoredEvent withdrawal = Recorded.onlyAt(10, Action.VIRTUAL_WITHDRAW);
        assertEquals("minecraft:emerald", withdrawal.subject());
        assertEquals(10, withdrawal.amount(), "recorded at the close");
        assertEquals(0, listener.sessions());

        stand(20);
        Inventory menu = HeldInventories.chest(null, Component.text("Shop - page 1"));
        menu.setItem(0, new ItemStack(Material.DIAMOND));
        menu.setItem(1, new ItemStack(Material.EMERALD));
        player.openInventory(menu);
        menu.clear();
        menu.setItem(0, new ItemStack(Material.NETHERITE_INGOT));
        menu.setItem(8, new ItemStack(Material.ARROW));
        click(player);
        server.getScheduler().performOneTick();
        menu.setItem(4, new ItemStack(Material.CLOCK));
        player.closeInventory();
        assertTrue(Recorded.at(20, Action.VIRTUAL_DEPOSIT, Action.VIRTUAL_WITHDRAW).isEmpty(),
                "a menu changing its own contents");

        stand(30);
        Inventory vault = HeldInventories.chest(null, Component.text("Vault"));
        vault.setItem(0, new ItemStack(Material.EMERALD, 5));
        player.openInventory(vault);
        vault.setItem(0, null);
        click(player);
        drop(new ItemStack(Material.EMERALD, 5));
        server.getScheduler().performOneTick();
        player.closeInventory();
        StoredEvent dropped = Recorded.onlyAt(30, Action.VIRTUAL_WITHDRAW);
        assertEquals("minecraft:emerald", dropped.subject());
        assertEquals(5, dropped.amount(), "the drop key on a slot");
        assertTrue(Recorded.at(30, Action.VIRTUAL_DEPOSIT).isEmpty());

        stand(40);
        Inventory cursor = HeldInventories.chest(null, Component.text("Vault"));
        cursor.setItem(0, new ItemStack(Material.EMERALD, 5));
        player.openInventory(cursor);
        cursor.setItem(0, null);
        player.setItemOnCursor(new ItemStack(Material.EMERALD, 5));
        click(player);
        server.getScheduler().performOneTick();
        player.setItemOnCursor(null);
        click(player);
        drop(new ItemStack(Material.EMERALD, 5));
        server.getScheduler().performOneTick();
        player.closeInventory();
        assertEquals(5, Recorded.onlyAt(40, Action.VIRTUAL_WITHDRAW).amount(), "taken on the cursor, then dropped");
        assertTrue(Recorded.at(40, Action.VIRTUAL_DEPOSIT).isEmpty());

        stand(50);
        Inventory own = HeldInventories.chest(null, Component.text("Vault"));
        player.getInventory().setItem(0, new ItemStack(Material.COBBLESTONE, 64));
        player.openInventory(own);
        player.getInventory().setItem(0, null);
        click(player);
        drop(new ItemStack(Material.COBBLESTONE, 64));
        server.getScheduler().performOneTick();
        player.closeInventory();
        assertTrue(Recorded.at(50, Action.VIRTUAL_DEPOSIT, Action.VIRTUAL_WITHDRAW).isEmpty(),
                "dropping from the own inventory");

        TestPlugins.writeConfig(plugin, "logging:\n  virtual-containers: false\n");
        TestPlugins.reload();
        player.openInventory(HeldInventories.typed(player, InventoryType.ENDER_CHEST));
        assertEquals(0, listener.sessions(), "virtual-containers off starts no session");
        player.closeInventory();

        stand(60);
        TestPlugins.writeConfig(plugin, "logging:\n  disabled-worlds:\n  - world\n");
        TestPlugins.reload();
        Inventory disabled = HeldInventories.typed(player, InventoryType.ENDER_CHEST);
        player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 2));
        player.openInventory(disabled);
        player.getInventory().setItem(0, null);
        disabled.setItem(0, new ItemStack(Material.DIAMOND, 2));
        player.closeInventory();
        assertEquals(0, listener.sessions());
        assertTrue(Recorded.at(60, Action.VIRTUAL_DEPOSIT, Action.VIRTUAL_WITHDRAW).isEmpty(),
                "a disabled world records nothing");
    }

    @Test
    public void viewersOfASharedInventoryAreEachCreditedAndAChestBlockStaysWithTheContainerListener() {
        VirtualContainerListener listener = TestPlugins.bean(VirtualContainerListener.class);
        PlayerMock steve = server.addPlayer("Steve");
        steve.setLocation(new Location(world, -20.5, 64, 3.5));
        Inventory vault = HeldInventories.chest(new PluginHolder(), Component.text("Team vault"));
        player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 5));
        player.openInventory(vault);
        steve.openInventory(vault);
        player.getInventory().setItem(0, null);
        vault.setItem(0, new ItemStack(Material.DIAMOND, 5));
        click(player);
        server.getScheduler().performOneTick();
        vault.setItem(0, new ItemStack(Material.DIAMOND, 2));
        steve.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 3));
        click(steve);
        server.getScheduler().performOneTick();
        player.closeInventory();
        steve.closeInventory();
        StoredEvent deposit = Recorded.only(Action.VIRTUAL_DEPOSIT);
        assertEquals("Alex", deposit.actor().name());
        assertEquals(5, deposit.amount());
        StoredEvent withdrawal = Recorded.only(Action.VIRTUAL_WITHDRAW);
        assertEquals("Steve", withdrawal.actor().name());
        assertEquals(3, withdrawal.amount());
        assertEquals(-21, withdrawal.x());
        assertEquals("Team vault", virtual(withdrawal).container());

        stand(30);
        steve.setLocation(new Location(world, 40.5, 64, 3.5));
        Inventory pooled = HeldInventories.chest(null, Component.text("Team vault"));
        player.getInventory().setItem(0, new ItemStack(Material.IRON_INGOT, 4));
        steve.getInventory().setItem(0, new ItemStack(Material.IRON_INGOT, 6));
        player.openInventory(pooled);
        steve.openInventory(pooled);
        player.getInventory().setItem(0, null);
        pooled.setItem(0, new ItemStack(Material.IRON_INGOT, 4));
        click(player);
        server.getScheduler().performOneTick();
        steve.getInventory().setItem(0, null);
        pooled.setItem(0, new ItemStack(Material.IRON_INGOT, 10));
        click(steve);
        server.getScheduler().performOneTick();
        player.closeInventory();
        steve.closeInventory();
        assertEquals(List.of("Alex:4", "Steve:6"), Recorded.events(Action.VIRTUAL_DEPOSIT).stream()
                .filter(event -> event.x() == 30 || event.x() == 40)
                .map(event -> event.actor().name() + ":" + event.amount()).sorted().toList(),
                "two viewers depositing the same item");

        int virtualEvents = Recorded.events(Action.VIRTUAL_DEPOSIT, Action.VIRTUAL_WITHDRAW).size();
        Block block = world.getBlockAt(2, 64, -3);
        block.setType(Material.CHEST);
        Inventory chest = HeldInventories.chest((InventoryHolder) block.getState());
        player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 3));
        player.openInventory(chest);
        assertEquals(0, listener.sessions());
        assertEquals(1, TestPlugins.bean(ContainerListener.class).sessions());
        player.getInventory().setItem(0, null);
        chest.addItem(new ItemStack(Material.DIAMOND, 3));
        player.closeInventory();
        assertEquals(3, Recorded.only(Action.CONTAINER_DEPOSIT).amount());
        assertEquals(virtualEvents, Recorded.events(Action.VIRTUAL_DEPOSIT, Action.VIRTUAL_WITHDRAW).size());

        player.openInventory(HeldInventories.typed(player, InventoryType.ENDER_CHEST));
        assertEquals(1, listener.sessions());
        player.disconnect();
        assertEquals(0, listener.sessions(), "quitting drops the session");
    }

    private void stand(int x) {
        player.setLocation(new Location(world, x + 0.5, 70, -8.5));
    }

    private void drop(@NotNull ItemStack item) {
        server.getPluginManager().callEvent(new PlayerDropItemEvent(player,
                world.dropItem(player.getLocation(), item)));
    }

    private void click(@NotNull PlayerMock viewer) {
        server.getPluginManager().callEvent(new InventoryClickEvent(viewer.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
    }

    private static Payload.VirtualItem virtual(@NotNull StoredEvent event) {
        return (Payload.VirtualItem) event.payload().orElseThrow();
    }

    /** A plugin's own holder. */
    private static final class PluginHolder implements InventoryHolder {

        @Override
        public @NotNull Inventory getInventory() {
            throw new UnsupportedOperationException();
        }
    }
}
