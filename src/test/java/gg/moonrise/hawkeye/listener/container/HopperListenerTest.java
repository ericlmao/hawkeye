package gg.moonrise.hawkeye.listener.container;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.event.EventQueue;
import gg.moonrise.hawkeye.core.queue.event.EventWriter;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.CauseTracker;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.capture.ItemEncoder;
import gg.moonrise.hawkeye.core.service.capture.ItemTypes;
import gg.moonrise.hawkeye.core.service.capture.container.ContainerTypes;
import gg.moonrise.hawkeye.core.service.status.StatusService;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.listener.HeldInventories;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.serialize.EntityBytes;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import gg.moonrise.hawkeye.util.serialize.StackSizes;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Crafter;
import org.bukkit.entity.Item;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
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

public class HopperListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private Inventory chest;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        world = server.addSimpleWorld("world");
        chest = HeldInventories.chest(holder(0, Material.CHEST));
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void whenSwitchedOnAHopperTransferIsAWithdrawalAndADepositAndAPickupOnlyWhatFits() {
        move(HeldInventories.hopper(holder(41, Material.HOPPER)), HeldInventories.chest(holder(40, Material.CHEST)));
        pickup(HeldInventories.hopper(holder(42, Material.HOPPER)), 8);
        assertTrue(Recorded.events(Action.CONTAINER_WITHDRAW, Action.CONTAINER_DEPOSIT).isEmpty(),
                "transfers and ground pickups are off by default");
        enable();

        move(HeldInventories.hopper(holder(1, Material.HOPPER)), chest);
        StoredEvent deposit = Recorded.onlyAt(0, Action.CONTAINER_DEPOSIT);
        StoredEvent withdrawal = Recorded.onlyAt(1, Action.CONTAINER_WITHDRAW);
        for (StoredEvent event : List.of(deposit, withdrawal)) {
            assertEquals("#hopper", event.actor().name());
            assertEquals("minecraft:iron_ingot", event.subject());
            assertEquals(1, event.amount());
        }

        // A plugin's inventory: no block and no container entity.
        move(HeldInventories.dropper(holder(10, Material.DROPPER)), HeldInventories.hopper(null));
        assertEquals("#dispenser", Recorded.onlyAt(10, Action.CONTAINER_WITHDRAW).actor().name());
        assertEquals(1, Recorded.events(Action.CONTAINER_DEPOSIT).size(), "an end without a block is skipped");

        pickup(HeldInventories.hopper(holder(20, Material.HOPPER)), 8);
        StoredEvent picked = Recorded.onlyAt(20, Action.CONTAINER_DEPOSIT);
        assertEquals("#hopper", picked.actor().name());
        assertEquals("minecraft:gold_nugget", picked.subject());
        assertEquals(8, picked.amount());
        assertEquals(64, picked.y());

        Inventory nearlyFull = HeldInventories.hopper(holder(30, Material.HOPPER));
        for (int slot = 0; slot < nearlyFull.getSize(); slot++) {
            nearlyFull.setItem(slot, new ItemStack(Material.STONE, 64));
        }
        nearlyFull.setItem(2, new ItemStack(Material.GOLD_NUGGET, 61));
        pickup(nearlyFull, 8);
        Inventory full = HeldInventories.hopper(holder(31, Material.HOPPER));
        for (int slot = 0; slot < full.getSize(); slot++) {
            full.setItem(slot, new ItemStack(Material.STONE, 64));
        }
        pickup(full, 8);
        assertEquals(3, Recorded.onlyAt(30, Action.CONTAINER_DEPOSIT).amount(), "only what fits");
        assertTrue(Recorded.at(31, Action.CONTAINER_DEPOSIT).isEmpty(), "nothing when nothing fits");
        // A try that moves nothing: a full hopper minecart pulls from the chest above it every tick.
        move(HeldInventories.chest(holder(32, Material.CHEST)), full);
        assertTrue(Recorded.at(32, Action.CONTAINER_WITHDRAW).isEmpty(), "no transfer when nothing fits");
        assertTrue(Recorded.at(31, Action.CONTAINER_DEPOSIT).isEmpty(), "no transfer when nothing fits");
        assertARefusedItemRecordsNothing();

        // Equal transfers are added up, both ends alike, until something else happens at one of them.
        Inventory feeding = HeldInventories.hopper(holder(51, Material.HOPPER));
        Inventory fed = HeldInventories.chest(holder(50, Material.CHEST));
        for (int i = 0; i < 5; i++) {
            move(feeding, fed);
        }
        PlayerMock player = server.addPlayer("Alex");
        TestPlugins.bean(EventRecorder.class).container(Action.CONTAINER_WITHDRAW, Actors.of(player),
                new Location(world, 50, 64, 0), new ItemStack(Material.IRON_INGOT), 2);
        for (int i = 0; i < 3; i++) {
            move(feeding, fed);
        }
        assertEquals(List.of("#hopper +5", "Alex -2", "#hopper +3"), amounts(50));
        assertEquals(List.of("#hopper -5", "#hopper -3"), amounts(51));

        // Only as much as one slot holds: a rollback has to fit a sum into a container in one piece.
        Inventory sorting = HeldInventories.hopper(holder(61, Material.HOPPER));
        Inventory sorted = HeldInventories.chest(holder(60, Material.CHEST));
        for (int i = 0; i < 19; i++) {
            move(sorting, sorted, i < 2 ? Material.TOTEM_OF_UNDYING : Material.EGG);
        }
        assertEquals(List.of("#hopper +1", "#hopper +1", "#hopper +16", "#hopper +1"), amounts(60));
        // An item whose components may give it a size of its own counts as one, wherever its data names that
        // component; so does a type this server does not know.
        String ownSize = "minecraft:max_stack_size";
        assertEquals(16, StackSizes.of("minecraft:egg", null));
        assertEquals(16, StackSizes.of("minecraft:egg", bytes("{" + ownSize.substring(1) + ":99,"
                + ownSize.substring(0, ownSize.length() - 1) + "}")));
        assertEquals(16, StackSizes.of("minecraft:egg", bytes(ownSize.substring(0, ownSize.length() - 1))));
        assertEquals(1, StackSizes.of("minecraft:egg", bytes("{" + ownSize + ":99}")));
        assertEquals(1, StackSizes.of("minecraft:egg", bytes(ownSize)));
        assertEquals(1, StackSizes.of("minecraft:egg", bytes("{damage:1," + ownSize)));
        assertEquals(1, StackSizes.of("another:egg", null));

        // Nothing is on its way into the database while moves are held, so a status tries a write and they go along.
        move(feeding, fed);
        TestPlugins.bean(StatusService.class).full().join();
        assertEquals(0, TestPlugins.bean(EventWriter.class).stats().queued());

        TestPlugins.writeConfig(plugin, "logging:\n  hoppers: true\n  hopper-merge-seconds: 0\n");
        TestPlugins.reload();
        move(feeding, fed);
        move(feeding, fed);
        assertEquals(List.of("#hopper -5", "#hopper -3", "#hopper -1", "#hopper -1", "#hopper -1"), amounts(51),
                "switched off");
    }

    private static byte[] bytes(@NotNull String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** What went into and out of the container at a position, oldest first. */
    private static List<String> amounts(int x) {
        return Recorded.at(x, Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW).stream()
                .sorted(Comparator.comparingLong(StoredEvent::id))
                .map(event -> event.actor().name() + (event.action() == Action.CONTAINER_DEPOSIT ? " +" : " -")
                        + event.amount()).toList();
    }

    @Test
    public void aMovedItemIsCopiedWhenItMovesAndOneThatCannotBeSerializedIsStillRecorded() {
        enable();
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        sword.editMeta(meta -> meta.displayName(Component.text("Before")));
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(HeldInventories.hopper(holder(1,
                Material.HOPPER)), sword, chest, true));
        // The payload is encoded on the writer's thread, after the handler returned and the stack changed.
        sword.editMeta(meta -> meta.displayName(Component.text("After")));
        for (StoredEvent event : List.of(Recorded.onlyAt(1, Action.CONTAINER_WITHDRAW),
                Recorded.onlyAt(0, Action.CONTAINER_DEPOSIT))) {
            Payload.Item item = assertInstanceOf(Payload.Item.class, event.payload().orElseThrow());
            assertEquals(Component.text("Before"), ItemBytes.deserialize(item.bytes()).getItemMeta().displayName());
        }

        ItemStack broken = new ItemStack(Material.DIAMOND_SWORD) {
            @Override
            public @NotNull ItemStack asOne() {
                return this;
            }

            @Override
            public byte @NotNull [] serializeAsBytes() {
                throw new IllegalStateException("unserializable");
            }
        };
        broken.editMeta(meta -> meta.displayName(Component.text("Broken")));
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(HeldInventories.hopper(holder(2,
                Material.HOPPER)), broken, HeldInventories.chest(holder(3, Material.CHEST)), true));
        StoredEvent kept = Recorded.onlyAt(2, Action.CONTAINER_WITHDRAW);
        assertEquals("minecraft:diamond_sword", kept.subject());
        assertTrue(kept.payload().isEmpty(), "recorded without the item's data");
        assertEquals(1, Recorded.at(3, Action.CONTAINER_DEPOSIT).size(), "the writer goes on");
    }

    /** With one end alone, a rollback would make the item twice or lose it. */
    @Test
    public void aTransferTheQueueHasRoomForOnlyHalfOfIsDroppedWholeAndOneWithASingleEndIsNot() {
        TestPlugins.writeConfig(plugin, "logging:\n  hoppers: true\nwriter:\n  queue-capacity: 2000\n");
        TestPlugins.reload();
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        // A queue no writer empties.
        EventQueue queue = new EventQueue(config);
        EventRecorder recorder = new EventRecorder(TestPlugins.bean(EventClock.class), queue, config,
                TestPlugins.bean(CauseTracker.class), TestPlugins.bean(EntityBytes.class),
                TestPlugins.bean(ItemTypes.class), TestPlugins.bean(ItemEncoder.class),
                TestPlugins.bean(ContainerTypes.class));
        Location from = new Location(world, 1, 64, 0);
        Location to = new Location(world, 0, 64, 0);
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        sword.editMeta(meta -> meta.displayName(Component.text("Named")));

        recorder.transfer(Actors.HOPPER, from, to, sword, 1);
        List<PendingEvent> both = queue.drain(2);
        assertEquals(List.of(Action.CONTAINER_WITHDRAW, Action.CONTAINER_DEPOSIT),
                both.stream().map(PendingEvent::action).toList());
        assertNotNull(both.get(0).data());
        assertSame(both.get(0).data(), both.get(1).data(), "serialized once");

        PendingEvent waiting = both.getFirst();
        for (int i = 1; i < config.get().writer().queueCapacity(); i++) {
            queue.offer(waiting);
        }
        long accepted = queue.accepted();
        AtomicInteger copies = new AtomicInteger();
        ItemStack counted = new ItemStack(sword) {
            @Override
            public @NotNull ItemStack asOne() {
                copies.incrementAndGet();
                return super.asOne();
            }
        };
        recorder.transfer(Actors.HOPPER, from, to, counted, 1);
        assertEquals(2, queue.dropped());
        assertEquals(0, copies.get(), "what is dropped is not copied");
        assertEquals(accepted, queue.accepted());
        recorder.transfer(Actors.HOPPER, from, null, counted, 1);
        assertEquals(1, copies.get());
        assertEquals(accepted + 1, queue.accepted(), "the last place is enough for the one end that is recorded");
        recorder.transfer(Actors.HOPPER, null, to, sword, 1);
        assertEquals(3, queue.dropped());
        assertEquals(accepted + 1, queue.accepted());
    }

    /** The server raises the event before it asks the block, so each refused try looks like a move. */
    private void assertARefusedItemRecordsNothing() {
        Inventory shulker = at(100, 64, InventoryType.SHULKER_BOX, Material.SHULKER_BOX);
        assertMoved(0, above(100), shulker, Material.RED_SHULKER_BOX);
        assertMoved(1, above(100), shulker, Material.BUNDLE);

        Inventory furnace = at(110, 64, InventoryType.FURNACE, Material.FURNACE);
        Inventory beside = at(111, 64, InventoryType.HOPPER, Material.HOPPER);
        Inventory below = at(110, 63, InventoryType.DROPPER, Material.DROPPER);
        assertMoved(0, beside, furnace, Material.IRON_ORE);
        assertMoved(1, beside, furnace, Material.COAL);
        assertMoved(1, below, furnace, Material.COAL);
        assertMoved(1, beside, furnace, Material.BUCKET);
        assertMoved(1, above(110), furnace, Material.IRON_ORE);
        furnace.setItem(0, new ItemStack(Material.IRON_ORE, 64));
        assertMoved(0, above(110), furnace, Material.COAL);
        furnace.setItem(1, new ItemStack(Material.BUCKET));
        assertMoved(0, beside, furnace, Material.BUCKET);

        Inventory stand = at(120, 64, InventoryType.BREWING, Material.BREWING_STAND);
        Inventory besideStand = at(121, 64, InventoryType.HOPPER, Material.HOPPER);
        Inventory belowStand = at(120, 63, InventoryType.DROPPER, Material.DROPPER);
        // Whether the stand takes these shows a tick later.
        int before = withdrawn();
        move(above(120), stand, Material.DIRT);
        move(besideStand, stand, Material.NETHER_WART);
        move(above(120), stand, Material.NETHER_WART);
        stand.setItem(3, new ItemStack(Material.NETHER_WART));
        server.getScheduler().performOneTick();
        assertEquals(1, withdrawn() - before, "only the wart from above went in");
        assertMoved(0, besideStand, stand, Material.NETHER_WART);
        assertMoved(1, above(120), stand, Material.NETHER_WART);
        // What dragon's breath leaves in the slot is no ingredient.
        stand.setItem(3, new ItemStack(Material.GLASS_BOTTLE));
        before = withdrawn();
        move(above(120), stand, Material.GLASS_BOTTLE);
        server.getScheduler().performOneTick();
        assertEquals(0, withdrawn() - before, "a refused bottle");
        assertMoved(1, besideStand, stand, Material.BLAZE_POWDER);
        assertMoved(1, besideStand, stand, Material.GLASS_BOTTLE);
        stand.setItem(3, new ItemStack(Material.NETHER_WART, 64));
        assertMoved(0, belowStand, stand, Material.BLAZE_POWDER);
        for (int slot = 0; slot < 3; slot++) {
            stand.setItem(slot, new ItemStack(Material.GLASS_BOTTLE));
        }
        assertMoved(0, besideStand, stand, Material.GLASS_BOTTLE);

        Crafter crafter = (Crafter) holder(160, Material.CRAFTER);
        Inventory grid = HeldInventories.typed(crafter, InventoryType.CRAFTER);
        for (int slot = 1; slot < grid.getSize(); slot++) {
            crafter.setSlotDisabled(slot, true);
        }
        assertMoved(1, above(160), grid, Material.STICK);
        crafter.setSlotDisabled(0, true);
        assertMoved(0, above(160), grid, Material.STICK);

        // Not recorded themselves, but what leaves the hopper for them is.
        Inventory shelf = at(130, 64, InventoryType.CHISELED_BOOKSHELF, Material.CHISELED_BOOKSHELF);
        assertMoved(0, above(130), shelf, Material.STONE);
        assertMoved(1, above(130), shelf, Material.WRITTEN_BOOK);
        Inventory jukebox = at(140, 64, InventoryType.JUKEBOX, Material.JUKEBOX);
        assertMoved(0, above(140), jukebox, Material.STONE);
        assertMoved(1, above(140), jukebox, Material.MUSIC_DISC_CAT);
        Inventory composter = at(150, 64, InventoryType.COMPOSTER, Material.COMPOSTER);
        assertMoved(0, above(150), composter, Material.STONE);
        assertMoved(0, at(151, 64, InventoryType.HOPPER, Material.HOPPER), composter, Material.WHEAT);
        assertMoved(1, above(150), composter, Material.WHEAT);
    }

    /** Moves are added up per source, so each check looks at how much the withdrawals grew. */
    private void assertMoved(int expected, Inventory source, Inventory destination, Material item) {
        int before = withdrawn();
        move(source, destination, item);
        assertEquals(expected, withdrawn() - before, item + " into " + destination.getType());
    }

    private static int withdrawn() {
        return Recorded.events(Action.CONTAINER_WITHDRAW).stream().mapToInt(StoredEvent::amount).sum();
    }

    private Inventory above(int x) {
        return at(x, 65, InventoryType.HOPPER, Material.HOPPER);
    }

    private Inventory at(int x, int y, InventoryType type, Material material) {
        Block block = world.getBlockAt(x, y, 0);
        block.setType(material);
        return HeldInventories.placed(block.getLocation(), type);
    }

    private void enable() {
        TestPlugins.writeConfig(plugin, "logging:\n  hoppers: true\n");
        TestPlugins.reload();
    }

    private InventoryHolder holder(int x, Material material) {
        Block block = world.getBlockAt(x, 64, 0);
        block.setType(material);
        return (InventoryHolder) block.getState();
    }

    private void move(Inventory source, Inventory destination) {
        move(source, destination, Material.IRON_INGOT);
    }

    private void move(Inventory source, Inventory destination, Material item) {
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(source, new ItemStack(item), destination,
                true));
    }

    private void pickup(Inventory hopper, int amount) {
        Item item = world.dropItem(new Location(world, 0, 66, 0), new ItemStack(Material.GOLD_NUGGET, amount));
        server.getPluginManager().callEvent(new InventoryPickupItemEvent(hopper, item));
    }
}
