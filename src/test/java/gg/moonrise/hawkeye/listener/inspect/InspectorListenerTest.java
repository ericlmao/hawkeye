package gg.moonrise.hawkeye.listener.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.inspect.InspectorService;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.support.TestCommandManager;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.ui.lookup.AwaitReplies;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Chest;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Inspector clicks on a mocked server, through the registered listener. */
public class InspectorListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private PlayerMock alex;
    private EventRecorder recorder;
    private InspectorService inspector;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        TestPlugins.awaitStorage();
        world = server.addSimpleWorld("world");
        alex = server.addPlayer("Alex");
        alex.setOp(true);
        alex.setLocation(new Location(world, 0, 64, 0));
        TestPlugins.drain(alex);
        recorder = TestPlugins.bean(EventRecorder.class);
        inspector = TestPlugins.bean(InspectorService.class);
        inspector.toggle(alex.getUniqueId());
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void leftClickShowsTheBlockHistoryWithoutBreakingItAndPageContinuesIt() {
        Block block = block(5, 64, 5, Material.STONE);
        placeAndBreak(5, 64, 5);
        placeAndBreak(6, 64, 5);
        PlayerInteractEvent click = click(org.bukkit.event.block.Action.LEFT_CLICK_BLOCK, null, block);
        assertTrue(cancelled(click));
        click(org.bukkit.event.block.Action.LEFT_CLICK_BLOCK, null, block);
        List<String> reply = AwaitReplies.reply(server, alex);
        assertEquals(3, reply.size(), reply.toString());
        assertEquals(List.of(), AwaitReplies.quiet(server, alex), "a repeated click runs one lookup");
        assertEquals("----- Hawkeye 5 64 5 -----", reply.getFirst());
        assertTrue(reply.get(1).contains("#fire broke stone"), reply.get(1));
        assertTrue(reply.get(2).contains("Alex placed stone"), reply.get(2));

        BlockBreakEvent breaking = new BlockBreakEvent(block, alex);
        server.getPluginManager().callEvent(breaking);
        assertTrue(breaking.isCancelled(), "breaking while inspecting");

        Block busy = block(65, 64, 5, Material.STONE);
        for (int i = 0; i < 5; i++) {
            placeAndBreak(65, 64, 5);
        }
        click(org.bukkit.event.block.Action.LEFT_CLICK_BLOCK, null, busy);
        List<String> first = AwaitReplies.reply(server, alex);
        assertEquals(10, first.size(), first.toString());
        assertEquals("Page 1 of 2 (10 events) [Next page >] or /hawkeye page 2", first.getLast());
        TestCommandManager commands = TestPlugins.commands();
        commands.run(alex, "hawkeye page 2");
        List<String> second = AwaitReplies.reply(server, alex);
        assertEquals("----- Hawkeye 65 64 5 (page 2 of 2) -----", second.getFirst());
        assertEquals(4, second.size(), second.toString());
    }

    @Test
    public void rightClickOrPlacingShowsTheSpotItWouldChangeAndABlockThatHoldsItemsItsTransactions() {
        Block chest = block(1, 64, 1, Material.CHEST);
        recorder.record(Action.BLOCK_PLACE, Actors.of(alex), world, 1, 64, 1, "minecraft:chest", "minecraft:air", 0,
                null);
        recorder.record(Action.CONTAINER_DEPOSIT, Actors.of(alex), world, 1, 64, 1, "minecraft:diamond", null, 5,
                null);
        PlayerInteractEvent onChest = click(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, chest);
        assertTrue(cancelled(onChest));
        List<String> transactions = AwaitReplies.reply(server, alex);
        assertEquals(2, transactions.size(), "transactions only: " + transactions);
        assertTrue(transactions.get(1).contains("Alex added 5x diamond"), transactions.get(1));

        List<Material> types = List.of(Material.CHISELED_BOOKSHELF, Material.JUKEBOX);
        for (int x = 0; x < types.size(); x++) {
            Material type = types.get(x);
            Block holder = block(x, 70, 3, type);
            recorder.record(Action.CONTAINER_WITHDRAW, Actors.of(alex), world, x, 70, 3, "minecraft:book", null, 1,
                    null);
            assertTrue(cancelled(click(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, holder)), type.name());
            List<String> reply = AwaitReplies.reply(server, alex);
            assertEquals("----- Hawkeye " + x + " 70 3 -----", reply.getFirst(), type.name());
            assertTrue(reply.stream().anyMatch(line -> line.contains("Alex removed 1x book")), reply.toString());
        }

        Block face = block(15, 64, 5, Material.STONE);
        placeAndBreak(15, 65, 5);
        assertTrue(cancelled(click(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, face)));
        List<String> elsewhere = AwaitReplies.reply(server, alex);
        assertEquals("----- Hawkeye 15 65 5 -----", elsewhere.getFirst(), "the block on the clicked face");
        assertEquals(3, elsewhere.size(), elsewhere.toString());

        Block filled = block(25, 64, 5, Material.STONE);
        placeAndBreak(25, 65, 5);
        assertTrue(cancelled(click(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, new ItemStack(Material.DIRT),
                filled)));
        assertEquals("----- Hawkeye 25 65 5 -----", AwaitReplies.reply(server, alex).getFirst(),
                "with a block, the spot it would fill");

        Block grass = block(37, 64, 7, Material.SHORT_GRASS);
        placeAndBreak(37, 64, 7);
        assertTrue(cancelled(click(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, new ItemStack(Material.DIRT),
                grass)));
        assertEquals("----- Hawkeye 37 64 7 -----", AwaitReplies.reply(server, alex).getFirst(),
                "with a block on a replaceable block, that block");

        Block tall = block(47, 64, 7, Material.SHORT_GRASS);
        placeAndBreak(47, 65, 7);
        assertTrue(cancelled(click(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, tall)));
        assertEquals("----- Hawkeye 47 65 7 -----", AwaitReplies.reply(server, alex).getFirst(),
                "with an empty hand on a replaceable block, the block above");

        Block against = block(55, 64, 5, Material.STONE);
        Block placed = block(55, 65, 5, Material.DIRT);
        placeAndBreak(55, 65, 5);
        BlockPlaceEvent place = new BlockPlaceEvent(placed, placed.getState(), against, new ItemStack(Material.DIRT),
                alex, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(place);
        assertTrue(place.isCancelled());
        assertEquals("----- Hawkeye 55 65 5 -----", AwaitReplies.reply(server, alex).getFirst(),
                "placing shows that spot instead of placing");
    }

    @Test
    public void eitherHalfOfADoubleChestShowsTheTransactionsOfBoth() {
        List<BlockFace> facings = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);
        for (int i = 0; i < facings.size(); i++) {
            BlockFace facing = facings.get(i);
            Material type = i % 2 == 0 ? Material.CHEST : Material.TRAPPED_CHEST;
            // A left half's other half stands clockwise of the side it faces.
            BlockFace side = facings.get((i + 1) % facings.size());
            Block left = half(block(5, 64, 20 * i, type), facing, Chest.Type.LEFT);
            Block right = half(block(5 + side.getModX(), 64, 20 * i + side.getModZ(), type), facing, Chest.Type.RIGHT);
            deposit(left, "minecraft:diamond");
            deposit(right, "minecraft:emerald");
            deposit(left.getRelative(side.getOppositeFace()), "minecraft:dirt");
            deposit(right.getRelative(side), "minecraft:dirt");

            click(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, left);
            click(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, right);
            List<String> reply = AwaitReplies.reply(server, alex);
            assertEquals(3, reply.size(), facing + ": " + reply);
            assertEquals("----- Hawkeye " + Math.min(left.getX(), right.getX()) + " 64 "
                    + Math.min(left.getZ(), right.getZ()) + " -----", reply.getFirst());
            assertTrue(reply.stream().anyMatch(line -> line.contains("Alex added 1x diamond")), reply.toString());
            assertTrue(reply.stream().anyMatch(line -> line.contains("Alex added 1x emerald")), reply.toString());
            assertEquals(List.of(), AwaitReplies.quiet(server, alex), "both halves are one lookup");

            // Off and on again forgets the last click.
            inspector.toggle(alex.getUniqueId());
            inspector.toggle(alex.getUniqueId());
            click(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, right);
            assertEquals(withoutAges(reply), withoutAges(AwaitReplies.reply(server, alex)), facing.name());
        }
    }

    @Test
    public void clicksAreLeftAloneWithoutTheInspectorWhichLosingThePermissionOrLeavingTurnsOff() {
        inspector.toggle(alex.getUniqueId());
        Block block = block(5, 64, 5, Material.STONE);
        assertFalse(cancelled(click(org.bukkit.event.block.Action.LEFT_CLICK_BLOCK, null, block)));
        assertTrue(AwaitReplies.quiet(server, alex).isEmpty(), "without the inspector");

        inspector.toggle(alex.getUniqueId());
        alex.setOp(false);
        assertFalse(cancelled(click(org.bukkit.event.block.Action.LEFT_CLICK_BLOCK, null, block)));
        assertFalse(inspector.isInspecting(alex.getUniqueId()), "losing the permission");

        alex.setOp(true);
        inspector.toggle(alex.getUniqueId());
        server.getPluginManager().callEvent(new PlayerQuitEvent(alex, Component.empty(),
                PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertFalse(inspector.isInspecting(alex.getUniqueId()), "leaving");
    }

    private Block block(int x, int y, int z, Material type) {
        Block block = world.getBlockAt(x, y, z);
        block.setType(type);
        return block;
    }

    private static Block half(Block block, BlockFace facing, Chest.Type type) {
        Chest chest = (Chest) block.getBlockData();
        chest.setFacing(facing);
        chest.setType(type);
        block.setBlockData(chest);
        return block;
    }

    private static List<String> withoutAges(List<String> reply) {
        return reply.stream().map(line -> line.replaceFirst("^\\d+s ", "")).toList();
    }

    private void deposit(Block at, String item) {
        recorder.record(Action.CONTAINER_DEPOSIT, Actors.of(alex), world, at.getX(), at.getY(), at.getZ(), item, null,
                1, null);
    }

    private void placeAndBreak(int x, int y, int z) {
        recorder.record(Action.BLOCK_PLACE, Actors.of(alex), world, x, y, z, "minecraft:stone", "minecraft:air", 0,
                null);
        recorder.record(Action.BLOCK_BREAK, Actors.FIRE, world, x, y, z, "minecraft:stone", "minecraft:air", 0, null);
    }

    private PlayerInteractEvent click(org.bukkit.event.block.Action action, @Nullable ItemStack item, Block block) {
        PlayerInteractEvent event = new PlayerInteractEvent(alex, action, item, block, BlockFace.UP,
                EquipmentSlot.HAND);
        server.getPluginManager().callEvent(event);
        return event;
    }

    /** A cancelled interaction denies both the clicked block and the item in hand. */
    private static boolean cancelled(PlayerInteractEvent event) {
        return event.useInteractedBlock() == Event.Result.DENY && event.useItemInHand() == Event.Result.DENY;
    }
}
