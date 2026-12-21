package gg.moonrise.hawkeye.core.service.lookup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.queue.event.EventWriter;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.lookup.page.LookupPager;
import gg.moonrise.hawkeye.core.service.lookup.page.PageResult;
import gg.moonrise.hawkeye.core.sql.Migrations;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.LookupOrder;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TextSearch;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** Lookups against the plugin's SQLite storage on a mocked server. */
public class LookupServiceTest {

    private static final LookupQuery EVERYWHERE = LookupQuery.at(new Area.Everywhere());

    /** The threads of {@code HawkeyeExecutors}' query pool. */
    private static final int QUERY_THREADS = 4;

    private ServerMock server;
    private TestHawkeyePlugin plugin;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aLookupSeesEventsStillQueued() throws Exception {
        LookupService lookups = start();
        World world = server.addSimpleWorld("world");
        LookupFixtures.breaks(Actors.NATURE, world, 3);

        assertEquals(3, page(lookups, 0).events().size());
    }

    @Test
    public void aContainerTypeNarrowsTransactionsByTheBlockTheItemMovedThrough() throws Exception {
        LookupService lookups = start();
        World world = server.addSimpleWorld("world");
        world.getBlockAt(0, 64, 0).setType(Material.CHEST);
        world.getBlockAt(5, 64, 0).setType(Material.BARREL);
        EventRecorder recorder = TestPlugins.bean(EventRecorder.class);
        ItemStack diamond = new ItemStack(Material.DIAMOND);
        recorder.container(Action.CONTAINER_WITHDRAW, Actors.NATURE, new Location(world, 0, 64, 0), diamond, 3);
        recorder.container(Action.CONTAINER_WITHDRAW, Actors.NATURE, new Location(world, 5, 64, 0), diamond, 2);
        recorder.container(Action.CONTAINER_DEPOSIT, Actors.NATURE, new Location(world, 0, 64, 0), diamond, 1);
        // An entity's container (a chest minecart on a rail) has no container block.
        recorder.container(Action.CONTAINER_WITHDRAW, Actors.NATURE, new Location(world, 9, 64, 0), diamond, 4);

        LookupQuery chests = new LookupQuery(new ServerScope.Local(), new Area.Everywhere(), TimeWindow.ALL, Set.of(),
                Set.of(), Set.of(Action.CONTAINER_WITHDRAW), Set.of("minecraft:diamond"), Set.of(), RollbackState.ANY,
                ItemSearch.NONE, TextSearch.NONE, Set.of("minecraft:chest"), LookupOrder.NEWEST_FIRST);
        for (int pass = 0; pass < 2; pass++) {
            LookupOutcome.Page page = assertInstanceOf(LookupOutcome.Page.class,
                    lookups.page(chests, 0, 8).get(20, TimeUnit.SECONDS));
            assertEquals(List.of(3), page.events().stream().map(StoredEvent::amount).toList(),
                    pass == 0 ? "queued" : "stored");
            TestPlugins.flush();
        }
    }

    @Test
    public void aDatabaseThatIsNotReadyIsReportedAtOnce() throws Exception {
        LookupFixtures.loadWith(server, """
                storage:
                  type: MYSQL
                  host: 127.0.0.1
                  port: 1
                  username: hawkeye
                  password: ''
                  connection-timeout-millis: 250
                """);
        LookupService lookups = TestPlugins.bean(LookupService.class);

        assertInstanceOf(LookupOutcome.NotReady.class, lookups.page(EVERYWHERE, 0, 8).get(5, TimeUnit.SECONDS));
        assertInstanceOf(LookupOutcome.NotReady.class, lookups.count(EVERYWHERE).get(5, TimeUnit.SECONDS));
        // The writer, woken by a flush while there is no database, answers it at once instead of holding it.
        TestPlugins.bean(EventWriter.class).flush().get(5, TimeUnit.SECONDS);
    }

    @Test
    public void anUnreadableShardWarnsAndOnceReadableItsTiedIdsSurvivePageJumps() throws Exception {
        // A remote shard is never migrated, so an empty SQLite file has no tables to read.
        LookupFixtures.loadWith(server, """
                network:
                  shards:
                    - name: east
                      storage:
                        type: SQLITE
                        sqlite-file: east.db
                """);
        TestPlugins.awaitStorage();
        LookupService lookups = TestPlugins.bean(LookupService.class);
        World world = server.addSimpleWorld("world");
        LookupFixtures.breaks(Actors.NATURE, world, 3);
        TestPlugins.flush();
        LookupQuery network = new LookupQuery(new ServerScope.Network(), new Area.Everywhere(), TimeWindow.ALL,
                Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY);

        LookupOutcome.Page page = assertInstanceOf(LookupOutcome.Page.class,
                lookups.page(network, 0, 8).get(20, TimeUnit.SECONDS));
        assertEquals(3, page.events().size());
        assertEquals(1, page.warnings().size(), page.warnings().toString());
        assertEquals("east", page.warnings().getFirst().shard());

        LookupOutcome.Count count = assertInstanceOf(LookupOutcome.Count.class,
                lookups.count(network).get(20, TimeUnit.SECONDS));
        assertEquals(3, count.total());
        assertEquals("east", count.warnings().getFirst().shard());

        LookupQuery named = new LookupQuery(new ServerScope.Named(Set.of("server")), new Area.Everywhere(),
                TimeWindow.ALL, Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY);
        LookupOutcome.Page available = assertInstanceOf(LookupOutcome.Page.class,
                lookups.page(named, 0, 8).get(20, TimeUnit.SECONDS));
        assertEquals(page.events().stream().map(StoredEvent::id).toList(),
                available.events().stream().map(StoredEvent::id).toList());
        assertEquals("east", available.warnings().getFirst().shard());

        // A freshly migrated second shard allocates the same node and the same ranks for the same second.
        Shard east = TestPlugins.bean(StorageManager.class).shards().getLast();
        ServerNode node = east.database().read(connection -> {
            Migrations.apply(connection, east.database().dialect(), east.database().tables());
            return new ServerRepository().register(connection, east.database().sql(), "east", "east", 1);
        });
        List<PendingEvent> copy = page.events().stream().map(event -> new PendingEvent(
                EventIds.slotStamp(EventIds.slot(event.id()), EventIds.rank(event.id())), event.world(), event.position(),
                event.actor(), Action.BLOCK_BREAK, event.subject(), event.secondary(), 0, null)).toList();
        TestPlugins.bean(EventStore.class).write(east, node, node.scope(), copy);
        LookupPager pager = TestPlugins.bean(LookupPager.class);
        PageResult.Shown first = assertInstanceOf(PageResult.Shown.class,
                pager.open(server.getConsoleSender(), network, 1).get(20, TimeUnit.SECONDS));
        assertEquals(new LookupTotal.Exact(6), first.view().total());
        List<StoredEvent> seen = new ArrayList<>(first.view().events());
        for (int number : List.of(6, 2, 3, 4, 5)) {
            seen.addAll(assertInstanceOf(PageResult.Shown.class, pager.page(server.getConsoleSender(), number)
                    .get(20, TimeUnit.SECONDS)).view().events());
        }
        assertEquals(6, seen.stream().map(event -> event.server() + ":" + event.id()).distinct().count());
        assertEquals(3, seen.stream().map(StoredEvent::id).distinct().count());
    }

    @Test
    public void aFullQueryPoolRefusesTheLookupAndOneStuckBehindOthersTimesOut() throws Exception {
        LookupService lookups = start();
        server.addSimpleWorld("world");
        CountDownLatch release = new CountDownLatch(1);
        try {
            occupy(release, QUERY_THREADS);
            ExecutorService query = TestPlugins.bean(HawkeyeExecutors.class).query();
            assertThrows(RejectedExecutionException.class, () -> {
                for (int i = 0; i < 10_000; i++) {
                    query.execute(() -> await(release));
                }
            });
            assertEquals(new LookupOutcome.Failed(LookupService.BUSY), lookups.count(EVERYWHERE).get(10,
                    TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }

        TestPlugins.writeConfig(plugin, "lookup:\n  timeout-seconds: 1\n");
        TestPlugins.reload();
        CountDownLatch held = new CountDownLatch(1);
        try {
            occupy(held, QUERY_THREADS);
            assertInstanceOf(LookupOutcome.TimedOut.class, lookups.page(EVERYWHERE, 0, 8).get(10, TimeUnit.SECONDS));
        } finally {
            held.countDown();
        }
        assertInstanceOf(LookupOutcome.Page.class, lookups.page(EVERYWHERE, 0, 8).get(20, TimeUnit.SECONDS));
    }

    /** Occupies {@code threads} query threads with tasks that wait for {@code release}. */
    private static void occupy(CountDownLatch release, int threads) throws InterruptedException {
        ExecutorService query = TestPlugins.bean(HawkeyeExecutors.class).query();
        CountDownLatch running = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            query.execute(() -> {
                running.countDown();
                await(release);
            });
        }
        assertTrue(running.await(10, TimeUnit.SECONDS), "the query threads did not start");
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private LookupService start() {
        plugin = TestPlugins.load();
        TestPlugins.awaitStorage();
        return TestPlugins.bean(LookupService.class);
    }

    private static LookupOutcome.Page page(LookupService lookups, long cursor) throws Exception {
        return assertInstanceOf(LookupOutcome.Page.class, lookups.page(EVERYWHERE, cursor, 8).get(20,
                TimeUnit.SECONDS));
    }
}
