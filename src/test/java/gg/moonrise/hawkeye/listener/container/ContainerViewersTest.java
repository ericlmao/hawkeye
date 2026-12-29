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
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.HumanEntity;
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
import org.mockbukkit.mockbukkit.inventory.ChestInventoryMock;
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

        click(player);
        inside.addItem(new ItemStack(Material.DIAMOND, 10));
        TestPlugins.bean(OpenContainers.class).beforeChange(inside);
        inside.clear();
        bob.closeInventory();
        player.closeInventory();

        assertEquals("Alex", Recorded.only(Action.CONTAINER_DEPOSIT).actor().name());
        assertEquals(List.of(), Recorded.events(Action.CONTAINER_WITHDRAW));
    }

    /**
     * A hopper asks several times a second, so its moves cost the same however many look at the chest. Whoever clicks
     * afterwards still answers for their own change only, in a chest that hands out its live stacks.
     */
    @Test
    public void hopperMovesAskNoMoreOfAChestThatManyLookAtAndEachClickKeepsItsOwnChange() {
        Inventory hopper = HeldInventories.hopper(holder(0, 65, 0, Material.HOPPER));
        LiveChest alone = new LiveChest(holder(3, 64, 0, Material.CHEST));
        server.addPlayer("Carl").openInventory(alone);
        PlayerMock bob = server.addPlayer("Bob");
        LiveChest shared = new LiveChest(holder(0, 64, 0, Material.CHEST));
        shared.slots[0] = new ItemStack(Material.STONE, 10);
        List.of(player, bob, server.addPlayer("Dora")).forEach(viewer -> viewer.openInventory(shared));

        assertEquals(movesInto(alone, hopper), movesInto(shared, hopper), "reads of the contents and the viewers");

        click(player);
        shared.slots[0].setAmount(7);
        click(bob);
        shared.slots[0].setAmount(5);
        movesInto(shared, hopper);
        server.getScheduler().performOneTick();
        click(player);
        shared.slots[0].setAmount(4);
        server.getScheduler().performOneTick();
        // Its comparison also renews the snapshot of Alex, who clicked since the last move.
        click(bob);
        shared.slots[0].setAmount(2);
        server.getScheduler().performOneTick();
        shared.getViewers().stream().toList().forEach(HumanEntity::closeInventory);

        assertEquals(List.of("Alex minecraft:stone 3", "Bob minecraft:stone 2", "Alex minecraft:stone 1",
                "Bob minecraft:stone 2"),
                Recorded.events(Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW).stream()
                        .map(event -> event.actor().name() + " " + event.subject() + " " + event.amount()).toList());
    }

    /**
     * Each viewer of a double chest looks through an inventory of their own, and one may have opened a half before the
     * other was put beside it. The first move after clicks copies the chest for each such view, not for each viewer.
     */
    @Test
    public void theFirstMoveAfterClicksCopiesADoubleChestOnceForAllWhoSeeTheSameHalves() {
        LiveChest left = new LiveChest(holder(3, 64, 0, Material.CHEST));
        LiveChest right = new LiveChest(holder(4, 64, 0, Material.CHEST));
        Inventory hopper = HeldInventories.hopper(holder(4, 65, 0, Material.HOPPER));
        PlayerMock half = server.addPlayer("Half");
        half.openInventory(right);
        List<PlayerMock> viewers = List.of(player, server.addPlayer("Bob"), server.addPlayer("Carl"),
                server.addPlayer("Dora"));
        for (PlayerMock viewer : viewers) {
            viewer.openInventory(HeldInventories.joined(left, right));
            left.addViewer(viewer);
            right.addViewer(viewer);
        }
        InventoryMoveItemEvent move = new InventoryMoveItemEvent(hopper, new ItemStack(Material.IRON_INGOT), right,
                true);
        for (PlayerMock viewer : viewers) {
            click(viewer);
            left.slots[0] = new ItemStack(Material.DIAMOND, viewers.indexOf(viewer) + 1);
            server.getScheduler().performOneTick();
        }
        click(half);
        right.slots[0] = new ItemStack(Material.EMERALD, 3);
        int before = left.copies;

        server.getPluginManager().callEvent(move);
        assertEquals(1, left.copies - before, "one copy for all four");
        right.slots[1] = new ItemStack(Material.IRON_INGOT);
        viewers.forEach(HumanEntity::closeInventory);
        half.closeInventory();

        assertEquals(List.of("Alex minecraft:diamond 1", "Bob minecraft:diamond 1", "Carl minecraft:diamond 1",
                "Dora minecraft:diamond 1", "Half minecraft:emerald 3"), changes());
    }

    /** Where nobody shares a slot each answers for their own; a change that two of them see is one player's alone. */
    @Test
    public void aMoveIntoADoubleChestLeavesEachChangeWithOneOfThoseWhoSeeAnyHalfOfIt() {
        LiveChest left = new LiveChest(holder(3, 64, 0, Material.CHEST));
        LiveChest right = new LiveChest(holder(4, 64, 0, Material.CHEST));
        Inventory hopper = HeldInventories.hopper(holder(4, 65, 0, Material.HOPPER));
        server.addPlayer("Left").openInventory(left);
        server.addPlayer("Right").openInventory(right);
        left.slots[0] = new ItemStack(Material.DIAMOND, 1);
        right.slots[0] = new ItemStack(Material.EMERALD, 2);
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(hopper, new ItemStack(Material.IRON_INGOT),
                HeldInventories.joined(left, right), true));
        assertEquals(List.of("Left minecraft:diamond 1", "Right minecraft:emerald 2"), changes());

        player.openInventory(HeldInventories.joined(left, right));
        left.addViewer(player);
        right.addViewer(player);
        List<HumanEntity> viewers = List.of(player, server.getPlayerExact("Left"), server.getPlayerExact("Right"));
        for (HumanEntity viewer : viewers.subList(0, 2)) {
            click((PlayerMock) viewer);
            server.getScheduler().performOneTick();
        }
        left.slots[0] = new ItemStack(Material.DIAMOND, 4);
        // Only the half: whoever looks at the other one alone is not asked, and must not record the diamonds again.
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(hopper, new ItemStack(Material.IRON_INGOT),
                right, true));
        viewers.forEach(HumanEntity::closeInventory);

        assertEquals(List.of("Alex minecraft:diamond 3", "Left minecraft:diamond 1", "Right minecraft:emerald 2"),
                changes());
    }

    private static List<String> changes() {
        return Recorded.events(Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW).stream()
                .map(event -> event.actor().name() + " " + event.subject() + " " + event.amount()).sorted().toList();
    }

    /** Moves five items in and returns how often the last four of them read the chest. */
    private int movesInto(LiveChest chest, Inventory hopper) {
        int before = 0;
        for (int move = 1; move <= 5; move++) {
            server.getPluginManager().callEvent(new InventoryMoveItemEvent(hopper, new ItemStack(Material.IRON_INGOT),
                    chest, true));
            before = move == 1 ? chest.reads : before;
            chest.slots[1] = new ItemStack(Material.IRON_INGOT, move);
        }
        return chest.reads - before;
    }

    private void click(PlayerMock viewer) {
        server.getPluginManager().callEvent(new InventoryClickEvent(viewer.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
    }

    private InventoryHolder holder(int x, int y, int z, Material material) {
        Block block = world.getBlockAt(x, y, z);
        block.setType(material);
        return (InventoryHolder) block.getState();
    }

    /** A chest that hands out its live stacks, as the server's do, and counts how often it is read. */
    private static final class LiveChest extends ChestInventoryMock {

        private final ItemStack[] slots = new ItemStack[27];
        private int reads;
        private int copies;

        private LiveChest(InventoryHolder holder) {
            super(holder, 27);
        }

        @Override
        public ItemStack[] getContents() {
            reads++;
            copies++;
            return slots;
        }

        @Override
        public List<HumanEntity> getViewers() {
            reads++;
            return super.getViewers();
        }

        @Override
        public InventoryHolder getHolder(boolean useSnapshot) {
            return getHolder();
        }

        @Override
        public Location getLocation() {
            return ((BlockState) getHolder()).getLocation();
        }
    }
}
