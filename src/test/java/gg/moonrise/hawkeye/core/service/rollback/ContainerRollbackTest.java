package gg.moonrise.hawkeye.core.service.rollback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.command.RollbackTestSupport;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.bus.SyncBus;
import gg.moonrise.hawkeye.core.repository.network.JobRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.capture.block.BlockCapture;
import gg.moonrise.hawkeye.core.service.network.JobRunner;
import gg.moonrise.hawkeye.core.service.network.NetworkJobService;
import gg.moonrise.hawkeye.core.service.query.QueryTargets;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.job.JobKind;
import gg.moonrise.hawkeye.entity.job.JobResult;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.listener.HeldInventories;
import gg.moonrise.hawkeye.support.ChestWorld;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.moss.paper.MossPaper;
import gg.moonrise.moss.spring.Disableable;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Item;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * Containers through rollback, restore, preview and undo: no item is added twice, lost without a word or
 * recorded as a viewer's, whoever runs what and whenever the server stops.
 */
public class ContainerRollbackTest {

    private static final int Y = 64;

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private PlayerMock alex;
    private PlayerMock bob;
    private EventRecorder recorder;
    private RollbackService rollbacks;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        TestPlugins.awaitStorage();
        world = server.addSimpleWorld("world");
        alex = server.addPlayer("Alex");
        bob = server.addPlayer("Bob");
        recorder = TestPlugins.bean(EventRecorder.class);
        rollbacks = TestPlugins.bean(RollbackService.class);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aStopHalfwayLeavesExactlyTheContainersAlreadyChangedFlagged() throws Exception {
        TestPlugins.writeConfig(plugin, "rollback:\n  blocks-per-tick: 1\n  concurrent-chunks: 1\n");
        TestPlugins.reload();
        List<Block> barrels = List.of(barrel(1), barrel(2), barrel(3));
        barrels.forEach(barrel -> withdrew(alex, barrel, 10));
        TestPlugins.flush();

        CompletableFuture<RollbackOutcome> outcome = start(server.getConsoleSender(), RollbackMode.ROLLBACK,
                everywhere());
        RollbackTestSupport.tickUntil(server, () -> barrels.stream().anyMatch(barrel -> diamonds(barrel) > 0),
                () -> "no barrel was refilled");
        stop();

        assertInstanceOf(RollbackOutcome.Failed.class, outcome.get());
        int refilled = 0;
        for (Block barrel : barrels) {
            assertEquals(diamonds(barrel) == 10, events(barrel).getFirst().rolledBack(),
                    "flagged exactly when changed: " + barrel.getLocation());
            refilled += diamonds(barrel) / 10;
        }
        assertEquals(1, refilled, "one change per tick, stopped after the first");
    }

    /** What has not begun when the server stops is left to its next run, which does it once. */
    @Test
    public void aStopLeavesTheNetworkJobsBehindTheOneItCutsShortWaiting() throws Exception {
        TestPlugins.writeConfig(plugin, "rollback:\n  blocks-per-tick: 1\n  concurrent-chunks: 1\n");
        TestPlugins.reload();
        List<Block> barrels = List.of(barrel(1), barrel(2), barrel(3));
        barrels.forEach(barrel -> withdrew(alex, barrel, 10));
        TestPlugins.flush();
        NetworkJobService jobs = TestPlugins.bean(NetworkJobService.class);
        HawkeyeExecutors executors = TestPlugins.bean(HawkeyeExecutors.class);
        LookupQuery query = new LookupQuery(new ServerScope.Named(Set.of("server")), new Area.World("world"),
                TimeWindow.ALL, Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY);

        CompletableFuture<JobResult> cut = new CompletableFuture<>();
        jobs.dispatch(JobKind.ROLLBACK, query, "Alex", (name, result) -> cut.complete(result))
                .get(10, TimeUnit.SECONDS);
        jobs.dispatch(JobKind.RESTORE, query, "Alex", (name, result) -> { }).get(10, TimeUnit.SECONDS);
        RollbackTestSupport.tickUntil(server, () -> barrels.stream().anyMatch(barrel -> diamonds(barrel) > 0),
                () -> "no barrel was refilled");
        stop();
        // Its end wakes a poll, and the threads for it are there until every Disableable is through.
        assertInstanceOf(JobResult.Failed.class, cut.get(10, TimeUnit.SECONDS));
        jobs.dispatch(JobKind.ROLLBACK, query, "Steve", (name, result) -> { }).get(10, TimeUnit.SECONDS);
        executors.maintenance().submit(() -> { }).get(10, TimeUnit.SECONDS);
        assertEquals(List.of("RESTORE Alex PENDING", "ROLLBACK Steve PENDING"), openJobs());

        List<String> begun = new CopyOnWriteArrayList<>();
        JobRunner runner = (kind, asked, issuer) -> {
            begun.add(kind + " " + issuer);
            return CompletableFuture.completedFuture(new JobResult.Applied(1, 0, 0, 5, 0));
        };
        HawkeyeExecutors nextRun = new HawkeyeExecutors();
        try {
            NetworkJobService next = new NetworkJobService(TestPlugins.bean(StorageManager.class),
                    TestPlugins.bean(QueryTargets.class), TestPlugins.bean(JobRepository.class),
                    TestPlugins.bean(SyncBus.class), nextRun, TestPlugins.bean(HawkeyeConfigProvider.class),
                    TestPlugins.bean(Clock.class),
                    new StaticListableBeanFactory(Map.of("runner", runner)).getBeanProvider(JobRunner.class));
            for (int i = 0; i < 3; i++) {
                next.pollSoon();
                nextRun.maintenance().submit(() -> { }).get(10, TimeUnit.SECONDS);
            }
            assertEquals(List.of("RESTORE Alex@server", "ROLLBACK Steve@server"), begun);
            assertEquals(List.of(), openJobs());
        } finally {
            nextRun.shutdown();
        }
    }

    /** What the server does to the plugin on /stop, before it saves the worlds. */
    private static void stop() {
        MossPaper.CONTEXT.getBeansOfType(Disableable.class).values().stream()
                .filter(bean -> bean.getClass().getPackageName()
                        .startsWith("gg.moonrise.hawkeye.core.service.rollback"))
                .forEach(Disableable::onDisable);
    }

    private static List<String> openJobs() throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        return database.read(connection -> TestPlugins.bean(JobRepository.class).open(connection, database.sql(),
                "server")).stream().map(job -> job.kind() + " " + job.issuer() + " " + job.status()).toList();
    }

    @Test
    public void aStalePreviewOrASecondIssuerInTheSameTickAddsNothingTwice() {
        Block barrel = barrel(1);
        withdrew(alex, barrel, 64);
        TestPlugins.flush();
        RollbackRequest preview = new RollbackRequest(RollbackMode.ROLLBACK, everywhere(), RollbackIssuer.of(bob), true,
                RollbackListener.NONE);
        assertInstanceOf(RollbackOutcome.Previewed.class, await(rollbacks.run(preview)));

        assertInstanceOf(RollbackOutcome.Applied.class, run(alex, RollbackMode.ROLLBACK));
        assertInstanceOf(RollbackOutcome.NothingToDo.class,
                await(rollbacks.apply(RollbackIssuer.of(bob), RollbackListener.NONE)));
        assertEquals(64, diamonds(barrel), "applying a preview someone else already carried out");

        assertInstanceOf(RollbackOutcome.Applied.class, run(alex, RollbackMode.RESTORE));
        assertEquals(0, diamonds(barrel));
        CompletableFuture<RollbackOutcome> first = start(alex, RollbackMode.ROLLBACK, everywhere());
        CompletableFuture<RollbackOutcome> second = start(bob, RollbackMode.ROLLBACK, everywhere());
        assertInstanceOf(RollbackOutcome.Applied.class, await(first));
        assertInstanceOf(RollbackOutcome.NothingToDo.class, await(second));
        assertEquals(64, diamonds(barrel), "two issuers in the same tick");
    }

    @Test
    public void itemsReturnedToAnOpenContainerAreNotTheViewersOwn() throws Exception {
        Block barrel = barrel(1);
        withdrew(alex, barrel, 10);
        TestPlugins.flush();
        // MockBukkit places a block's own inventory at the world spawn, so the spawn is where the barrel is.
        world.setSpawnLocation(barrel.getLocation());
        bob.openInventory(HeldInventories.of((Container) barrel.getState()));
        inventory(barrel).addItem(new ItemStack(Material.EMERALD, 3));

        run(alex, RollbackMode.ROLLBACK);
        bob.closeInventory();
        TestPlugins.flush();

        List<StoredEvent> bobs = events(barrel).stream().filter(event -> event.actor().name().equals("Bob")).toList();
        assertEquals(1, bobs.size(), "only the emeralds Bob put in himself: " + bobs);
        assertEquals("minecraft:emerald", bobs.getFirst().subject());
        assertEquals(3, bobs.getFirst().amount());
        assertEquals(10, diamonds(barrel));
    }

    @Test
    public void aReplacedContainerGetsItsOwnContentsBackAndKeepsWhatOthersPutIn() {
        Block barrel = barrel(1);
        inventory(barrel).setItem(4, new ItemStack(Material.DIAMOND, 10));
        broke(alex, barrel);
        placed(alex, barrel);
        deposited(alex, barrel, 6);
        inventory(barrel).addItem(new ItemStack(Material.EMERALD, 2));
        TestPlugins.flush();

        run(alex, RollbackMode.ROLLBACK);

        assertEquals(10, diamonds(barrel));
        assertEquals(new ItemStack(Material.DIAMOND, 10), inventory(barrel).getItem(4), "in its own slot");
        assertEquals(2, count(barrel, Material.EMERALD), "nothing the rollback does not know about is destroyed");

        run(alex, RollbackMode.RESTORE);

        assertEquals(6, diamonds(barrel), "the old contents leave with the old barrel");
        assertEquals(2, count(barrel, Material.EMERALD));
    }

    @Test
    public void whatSomeoneTookFromAReplacedContainerIsNeitherTakenFromTheOldOneNorCreatedByAnUndo() {
        Block barrel = barrel(1);
        inventory(barrel).setItem(4, new ItemStack(Material.DIAMOND, 10));
        broke(alex, barrel);
        placed(alex, barrel);
        deposited(alex, barrel, 6);
        // Someone emptied the new barrel, so its six diamonds cannot be taken back.
        inventory(barrel).clear();
        // This one was placed with ten diamonds in it, four of which are gone.
        Block shulker = world.getBlockAt(2, Y, 0);
        BlockState air = shulker.getState();
        shulker.setType(Material.BARREL);
        inventory(shulker).setItem(0, new ItemStack(Material.DIAMOND, 10));
        TestPlugins.bean(BlockCapture.class).placed(Actors.of(alex), air);
        inventory(shulker).setItem(0, new ItemStack(Material.DIAMOND, 6));
        TestPlugins.flush();

        assertTrue(assertInstanceOf(RollbackOutcome.Applied.class, run(alex, RollbackMode.ROLLBACK)).unapplied()
                .isEmpty(), "the six went with the barrel they were put in");
        assertEquals(10, diamonds(barrel));
        assertEquals(Material.AIR, shulker.getType());

        assertInstanceOf(RollbackOutcome.NothingToDo.class, run(alex, RollbackMode.ROLLBACK));
        assertEquals(10, diamonds(barrel), "the same rollback again takes nothing from the old barrel");

        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex));
        assertEquals(0, diamonds(barrel), "whoever emptied the new barrel still has its six");
        assertEquals(6, diamonds(shulker), "only what the rollback removed");
    }

    @Test
    public void anUndoBringsBackWhatWentWithAContainerButNotWhatALaterUndoDidNotFind() {
        Block barrel = world.getBlockAt(1, Y, 0);
        placed(alex, barrel);
        deposited(alex, barrel, 64);
        // Someone took four of them, so the deposit cannot be taken out as a whole.
        inventory(barrel).removeItem(new ItemStack(Material.DIAMOND, 4));
        TestPlugins.flush();

        run(alex, RollbackMode.ROLLBACK);
        assertEquals(Material.AIR, barrel.getType());
        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex));
        assertEquals(60, diamonds(barrel), "what the rollback removed");

        run(alex, RollbackMode.ROLLBACK);
        run(bob, RollbackMode.RESTORE);
        inventory(barrel).clear();
        assertInstanceOf(RollbackOutcome.Applied.class, undo(bob));
        assertEquals(Material.AIR, barrel.getType());
        assertInstanceOf(RollbackOutcome.NothingToDo.class, undo(alex));
        assertEquals(Material.AIR, barrel.getType(), "Bob was the last to touch it, and found it empty");
    }

    @Test
    public void aContainerBrokenAgainAfterARollbackReturnsItsContentsOnce() {
        Block barrel = barrel(1);
        inventory(barrel).setItem(4, new ItemStack(Material.DIAMOND, 10));
        broke(alex, barrel);
        TestPlugins.flush();
        run(alex, RollbackMode.ROLLBACK);
        broke(bob, barrel);
        TestPlugins.flush();
        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex));
        gone(barrel);

        run(alex, RollbackMode.ROLLBACK);

        assertEquals(10, diamonds(barrel), "both breaks are of the same barrel");
    }

    @Test
    public void whatHadNoRoomInAContainerThatGoesIsNotCreatedByAnUndo() {
        Block barrel = world.getBlockAt(1, Y, 0);
        placed(alex, barrel);
        withdrew(alex, barrel, 10);
        fill(barrel, 0);
        TestPlugins.flush();

        run(alex, RollbackMode.ROLLBACK);
        assertEquals(Material.AIR, barrel.getType());
        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex));

        assertEquals(27 * 64, count(barrel, Material.STONE));
        assertEquals(0, diamonds(barrel), "Alex has had them all along");
        assertTrue(world.getEntitiesByClass(Item.class).isEmpty(), "nor dropped beside it");
    }

    @Test
    public void anUndoTakesAwayWhatWasDroppedBecauseNoContainerStoodThereFirst() {
        ChestWorld chests = new ChestWorld("chests");
        server.addWorld(chests);
        LookupQuery query = LookupQuery.at(new Area.World("chests"));
        Block block = chests.getBlockAt(1, Y, 0);
        block.setType(Material.DIRT);
        TestPlugins.bean(BlockCapture.class).broken(Actors.of(alex), block);
        // Bob's chest, which Alex broke after digging the dirt.
        block.setType(Material.CHEST);
        inventory(block).setItem(3, new ItemStack(Material.DIAMOND, 6));
        TestPlugins.bean(BlockCapture.class).broken(Actors.of(alex), block);
        block.setType(Material.AIR);
        TestPlugins.flush();

        await(start(alex, RollbackMode.ROLLBACK, query));
        assertEquals(Material.DIRT, block.getType());
        Item dropped = chests.getEntitiesByClass(Item.class).iterator().next();
        assertEquals(new ItemStack(Material.DIAMOND, 6), dropped.getItemStack());
        // Two more of someone's merge with them.
        dropped.setItemStack(new ItemStack(Material.DIAMOND, 8));
        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex));
        assertEquals(2, dropped.getItemStack().getAmount());
        await(start(alex, RollbackMode.ROLLBACK, query));

        assertEquals(8, chests.getEntitiesByClass(Item.class).stream()
                .mapToInt(item -> item.getItemStack().getAmount()).sum(), "Bob's six exist once");
    }

    @Test
    public void anUndoLeavesABlockAloneThatSomeoneElseSetSince() {
        Block barrel = barrel(1);
        inventory(barrel).setItem(4, new ItemStack(Material.DIAMOND, 10));
        broke(alex, barrel);
        placed(alex, barrel);
        inventory(barrel).setItem(0, new ItemStack(Material.EMERALD, 6));
        TestPlugins.flush();
        run(alex, RollbackMode.ROLLBACK);
        CompletableFuture<RollbackOutcome> bobs = start(bob, RollbackMode.RESTORE,
                everywhere().withActions(Set.of(Action.BLOCK_PLACE)));

        // Asked for before Bob's operation is over, and before a network job of Alex's own is sent.
        CompletableFuture<RollbackOutcome> undo = rollbacks.undo(RollbackIssuer.of(alex), RollbackListener.NONE);
        rollbacks.sendingJob(RollbackIssuer.of(alex).key()).accept(true);

        assertInstanceOf(RollbackOutcome.Applied.class, await(bobs));
        assertInstanceOf(RollbackOutcome.NothingToDo.class, await(undo));

        assertEquals(Material.BARREL, barrel.getType(), "the barrel Bob restored, not the air before it");
        assertEquals(10, diamonds(barrel));
        assertEquals(6, count(barrel, Material.EMERALD));
    }

    @Test
    public void aStolenDepositIsNotTakenFromWhatOthersPutIntoTheNextContainer() throws Exception {
        Block barrel = barrel(1);
        deposited(alex, barrel, 10);
        // Bob took them, and set a barrel with diamonds of his own where Alex broke the first one.
        inventory(barrel).clear();
        broke(alex, barrel);
        barrel.setBlockData(Material.BARREL.createBlockData(), false);
        inventory(barrel).addItem(new ItemStack(Material.DIAMOND, 12));
        TestPlugins.flush();

        run(alex, RollbackMode.ROLLBACK);
        assertInstanceOf(RollbackOutcome.NothingToDo.class, run(alex, RollbackMode.ROLLBACK));

        assertEquals(12, diamonds(barrel));
        assertTrue(events(barrel).stream().allMatch(StoredEvent::rolledBack), "nothing is left for a third time");
    }

    @Test
    public void aRepeatLeavesAloneWhatWasReturnedFromTheContainerThatStoodThereNext() {
        Block barrel = barrel(1);
        deposited(alex, barrel, 10);
        // Bob takes the ten, and puts ten into the barrel Alex sets there next. Alex takes those and breaks it too.
        inventory(barrel).clear();
        broke(alex, barrel);
        placed(alex, barrel);
        withdrew(alex, barrel, 10);
        broke(alex, barrel);
        TestPlugins.flush();

        run(alex, RollbackMode.ROLLBACK);
        assertInstanceOf(RollbackOutcome.NothingToDo.class, run(alex, RollbackMode.ROLLBACK));

        assertEquals(10, diamonds(barrel), "Bob's");
    }

    @Test
    public void whatDropsBesideAFullContainerDoesNotHideThePlayersOwnDeposit() {
        Block barrel = barrel(1);
        fill(barrel, 1);
        deposited(alex, barrel, 64);
        broke(alex, barrel);
        // Bob's own, in a barrel of his own at the same place.
        barrel.setBlockData(Material.BARREL.createBlockData(), false);
        inventory(barrel).addItem(new ItemStack(Material.DIAMOND, 64));
        TestPlugins.flush();

        run(alex, RollbackMode.ROLLBACK);

        assertEquals(0, diamonds(barrel), "Alex got the sixty-four when the first one broke");
        assertEquals(64, world.getEntitiesByClass(Item.class).stream().mapToInt(item -> item.getItemStack()
                .getAmount()).sum(), "Bob's, for which the full barrel has no room");
    }

    @Test
    public void anUndoTakesOutAgainWhatWasReturnedFromAmongOtherPeoplesItems() {
        Block barrel = barrel(1);
        inventory(barrel).addItem(new ItemStack(Material.EMERALD, 5));
        broke(alex, barrel);
        placed(alex, barrel);
        // Bob's ten, four of which Alex took.
        inventory(barrel).addItem(new ItemStack(Material.DIAMOND, 6));
        withdrew(alex, barrel, 4);
        TestPlugins.flush();
        run(alex, RollbackMode.ROLLBACK);
        assertEquals(10, diamonds(barrel));

        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex));

        assertEquals(6, diamonds(barrel), "Alex has the other four again");
        assertEquals(0, count(barrel, Material.EMERALD));
    }

    @Test
    public void whatOthersHadInAPlayersOwnReplacementComesBackWithoutThePlayersShare() {
        Block barrel = barrel(1);
        broke(alex, barrel);
        placed(alex, barrel);
        // Three of Alex's eight are taken by someone, and five of Bob's emeralds are in there when Alex breaks it.
        deposited(alex, barrel, 8);
        inventory(barrel).removeItem(new ItemStack(Material.DIAMOND, 3));
        inventory(barrel).addItem(new ItemStack(Material.EMERALD, 5));
        broke(alex, barrel);
        placed(alex, barrel);
        TestPlugins.flush();

        run(alex, RollbackMode.ROLLBACK);

        assertEquals(5, count(barrel, Material.EMERALD));
        assertEquals(0, diamonds(barrel), "Alex still has what was left of the eight");
        // An undo takes out what the rollback had put in, not what Bob adds.
        inventory(barrel).addItem(new ItemStack(Material.DIAMOND, 6));
        inventory(barrel).addItem(new ItemStack(Material.EMERALD, 1));
        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex));
        assertEquals(6, diamonds(barrel));
        assertEquals(1, count(barrel, Material.EMERALD));
    }

    @Test
    public void anUndoLeavesTheContainerSomeoneHadSetThereMeanwhile() {
        Block replaced = barrel(1);
        broke(alex, replaced);
        Block cleared = barrel(2);
        placed(alex, cleared);
        broke(alex, cleared);
        Block hopper = world.getBlockAt(3, Y, 0);
        recorder.record(Action.BLOCK_PLACE, Actors.of(alex), world, 3, Y, 0,
                "minecraft:hopper[enabled=true,facing=down]", "minecraft:air", 0, null);
        gone(hopper);
        // Bob's, in place of the one Alex broke, where Alex's own had been, and instead of Alex's hopper.
        List<Block> bobs = List.of(replaced, cleared, hopper);
        bobs.forEach(barrel -> {
            barrel.setBlockData(Material.BARREL.createBlockData(), false);
            inventory(barrel).addItem(new ItemStack(Material.EMERALD, 5));
        });
        TestPlugins.flush();
        run(alex, RollbackMode.ROLLBACK);
        assertEquals(5, count(replaced, Material.EMERALD));
        assertEquals(Material.AIR, cleared.getType());

        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex));

        bobs.forEach(barrel -> {
            assertEquals(Material.BARREL, barrel.getType());
            assertEquals(5, count(barrel, Material.EMERALD));
        });
    }

    @Test
    public void anUndoReturnsWhatTwoContainersHeldInTheSameSlot() {
        Block barrel = barrel(1);
        inventory(barrel).setItem(0, new ItemStack(Material.DIAMOND, 10));
        broke(alex, barrel);
        // Someone else's barrel, which Alex took from and broke too.
        inventory(barrel).setItem(0, new ItemStack(Material.EMERALD, 8));
        barrel.setBlockData(Material.BARREL.createBlockData(), false);
        recorder.container(Action.CONTAINER_WITHDRAW, Actors.of(alex), barrel.getLocation(),
                new ItemStack(Material.EMERALD), 2);
        TestPlugins.bean(BlockCapture.class).broken(Actors.of(alex), barrel);
        gone(barrel);
        TestPlugins.flush();
        run(alex, RollbackMode.ROLLBACK);
        assertEquals(10, count(barrel, Material.EMERALD));
        inventory(barrel).removeItem(new ItemStack(Material.DIAMOND, 1));

        run(alex, RollbackMode.RESTORE);
        gone(barrel);
        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex));

        assertEquals(9, diamonds(barrel));
        assertEquals(10, count(barrel, Material.EMERALD));
    }

    @Test
    public void aNetworkJobHidesTheLastOperationUntilItIsRefused() {
        Block barrel = barrel(1);
        withdrew(alex, barrel, 10);
        TestPlugins.flush();
        run(alex, RollbackMode.ROLLBACK);
        Consumer<Boolean> first = rollbacks.sendingJob(RollbackIssuer.of(alex).key());
        Consumer<Boolean> second = rollbacks.sendingJob(RollbackIssuer.of(alex).key());

        first.accept(false);
        assertInstanceOf(RollbackOutcome.NothingToUndo.class, undo(alex), "the second may still get there");
        // Bob changes the same events in the meantime, back and forth.
        run(bob, RollbackMode.RESTORE);
        run(bob, RollbackMode.ROLLBACK);
        second.accept(false);
        assertInstanceOf(RollbackOutcome.NothingToDo.class, undo(alex), "Bob was the last to touch them");
        assertEquals(10, diamonds(barrel));

        run(alex, RollbackMode.RESTORE);
        first = rollbacks.sendingJob(RollbackIssuer.of(alex).key());
        rollbacks.sendingJob(RollbackIssuer.of(alex).key()).accept(true);
        first.accept(false);
        assertInstanceOf(RollbackOutcome.NothingToUndo.class, undo(alex), "the one sent is what they did last");
        assertEquals(0, diamonds(barrel));

        CompletableFuture<RollbackOutcome> stillRunning = start(alex, RollbackMode.ROLLBACK, everywhere());
        first = rollbacks.sendingJob(RollbackIssuer.of(alex).key());
        assertInstanceOf(RollbackOutcome.Applied.class, await(stillRunning));
        first.accept(true);
        assertInstanceOf(RollbackOutcome.NothingToUndo.class, undo(alex), "asked for before the job");
        run(alex, RollbackMode.RESTORE);
        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex), "asked for after it");
    }

    @Test
    public void itemsThatDoNotFitStayAvailableForAnotherRollback() throws Exception {
        Block barrel = barrel(1);
        withdrew(alex, barrel, 10);
        withdrew(alex, barrel, 5);
        fill(barrel, 0);
        inventory(barrel).setItem(0, new ItemStack(Material.DIAMOND, 57));
        TestPlugins.flush();

        RollbackOutcome.Applied partial = assertInstanceOf(RollbackOutcome.Applied.class,
                run(alex, RollbackMode.ROLLBACK));

        assertEquals(1, partial.events());
        assertEquals(62, diamonds(barrel), "the five fit, the ten do not");
        assertEquals(1, events(barrel).stream().filter(StoredEvent::rolledBack).count());

        inventory(barrel).setItem(9, null);
        assertEquals(1, assertInstanceOf(RollbackOutcome.Applied.class, run(alex, RollbackMode.ROLLBACK)).events());
        assertEquals(72, diamonds(barrel));
    }

    @Test
    public void anUndoReversesWhatTheLastOperationDidAndNothingElse() throws Exception {
        Block emptied = barrel(1);
        deposited(alex, emptied, 10);
        inventory(emptied).clear();
        Block older = barrel(2);
        withdrew(alex, older, 7);
        TestPlugins.flush();

        // Bob holds Alex's ten diamonds: there is nothing to take out of the first barrel.
        run(alex, RollbackMode.ROLLBACK);
        assertEquals(7, diamonds(older));
        assertFalse(events(emptied).getFirst().rolledBack(), "a deposit nothing was taken back from");
        Block newer = barrel(3);
        withdrew(alex, newer, 4);
        TestPlugins.flush();
        run(alex, RollbackMode.ROLLBACK);
        assertEquals(4, diamonds(newer));

        assertInstanceOf(RollbackOutcome.Applied.class, undo(alex));

        assertEquals(0, diamonds(newer));
        assertEquals(0, diamonds(emptied), "an undo creates no items");
        assertEquals(7, diamonds(older), "an earlier rollback of the same query stays");
        assertTrue(events(older).getFirst().rolledBack());
    }

    private RollbackOutcome undo(PlayerMock player) {
        return await(rollbacks.undo(RollbackIssuer.of(player), RollbackListener.NONE));
    }

    private Block barrel(int x) {
        Block block = world.getBlockAt(x, Y, 0);
        block.setType(Material.BARREL);
        return block;
    }

    private void withdrew(PlayerMock player, Block block, int amount) {
        recorder.container(Action.CONTAINER_WITHDRAW, Actors.of(player), block.getLocation(),
                new ItemStack(Material.DIAMOND), amount);
    }

    private void deposited(PlayerMock player, Block block, int amount) {
        inventory(block).addItem(new ItemStack(Material.DIAMOND, amount));
        recorder.container(Action.CONTAINER_DEPOSIT, Actors.of(player), block.getLocation(),
                new ItemStack(Material.DIAMOND), amount);
    }

    private void broke(PlayerMock player, Block block) {
        TestPlugins.bean(BlockCapture.class).broken(Actors.of(player), block);
        gone(block);
    }

    /** Leaves air. MockBukkit makes no inventory for a barrel set by its block data, so an empty one waits there. */
    private static void gone(Block block) {
        block.setType(Material.BARREL);
        inventory(block).clear();
        block.setBlockData(Material.AIR.createBlockData(), false);
    }

    private void placed(PlayerMock player, Block block) {
        recorder.record(Action.BLOCK_PLACE, Actors.of(player), world, block.getX(), block.getY(), block.getZ(),
                "minecraft:barrel[facing=north,open=false]", "minecraft:air", 0, null);
        block.setType(Material.BARREL);
    }

    private static void fill(Block block, int from) {
        for (int slot = from; slot < inventory(block).getSize(); slot++) {
            inventory(block).setItem(slot, new ItemStack(Material.STONE, 64));
        }
    }

    private static Inventory inventory(Block block) {
        return ((Container) block.getState()).getInventory();
    }

    private static int diamonds(Block block) {
        return count(block, Material.DIAMOND);
    }

    private static int count(Block block, Material material) {
        return inventory(block).all(material).values().stream().mapToInt(ItemStack::getAmount).sum();
    }

    private static List<StoredEvent> events(Block block) throws Exception {
        return TestPlugins.bean(EventStore.class).find(TestPlugins.awaitStorage().home(),
                LookupQuery.at(new Area.Block("world", block.getX(), block.getY(), block.getZ())),
                new ShardScope.All(), 0, 100, false);
    }

    private static LookupQuery everywhere() {
        return LookupQuery.at(new Area.World("world"));
    }

    private RollbackOutcome run(CommandSender issuer, RollbackMode mode) {
        return await(start(issuer, mode, everywhere()));
    }

    private CompletableFuture<RollbackOutcome> start(CommandSender issuer, RollbackMode mode, LookupQuery query) {
        return rollbacks.run(new RollbackRequest(mode, query, RollbackIssuer.of(issuer), false,
                RollbackListener.NONE));
    }

    private RollbackOutcome await(CompletableFuture<RollbackOutcome> outcome) {
        RollbackTestSupport.tickUntil(server, outcome::isDone, () -> "the operation did not finish");
        return outcome.join();
    }
}
