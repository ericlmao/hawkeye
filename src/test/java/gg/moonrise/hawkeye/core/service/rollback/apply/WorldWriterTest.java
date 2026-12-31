package gg.moonrise.hawkeye.core.service.rollback.apply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.container.OpenContainers;
import gg.moonrise.hawkeye.core.service.capture.text.SignText;
import gg.moonrise.hawkeye.core.service.rollback.plan.ContainerSwap;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import gg.moonrise.hawkeye.core.service.rollback.plan.SignPatch;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignSides;
import gg.moonrise.hawkeye.entity.payload.SignStyle;
import gg.moonrise.hawkeye.support.WaxableSign;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.serialize.EntityBytes;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import gg.moonrise.hawkeye.util.serialize.PlainEntitySerializer;
import io.papermc.paper.block.TileStateInventoryHolder;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Spliterator;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.Jukebox;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.minecart.StorageMinecart;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** The world side of a planned change, on MockBukkit blocks and entities. */
public class WorldWriterTest {

    private ServerMock server;
    private World world;
    private WorldWriter writer;
    /** Containers whose viewers were settled before a change, with whether an entity's was still there. */
    private final List<Boolean> settled = new ArrayList<>();

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        // The writer touches only the world: no plugin context or database is needed.
        writer = new WorldWriter(MockBukkit.createMockPlugin("Hawkeye"), new EntityBytes(new PlainEntitySerializer()),
                new HolderBlocks(), new OpenContainers() {
                    @Override
                    public void beforeChange(@NotNull Inventory inventory) {
                        settled.add(!(inventory.getHolder() instanceof Entity entity) || entity.isValid());
                    }

                    @Override
                    public void beforeBreak(@NotNull Block block) {
                        throw new AssertionError("nothing is broken here");
                    }
                });
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    /** A caller changing the data it got (a preview adjusting a state) never changes what the next caller gets. */
    @Test
    public void everyCallerGetsItsOwnCopyOfABlockState() {
        String state = "minecraft:oak_stairs[facing=east]";
        Stairs first = (Stairs) writer.blockData(state).orElseThrow();
        first.setFacing(BlockFace.NORTH);

        BlockData second = writer.blockData(state).orElseThrow();
        assertEquals(BlockFace.EAST, ((Stairs) second).getFacing());
        assertEquals(writer.blockData(state).orElseThrow(), second);
    }

    @Test
    public void signTextIsWrittenOnTheFlaggedSidesOnly() {
        Block block = world.getBlockAt(2, 64, 2);
        block.setType(Material.OAK_SIGN);
        Sign sign = (Sign) block.getState();
        sign.getSide(Side.FRONT).line(3, Component.text("gone"));
        sign.getSide(Side.BACK).line(0, Component.text("kept"));
        sign.update(true, false);

        SignPatch patch = new SignPatch(new SignSides(List.of("{\"text\":\"hello\"}", "plain"), List.of()), true,
                false, null);
        assertEquals(WorldWriter.Effect.BLOCK, effect(new PlannedChange.SetSignText(position(2, 64, 2),
                patch, List.of(1L))));

        Sign written = (Sign) block.getState();
        assertEquals(Component.text("hello"), written.getSide(Side.FRONT).line(0));
        assertEquals(Component.text("plain"), written.getSide(Side.FRONT).line(1));
        assertEquals(Component.empty(), written.getSide(Side.FRONT).line(3));
        assertEquals(Component.text("kept"), written.getSide(Side.BACK).line(0));
        assertEquals(WorldWriter.Effect.NONE, effect(new PlannedChange.SetSignText(position(3, 64, 2),
                SignPatch.full(SignSides.EMPTY, null), List.of(1L))), "sign text needs a sign");
    }

    @Test
    public void aSignSetAnewGetsItsDyeGlowAndWaxBack() {
        // MockBukkit keeps the sign's state when its block data is set again.
        Block block = WaxableSign.at(world.getBlockAt(5, 64, 2), Material.OAK_SIGN);
        SignStyle style = new SignStyle("light_blue", true, "red", false, true);
        assertEquals(WorldWriter.Effect.BLOCK, effect(new PlannedChange.SetBlock(position(5, 64, 2),
                "minecraft:oak_sign[rotation=0,waterlogged=false]", new byte[0],
                SignPatch.full(new SignSides(List.of("{\"text\":\"hello\"}"), List.of()), style), ContainerSwap.NONE,
                false, List.of(1L))));

        Sign written = (Sign) block.getState();
        assertEquals(Component.text("hello"), written.getSide(Side.FRONT).line(0));
        assertEquals(style, SignText.style(written));
    }

    @Test
    public void aReplacedBlockKeepsNothingOfTheOldOneAndItemsWithoutAPlaceAreDropped() {
        Block barrel = block(6, Material.BARREL);
        Container named = (Container) barrel.getState();
        named.customName(Component.text("Bob's"));
        named.update(true, false);
        ((Container) barrel.getState()).getInventory().addItem(new ItemStack(Material.STONE, 5));

        assertEquals(WorldWriter.Effect.NONE, effect(new PlannedChange.SetBlock(position(6, 64, 0),
                "minecraft:not_a_block", new byte[0], SignPatch.NONE, ContainerSwap.NONE, true, List.of(1L))));
        assertEquals(Material.BARREL, barrel.getType(), "an unknown block state changes nothing");
        assertEquals(Component.text("Bob's"), ((Container) barrel.getState()).customName());
        assertEquals(5, count(barrel, Material.STONE));

        effect(new PlannedChange.SetBlock(position(6, 64, 0), "minecraft:barrel[facing=up,open=false]", new byte[0],
                SignPatch.NONE, ContainerSwap.NONE, true, List.of(1L)));
        assertNull(((Container) barrel.getState()).customName(), "another barrel of the same kind");
        assertEquals(5, count(barrel, Material.STONE), "what others put in stays");

        byte[] sticks = ItemBytes.serialize(new ItemStack(Material.STICK, 64));
        effect(new PlannedChange.SetBlock(position(6, 64, 0), "minecraft:barrel[facing=up,open=false]", new byte[0],
                SignPatch.NONE, swap(IntStream.range(0, 27).mapToObj(slot -> new Payload.Slot(slot, sticks)).toList(),
                List.of()), true, List.of(1L)));
        assertEquals(27 * 64, count(barrel, Material.STICK));
        assertEquals(5, world.getEntitiesByClass(Item.class).stream()
                .mapToInt(item -> item.getItemStack().getAmount()).sum());
    }

    @Test
    public void itemsWithoutRoomInAContainerThatIsReplacedGoWithIt() {
        Block barrel = block(7, Material.BARREL);
        for (int slot = 0; slot < 27; slot++) {
            ((Container) barrel.getState()).getInventory().setItem(slot, new ItemStack(Material.STONE, 64));
        }
        List<Payload.Slot> ten = List.of(new Payload.Slot(0, ItemBytes.serialize(new ItemStack(Material.DIAMOND, 10))));
        RunState run = new RunState(new UndoLimits());

        // Placed with ten diamonds, which someone took before the barrel was filled up with stone.
        assertNull(writer.apply(world, new PlannedChange.AdjustItems(position(7, 64, 0), "minecraft:diamond",
                new byte[0], List.of(new PlannedChange.ItemEvent(3, 10)), true), run).unapplied());
        WorldWriter.Outcome replaced = writer.apply(world, new PlannedChange.SetBlock(position(7, 64, 0),
                "minecraft:barrel[facing=up,open=false]", new byte[0], SignPatch.NONE, swap(ten, ten), true,
                List.of(1L, 2L)), run);

        assertEquals(List.of(1L, 2L, 3L), replaced.settled(), "or a repeat would add them to the barrel put back");
        assertEquals(10, count(barrel, Material.DIAMOND));
        assertEquals(26 * 64, count(barrel, Material.STONE));
    }

    @Test
    public void whatIsOwedToAContainerThatGoesIsWhatItsDepositsDidNotBringIn() {
        Block barrel = block(7, Material.BARREL);
        UndoLimits limits = new UndoLimits();
        RunState run = new RunState(limits);

        // 64 put in and 32 of them taken out again; someone else has the rest.
        WorldWriter.Outcome outcome = writer.apply(world, new PlannedChange.AdjustItems(position(7, 64, 0),
                "minecraft:diamond", new byte[0], List.of(new PlannedChange.ItemEvent(1, -64),
                new PlannedChange.ItemEvent(2, 32)), true), run);

        assertEquals(List.of(1L, 2L), outcome.settled());
        assertTrue(limits.skips(1) && limits.skips(2), "neither was made, so an undo reverses neither");
        assertEquals(0, count(barrel, Material.DIAMOND));
        assertTrue(run.takeCarried(barrel).isEmpty(), "the 32 came from the 64");
    }

    @Test
    public void anItemChangeReachesOnlyTheContentsOfItsOwnTime() {
        Block barrel = block(8, Material.BARREL);
        ((Container) barrel.getState()).getInventory().addItem(new ItemStack(Material.STONE, 7));
        byte[] diamonds = ItemBytes.serialize(new ItemStack(Material.DIAMOND, 10));
        byte[] emeralds = ItemBytes.serialize(new ItemStack(Material.EMERALD, 10));
        UndoLimits limits = new UndoLimits();
        RunState run = new RunState(limits);

        // The first barrel, then somebody's second one: five diamonds put into that one were stolen from it.
        WorldWriter.Outcome swapped = writer.apply(world, new PlannedChange.SetBlock(position(8, 64, 0),
                "minecraft:barrel[facing=up,open=false]", new byte[0], SignPatch.NONE, new ContainerSwap(List.of(
                new ContainerSwap.Returned(List.of(new Payload.Slot(0, diamonds)), new ContainerSwap.Span(0, 10),
                        List.of(), List.of()),
                new ContainerSwap.Returned(List.of(new Payload.Slot(0, emeralds)), new ContainerSwap.Span(10, 20),
                        List.of(change("minecraft:diamond", 11, -5), change("minecraft:emerald", 12, -4),
                                change("minecraft:gold_ingot", 13, 3)), List.of(new Payload.Slot(0,
                                ItemBytes.serialize(new ItemStack(Material.EMERALD, 1)))))),
                List.of(), new ContainerSwap.Span(20, Long.MAX_VALUE), false, List.of()), true,
                List.of(10L, 20L, 11L, 12L, 13L)),
                run);

        assertEquals(List.of(10L, 20L, 11L, 12L, 13L), swapped.settled());
        assertEquals(10, count(barrel, Material.DIAMOND), "nothing of the first barrel's is missing in the second");
        assertEquals(5, count(barrel, Material.EMERALD), "ten, less four put in and one it was placed with");
        assertEquals(3, count(barrel, Material.GOLD_INGOT));

        // Put into the first barrel, and stolen: not what is there now, nor what a second run should look for.
        assertEquals(List.of(5L), writer.apply(world, change("minecraft:emerald", 5, -4), run).settled());
        assertEquals(List.of(6L), writer.apply(world, change("minecraft:stone", 6, -7), run).settled());
        assertTrue(limits.skips(5) && limits.skips(6));
        assertEquals(List.of(7L), writer.apply(world, change("minecraft:diamond", 7, -4), run).settled());
        assertEquals(6, count(barrel, Material.DIAMOND));
        assertEquals(5, count(barrel, Material.EMERALD));
        assertEquals(7, count(barrel, Material.STONE));
    }

    @Test
    public void theOtherHalfsEventsOfTheSameSecondDoNotReachWhatCameBack() {
        // MockBukkit joins no chests; a rejoined half on a server: scripts/smoke/rollback-player.js.
        Block half = block(8, Material.CHEST);
        Block other = block(9, Material.CHEST);
        long second = EventIds.EPOCH_MILLIS + 5_000;
        long broken = EventIds.compose(second, 1, 7);
        RunState run = new RunState(new UndoLimits());
        run.returned(half, List.of(new Payload.Slot(0, ItemBytes.serialize(new ItemStack(Material.DIAMOND, 10)))),
                new ContainerSwap.Span(Long.MIN_VALUE, broken));
        ItemStack diamond = new ItemStack(Material.DIAMOND);

        RunState.Reach here = run.reach(List.of(half), diamond, half);
        RunState.Reach there = run.reach(List.of(half), diamond, other);
        long sameSecond = EventIds.compose(second, 1, 3);
        assertEquals(0, here.outOfReach(sameSecond), "at one position ids follow time");
        assertEquals(10, there.outOfReach(sameSecond), "between two they follow the place");
        assertEquals(0, there.elsewhere(sameSecond), "but nobody knows that it was elsewhere");
        assertEquals(0, there.outOfReach(EventIds.compose(second - 1_000, 1, 9)));
        assertEquals(10, there.outOfReach(EventIds.compose(second + 1_000, 1, 0)));
        assertEquals(10, there.elsewhere(EventIds.compose(second + 1_000, 1, 0)));

        // What an event takes out again is in nobody's way, and no event takes the same item as another.
        assertEquals(4, here.taken(sameSecond, 4));
        assertEquals(6, here.taken(sameSecond, 9));
        assertEquals(0, here.taken(sameSecond, 1));
        assertEquals(0, run.reach(List.of(half), diamond, other).outOfReach(sameSecond));
    }

    /** A shop's chest can have been broken and placed again a thousand times: the server waits for all of it at once. */
    @Test
    public void whatHasNoRoomIsTakenOffTheContainersThatCameLastByLookingIntoEachOnce() {
        Block barrel = block(8, Material.BARREL);
        RunState run = new RunState(new UndoLimits());
        List<CountedItems> containers = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            containers.add(new CountedItems(List.of(new ItemStack(Material.DIAMOND, 3),
                    new ItemStack(Material.EMERALD, 2))));
            run.movedOn(barrel, false, barrel, containers.get(i), new ContainerSwap.Span(i * 10, i * 10 + 10));
        }
        ItemStack named = new ItemStack(Material.DIAMOND, 5);
        named.editMeta(meta -> meta.displayName(Component.text("Bob's")));
        List<ItemStack> dropped = new ArrayList<>(List.of(named));
        // All but four diamonds and two emeralds, in stacks of any size.
        IntStream.range(0, 149).forEach(i -> dropped.addAll(List.of(new ItemStack(Material.DIAMOND, 4),
                new ItemStack(Material.EMERALD, i == 0 ? 2 : i % 2 == 0 ? 1 : 4))));
        assertEquals(596, amount(dropped, Material.DIAMOND) - 5);
        dropped.add(new ItemStack(Material.EMERALD, 398 - amount(dropped, Material.EMERALD)));

        run.dropped(barrel, dropped);

        RunState.Reach diamonds = run.reach(List.of(barrel), new ItemStack(Material.DIAMOND), barrel);
        RunState.Reach emeralds = run.reach(List.of(barrel), new ItemStack(Material.EMERALD), barrel);
        assertEquals(1, diamonds.outOfReach(5), "the second container has one left");
        assertEquals(3, diamonds.outOfReach(15), "the first all three");
        assertEquals(4, diamonds.outOfReach(1_995), "the last none");
        assertEquals(0, emeralds.outOfReach(5));
        assertEquals(2, emeralds.outOfReach(15));
        assertEquals(0, run.reach(List.of(barrel), named, barrel).outOfReach(15));
        assertEquals(1, containers.stream().skip(2).mapToInt(items -> items.looks).max().orElseThrow(),
                "however many stacks had no room, and nobody asks an empty one again");
    }

    @Test
    public void containerItemsAreTakenOutAndPutBack() {
        Block block = world.getBlockAt(3, 64, 3);
        block.setType(Material.CHEST);
        Container chest = (Container) block.getState();
        chest.getInventory().addItem(new ItemStack(Material.DIAMOND, 10));

        assertEquals(WorldWriter.Effect.ITEMS, adjust(3, 64, 3, "minecraft:diamond", -4));
        assertEquals(6, count(block, Material.DIAMOND));
        assertEquals(WorldWriter.Effect.ITEMS, adjust(3, 64, 3, "minecraft:diamond", 70));
        assertEquals(76, count(block, Material.DIAMOND));
        assertEquals(WorldWriter.Effect.NONE, adjust(4, 64, 3, "minecraft:diamond", 1));
    }

    @Test
    public void blocksThatHoldItemsWithoutBeingContainersTakeThemBackAndGiveThemUp() {
        Block bookshelf = block(11, Material.CHISELED_BOOKSHELF);
        Block shelf = block(12, Material.OAK_SHELF);
        Block lectern = block(13, Material.LECTERN);
        Block pot = block(14, Material.DECORATED_POT);

        assertEquals(WorldWriter.Effect.ITEMS, adjust(11, 64, 0, "minecraft:enchanted_book", 2));
        assertEquals(WorldWriter.Effect.ITEMS, adjust(12, 64, 0, "minecraft:diamond", 3));
        assertEquals(WorldWriter.Effect.ITEMS, adjust(13, 64, 0, "minecraft:writable_book", 1));
        assertEquals(WorldWriter.Effect.ITEMS, adjust(14, 64, 0, "minecraft:emerald", 5));
        assertEquals(2, held(bookshelf, Material.ENCHANTED_BOOK));
        assertEquals(3, held(shelf, Material.DIAMOND));
        assertEquals(1, held(lectern, Material.WRITABLE_BOOK));
        assertEquals(5, held(pot, Material.EMERALD));

        assertEquals(WorldWriter.Effect.ITEMS, adjust(11, 64, 0, "minecraft:enchanted_book", -1));
        assertEquals(WorldWriter.Effect.ITEMS, adjust(12, 64, 0, "minecraft:diamond", -3));
        assertEquals(1, held(bookshelf, Material.ENCHANTED_BOOK));
        assertEquals(0, held(shelf, Material.DIAMOND));
        assertEquals(WorldWriter.Effect.NONE, adjust(12, 64, 0, "minecraft:diamond", -1));
    }

    @Test
    public void aJukeboxGetsItsRecordBackAndGivesUpTheSameOne() {
        Block block = block(15, Material.JUKEBOX);

        assertEquals(WorldWriter.Effect.ITEMS, adjust(15, 64, 0, "minecraft:music_disc_cat", 1));
        assertEquals(Material.MUSIC_DISC_CAT, ((Jukebox) block.getState()).getRecord().getType());
        assertEquals(WorldWriter.Effect.NONE, adjust(15, 64, 0, "minecraft:music_disc_13", 1));
        assertEquals(WorldWriter.Effect.NONE, adjust(15, 64, 0, "minecraft:music_disc_13", -1));

        assertEquals(WorldWriter.Effect.ITEMS, adjust(15, 64, 0, "minecraft:music_disc_cat", -1));
        assertTrue(((Jukebox) block.getState()).getRecord().isEmpty());
    }

    @Test
    public void anEntityIsRemovedByItsUuidOnlyOnItsOwnRegionsThreadAndNeverAPlayer() throws Exception {
        Zombie zombie = world.spawn(new Location(world, 1.5, 64, 1.5), Zombie.class);
        AtomicReference<WorldWriter.Effect> effect = new AtomicReference<>();

        // MockBukkit says a thread owns an entity's region only when it is the main thread.
        Thread other = new Thread(() -> effect.set(effect(new PlannedChange.RemoveEntity(
                position(1, 64, 1), zombie.getUniqueId(), 1))));
        other.start();
        other.join(TimeUnit.SECONDS.toMillis(10));
        assertEquals(WorldWriter.Effect.NONE, effect.get(), "an entity of another region is left alone");
        assertTrue(zombie.isValid());

        assertEquals(WorldWriter.Effect.ENTITY, effect(new PlannedChange.RemoveEntity(position(1, 64, 1),
                zombie.getUniqueId(), 1)));
        assertFalse(zombie.isValid());
        assertNull(world.getEntity(zombie.getUniqueId()));
        assertEquals(WorldWriter.Effect.NONE, effect(new PlannedChange.RemoveEntity(position(1, 64, 1),
                zombie.getUniqueId(), 1)), "a missing entity is nothing");

        PlayerMock player = server.addPlayer("Alex");
        player.teleport(new Location(world, 1, 64, 1));
        assertEquals(WorldWriter.Effect.NONE, effect(new PlannedChange.RemoveEntity(position(1, 64, 1),
                player.getUniqueId(), 1)), "players are never removed");
        assertTrue(player.isValid());
    }

    @Test
    public void itemsGoIntoAnEmptyItemFrameAndOutOfOneHoldingThemUnlessAContainerBlockIsThereToo() {
        Block chest = world.getBlockAt(5, 64, 5);
        chest.setType(Material.CHEST);
        ItemFrame frame = world.spawn(new Location(world, 5.5, 64.5, 5.97), ItemFrame.class);
        assertEquals(WorldWriter.Effect.ITEMS, adjust(5, 64, 5, "minecraft:diamond", 1));
        assertEquals(1, count(chest, Material.DIAMOND), "the container block comes first");
        assertTrue(frame.getItem().isEmpty());
        chest.setType(Material.AIR);
        assertTrue(frame.isValid());

        assertEquals(WorldWriter.Effect.ITEMS, adjust(5, 64, 5, "minecraft:diamond", 1));
        assertEquals(Material.DIAMOND, frame.getItem().getType());
        assertEquals(1, frame.getItem().getAmount());
        assertEquals(WorldWriter.Effect.NONE, adjust(5, 64, 5, "minecraft:emerald", 1));
        assertEquals(WorldWriter.Effect.NONE, adjust(5, 64, 5, "minecraft:emerald", -1));
        assertEquals(Material.DIAMOND, frame.getItem().getType());

        assertEquals(WorldWriter.Effect.ITEMS, adjust(5, 64, 5, "minecraft:diamond", -1));
        assertTrue(frame.getItem().isEmpty());
        assertEquals(WorldWriter.Effect.NONE, adjust(5, 64, 6, "minecraft:diamond", 1));
    }

    @Test
    public void itemsGoOntoAnArmourStandAndOffIt() {
        ArmorStand stand = world.spawn(new Location(world, 7.5, 64, 7.5), ArmorStand.class);

        assertEquals(WorldWriter.Effect.ITEMS, adjust(7, 64, 7, "minecraft:iron_sword", 2));
        assertEquals(Material.IRON_SWORD, stand.getItem(EquipmentSlot.HAND).getType());
        assertEquals(Material.IRON_SWORD, stand.getItem(EquipmentSlot.OFF_HAND).getType());
        assertEquals(WorldWriter.Effect.NONE, adjust(7, 64, 7, "minecraft:stick", 1));

        stand.setItem(EquipmentSlot.HEAD, new ItemStack(Material.DIAMOND_HELMET));
        assertEquals(WorldWriter.Effect.ITEMS, adjust(7, 64, 7, "minecraft:iron_sword", -1));
        assertTrue(stand.getItem(EquipmentSlot.HAND).isEmpty());
        assertEquals(Material.IRON_SWORD, stand.getItem(EquipmentSlot.OFF_HAND).getType());
        assertEquals(WorldWriter.Effect.ITEMS, adjust(7, 64, 7, "minecraft:diamond_helmet", -1));
        assertTrue(stand.getItem(EquipmentSlot.HEAD).isEmpty());
    }

    @Test
    public void itemsGoIntoAStorageMinecartAndOutOfIt() {
        StorageMinecart minecart = world.spawn(new Location(world, 11.5, 64.06, 11.5), StorageMinecart.class);

        assertEquals(WorldWriter.Effect.ITEMS, adjust(11, 64, 11, "minecraft:diamond", 70));
        assertEquals(70, count(minecart.getInventory().getContents(), Material.DIAMOND));
        assertEquals(WorldWriter.Effect.ITEMS, adjust(11, 64, 11, "minecraft:diamond", -65));
        assertEquals(5, count(minecart.getInventory().getContents(), Material.DIAMOND));
        assertEquals(WorldWriter.Effect.NONE, adjust(11, 64, 11, "minecraft:emerald", -1));
        assertEquals(WorldWriter.Effect.NONE, adjust(11, 64, 12, "minecraft:diamond", 1));

        settled.clear();
        assertEquals(WorldWriter.Effect.ENTITY, effect(new PlannedChange.RemoveEntity(position(11, 64, 11),
                minecart.getUniqueId(), 1)));
        assertEquals(List.of(true), settled, "what drops out of it is not taken by whoever has it open");
    }

    private Block block(int x, Material material) {
        Block block = world.getBlockAt(x, 64, 0);
        block.setType(material);
        return block;
    }

    private static int held(Block block, Material material) {
        int total = 0;
        for (ItemStack stack : ((TileStateInventoryHolder) block.getState()).getInventory().getContents()) {
            if (stack != null && stack.getType() == material) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    private static PlannedChange.AdjustItems change(String material, long event, int delta) {
        return new PlannedChange.AdjustItems(position(8, 64, 0), material, new byte[0],
                List.of(new PlannedChange.ItemEvent(event, delta)), false);
    }

    private WorldWriter.Effect adjust(int x, int y, int z, String material, int delta) {
        return effect(new PlannedChange.AdjustItems(position(x, y, z), material, new byte[0],
                List.of(new PlannedChange.ItemEvent(1, delta)), false));
    }

    /** Makes a change and checks that each of its events is either settled or reported. */
    private WorldWriter.Effect effect(PlannedChange change) {
        WorldWriter.Outcome outcome = writer.apply(world, change, new RunState(new UndoLimits()));
        int left = outcome.unapplied() == null ? 0 : outcome.unapplied().events();
        assertEquals(change.events().size(), outcome.settled().size() + left, "events answered for");
        return outcome.effect();
    }

    private static int count(Block block, Material material) {
        return count(((Container) block.getState()).getInventory().getContents(), material);
    }

    private static int amount(List<ItemStack> items, Material material) {
        return items.stream().filter(item -> item.getType() == material).mapToInt(ItemStack::getAmount).sum();
    }

    private static int count(ItemStack[] contents, Material material) {
        int total = 0;
        for (ItemStack stack : contents) {
            if (stack != null && stack.getType() == material) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    private static ContainerSwap swap(List<Payload.Slot> arriving, List<Payload.Slot> leaving) {
        return new ContainerSwap(List.of(returned(arriving)), List.of(returned(leaving)), ContainerSwap.Span.ALWAYS,
                false, List.of());
    }

    private static ContainerSwap.Returned returned(List<Payload.Slot> slots) {
        return new ContainerSwap.Returned(slots, ContainerSwap.Span.ALWAYS, List.of(), List.of());
    }

    private static long position(int x, int y, int z) {
        return BlockPositions.pack(x, y, z);
    }

    /** Items that count how often someone goes through them. */
    private static final class CountedItems extends ArrayList<ItemStack> {

        private int looks;

        private CountedItems(List<ItemStack> items) {
            super(items);
        }

        @Override
        public Iterator<ItemStack> iterator() {
            looks++;
            return super.iterator();
        }

        @Override
        public Spliterator<ItemStack> spliterator() {
            looks++;
            return super.spliterator();
        }
    }
}
