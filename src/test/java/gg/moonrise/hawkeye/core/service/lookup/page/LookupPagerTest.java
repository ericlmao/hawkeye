package gg.moonrise.hawkeye.core.service.lookup.page;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.lookup.LookupCursor;
import gg.moonrise.hawkeye.core.service.lookup.LookupFixtures;
import gg.moonrise.hawkeye.core.service.lookup.LookupOutcome;
import gg.moonrise.hawkeye.core.service.lookup.LookupService;
import gg.moonrise.hawkeye.core.service.lookup.LookupTotal;
import gg.moonrise.hawkeye.core.service.lookup.LookupWarning;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.LookupOrder;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.TextSearch;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.serialize.ItemDetailsTest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Opening lookups and turning their pages, against real storage. */
public class LookupPagerTest {

    private static final LookupQuery EVERYWHERE = LookupQuery.at(new Area.Everywhere());

    private ServerMock server;
    private World world;
    private LookupPager pager;
    private CommandSender console;

    /** Loads the plugin; {@link #aLowerBoundIsNeverBelowWhatPageOneShows()} needs none of it. */
    private void boot() {
        boot("");
    }

    /** Loads the plugin with a {@code config.yml}. */
    private void boot(String config) {
        server = MockBukkit.mock();
        TestHawkeyePlugin plugin = TestPlugins.load();
        if (!config.isEmpty()) {
            TestPlugins.writeConfig(plugin, config);
            TestPlugins.reload();
        }
        TestPlugins.awaitStorage();
        world = server.addSimpleWorld("world");
        pager = TestPlugins.bean(LookupPager.class);
        console = server.getConsoleSender();
    }

    @AfterEach
    public void tearDown() {
        if (MockBukkit.isMocked()) {
            MockBukkit.unmock();
        }
    }

    @Test
    public void openingShowsPageOneWithTheTotalPagesFollowAndPageOneStaysPinned() throws Exception {
        boot();
        LookupFixtures.breaks(Actors.NATURE, world, 20);

        PageView view = shown(pager.open(console, EVERYWHERE, 8));

        assertEquals(1, view.page());
        assertEquals(new LookupTotal.Exact(20), view.total());
        assertEquals(OptionalInt.of(3), view.pages());
        assertEquals(8, view.events().size());
        assertTrue(view.hasMore());
        LookupSession session = TestPlugins.bean(LookupSessions.class).get(console).orElseThrow();
        assertEquals(2, session.knownPages());
        assertEquals(view.events().getFirst().id() + 1, session.start(1).id());
        assertEquals(view.events().getLast().id(), session.start(2).id());

        PageView second = shown(pager.page(console, 2));
        PageView third = shown(pager.page(console, 3));
        assertEquals(List.of(11, 3), List.of(second.events().getFirst().x(), third.events().getFirst().x()));
        assertTrue(second.hasMore());
        assertFalse(third.hasMore());
        assertEquals(new PageResult.OutOfRange(3), pager.page(console, 4).get(20, TimeUnit.SECONDS));

        LookupFixtures.breaks(Actors.FIRE, world, 3);
        assertEquals(view.events(), shown(pager.page(console, 1)).events(),
                "page one stays pinned when new events arrive");
    }

    @Test
    public void aPageBeyondTheKnownOnesIsReachedByWalking() throws Exception {
        boot();
        LookupFixtures.breaks(Actors.NATURE, world, 30);
        shown(pager.open(console, EVERYWHERE, 4));

        PageView sixth = shown(pager.page(console, 6));

        assertEquals(List.of(9, 8, 7, 6), sixth.events().stream().map(StoredEvent::x).toList());
        assertTrue(sixth.hasMore());
        LookupSession session = TestPlugins.bean(LookupSessions.class).get(console).orElseThrow();
        assertEquals(7, session.knownPages());
        assertEquals(List.of(13, 12, 11, 10), shown(pager.page(console, 5)).events().stream()
                .map(StoredEvent::x).toList());

        LookupQuery oldest = new LookupQuery(EVERYWHERE.servers(), EVERYWHERE.area(), EVERYWHERE.time(), Set.of(),
                Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY, ItemSearch.NONE, TextSearch.NONE, Set.of(),
                LookupOrder.OLDEST_FIRST);
        assertEquals(List.of(0, 1, 2, 3), shown(pager.open(console, oldest, 4)).events().stream()
                .map(StoredEvent::x).toList());
        assertEquals(List.of(20, 21, 22, 23), shown(pager.page(console, 6)).events().stream()
                .map(StoredEvent::x).toList(), "walking forward in time");
        LookupFixtures.breaks(Actors.FIRE, world, 3);
        assertEquals(List.of(0, 1, 2, 3), shown(pager.page(console, 1)).events().stream()
                .map(StoredEvent::x).toList(), "page one stays pinned; new events come last");
        assertEquals(List.of(28, 29, 0, 1), shown(pager.page(console, 8)).events().stream()
                .map(StoredEvent::x).toList());
    }

    @Test
    public void aLongJumpWalksInBatches() throws Exception {
        boot();
        // Pages of one row: the walk from page 2 to 1,100 crosses one batch of LookupPager.WALK_ROWS.
        LookupFixtures.breaks(Actors.NATURE, world, 1_200);
        TestPlugins.flush();
        shown(pager.open(console, EVERYWHERE, 1));

        PageView page = shown(pager.page(console, 1_100));

        assertEquals(List.of(100), page.events().stream().map(StoredEvent::x).toList());
        assertEquals(1_101, TestPlugins.bean(LookupSessions.class).get(console).orElseThrow().knownPages());
    }

    @Test
    public void aLongJumpEndsBetweenBatchesOnceItsPageCannotExistOrAnotherLookupWasOpened() throws Exception {
        boot();
        LookupFixtures.breaks(Actors.NATURE, world, 1_200);
        TestPlugins.flush();
        LookupSessions sessions = TestPlugins.bean(LookupSessions.class);
        shown(pager.open(console, EVERYWHERE, 1));
        sessions.update(console, EVERYWHERE, session -> session.withTotal(new LookupTotal.AtLeast(2)));

        // The exact count lands while the first batch is read.
        CompletableFuture<PageResult> beyond = whileReading(() -> pager.page(console, 5_000),
                () -> sessions.update(console, EVERYWHERE,
                        session -> session.withTotal(new LookupTotal.Exact(1_200))));
        assertEquals(new PageResult.OutOfRange(1_200), beyond.get(20, TimeUnit.SECONDS));
        assertEquals(2 + LookupPager.WALK_ROWS, sessions.get(console).orElseThrow().knownPages(),
                "the rows after the first batch were not read");

        shown(pager.open(console, EVERYWHERE, 1));
        LookupQuery other = LookupQuery.at(new Area.Everywhere());
        LookupSession newer = new LookupSession(other, 1, new LookupTotal.Unknown(), List.of(new LookupCursor(0)));
        CompletableFuture<PageResult> replaced = whileReading(() -> pager.page(console, 1_100),
                () -> sessions.put(console, newer));
        assertEquals(new PageResult.Superseded(), replaced.get(20, TimeUnit.SECONDS));
        assertEquals(newer, sessions.get(console).orElseThrow());
        for (int page : List.of(2, 1_201)) {
            // The only read ends the walk: at the page asked for, and past the last one.
            shown(pager.open(console, EVERYWHERE, 1));
            sessions.update(console, EVERYWHERE, session -> new LookupSession(EVERYWHERE, 1, new LookupTotal.Unknown(),
                    page == 2 ? session.starts() : Collections.nCopies(1_200, new LookupCursor(1))));
            replaced = whileReading(() -> pager.page(console, page), () -> sessions.put(console, newer));
            assertEquals(new PageResult.Superseded(), replaced.get(20, TimeUnit.SECONDS), "page " + page);
        }

        shown(pager.open(console, EVERYWHERE, 1));
        CompletableFuture<PageResult> forgotten = whileReading(() -> pager.page(console, 1_100),
                () -> sessions.clear(console));
        assertEquals(100, shown(forgotten).events().getFirst().x(), "a session that ran out replaces nothing");
    }

    /** Starts a page walk whose first read waits until {@code meanwhile} is done. */
    private static @NotNull CompletableFuture<PageResult> whileReading(
            @NotNull Supplier<CompletableFuture<PageResult>> walk, @NotNull Runnable meanwhile) {
        ThreadPoolExecutor query = (ThreadPoolExecutor) TestPlugins.bean(HawkeyeExecutors.class).query();
        CountDownLatch resume = new CountDownLatch(1);
        try {
            for (int i = 0; i < query.getMaximumPoolSize(); i++) {
                query.execute(() -> awaitLatch(resume));
            }
            CompletableFuture<PageResult> page = walk.get();
            meanwhile.run();
            return page;
        } finally {
            resume.countDown();
        }
    }

    @Test
    public void anItemSearchCountsFewerSegmentsWhenALookupOpens() throws Exception {
        boot();
        EventRecorder recorder = TestPlugins.bean(EventRecorder.class);
        Payload payload = new Payload.Item(ItemDetailsTest.item("minecraft:diamond_sword",
                ItemDetailsTest.compound("minecraft:custom_name", ItemDetailsTest.str("Excalibur"))));
        for (int x = 0; x < 100; x++) {
            recorder.record(Action.CONTAINER_DEPOSIT, Actors.NATURE, world, x, 64, 0, "minecraft:diamond_sword", null,
                    1, payload);
        }
        archiveRecorded(100);
        LookupQuery query = new LookupQuery(EVERYWHERE.servers(), EVERYWHERE.area(), EVERYWHERE.time(), Set.of(),
                Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY, new ItemSearch(Set.of("calibur"), Set.of()));

        PageView first = shown(pager.open(console, query, 4));

        assertEquals(new LookupTotal.AtLeast(5L * LookupPager.ITEM_COUNT_SEGMENTS), first.total());
        assertEquals(List.of(99, 98, 97, 96), first.events().stream().map(StoredEvent::x).toList());
        assertEquals(new LookupOutcome.Count(100, true, List.of()),
                TestPlugins.bean(LookupService.class).count(query).get(20, TimeUnit.SECONDS), "#count stays exact");
    }

    @Test
    public void aLowerBoundOnPageOneIsCountedExactlyInTheBackgroundForTheNextPages() throws Exception {
        // One slot: a count that never gave its slot back would leave another player's lookup below without one.
        boot("lookup:\n  background-counts: 1\n");
        archiveInSegmentsOfFive(100);

        PageView first = shown(pager.open(console, EVERYWHERE, 4));
        assertEquals(new LookupTotal.AtLeast(5L * LookupPager.COUNT_SEGMENTS), first.total());
        assertTrue(first.counting(), "page 1 says the exact count is on its way");
        LookupSessions sessions = TestPlugins.bean(LookupSessions.class);
        awaitExactTotal(sessions, console);

        PageView second = shown(pager.page(console, 2));
        assertEquals(new LookupTotal.Exact(100), second.total(), "page 2 names the page count");
        assertEquals(OptionalInt.of(25), second.pages());

        // A count runs after page 1 was read and may take in newer events; the pages end where the rows do.
        sessions.update(console, EVERYWHERE, session -> session.withTotal(new LookupTotal.Exact(120)));
        PageView last = shown(pager.page(console, 25));
        assertFalse(last.hasMore());
        assertEquals(new LookupTotal.Exact(100), last.total());
        assertEquals(new PageResult.OutOfRange(25), pager.page(console, 26).get(20, TimeUnit.SECONDS));

        PlayerMock alex = server.addPlayer("Alex");
        assertInstanceOf(LookupTotal.AtLeast.class, shown(pager.open(alex, EVERYWHERE, 4)).total());
        awaitExactTotal(sessions, alex);
        // Alex's join is recorded too, so the count is past 100.
        assertInstanceOf(LookupTotal.Exact.class, shown(pager.page(alex, 2)).total());

        // Two lookups by one sender at once: the first pauses after its page 1, the second opens meanwhile. The one
        // whose page 1 comes last is the session, and its count, not one cancelled by the other, gives its total.
        LookupQuery paused = LookupQuery.at(new Area.Everywhere());
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        pager.beforeInstall(query -> {
            if (query == paused) {
                reached.countDown();
                awaitLatch(resume);
            }
        });
        CompletableFuture<PageResult> pausedPage = pager.open(console, paused, 4);
        assertTrue(reached.await(20, TimeUnit.SECONDS), "the first lookup reached its page 1");
        assertTrue(shown(pager.open(console, EVERYWHERE, 4)).counting());
        resume.countDown();
        shown(pausedPage);
        awaitExactTotal(sessions, console);
        assertSame(paused, sessions.get(console).orElseThrow().query());
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertTrue(latch.await(20, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    public void aLookupOverManySegmentsShowsALowerBoundAndPagingPastItWalksOnUntilTheRowsEnd() throws Exception {
        // Without background counts, the lower bound stays until the walk reaches the end.
        boot("lookup:\n  background-counts: 0\n");
        archiveInSegmentsOfFive(100);

        PageView first = shown(pager.open(console, EVERYWHERE, 4));

        assertEquals(new LookupTotal.AtLeast(5L * LookupPager.COUNT_SEGMENTS), first.total());
        assertFalse(first.counting(), "no count runs, so the + stays until the last page");
        assertTrue(first.pages().isEmpty(), "a lower bound is no page count");
        assertEquals(List.of(99, 98, 97, 96), first.events().stream().map(StoredEvent::x).toList());
        assertTrue(first.hasMore());
        LookupOutcome exact = TestPlugins.bean(LookupService.class).count(EVERYWHERE).get(20, TimeUnit.SECONDS);
        assertEquals(new LookupOutcome.Count(100, true, List.of()), exact, "#count stays exact");

        PageView beyond = shown(pager.page(console, 22));
        assertEquals(List.of(15, 14, 13, 12), beyond.events().stream().map(StoredEvent::x).toList());
        assertTrue(beyond.hasMore());
        assertInstanceOf(LookupTotal.AtLeast.class, beyond.total());
        assertFalse(beyond.counting(), "a walked page with no count running keeps the at-least note");

        assertEquals(new PageResult.OutOfRange(25), pager.page(console, 40).get(20, TimeUnit.SECONDS),
                "walking beyond the end of a lower bound");
        shown(pager.open(console, EVERYWHERE, 4));
        // Four rows a page: as an int, the rows before this page are none.
        assertEquals(new PageResult.OutOfRange(25), pager.page(console, (1 << 30) + 2).get(20, TimeUnit.SECONDS));
        assertEquals(OptionalInt.of(25), TestPlugins.bean(LookupSessions.class).get(console).orElseThrow().pages());

        PageView last = shown(pager.page(console, 25));
        assertEquals(List.of(3, 2, 1, 0), last.events().stream().map(StoredEvent::x).toList());
        assertFalse(last.hasMore());
        assertEquals(new LookupTotal.Exact(100), last.total(), "the rows ended: the total is exact");
        assertEquals(OptionalInt.of(25), last.pages());
        assertEquals(new PageResult.OutOfRange(25), pager.page(console, 26).get(20, TimeUnit.SECONDS));
    }

    @Test
    public void aLowerBoundIsNeverBelowWhatPageOneShows() {
        List<StoredEvent> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ten.add(new StoredEvent(EventIds.compose(EventIds.EPOCH_MILLIS + 1_000_000L - i, 1, 0), "server", "world",
                    BlockPositions.pack(i, 64, 0), Actors.NATURE, Action.BLOCK_BREAK, "minecraft:stone",
                    "minecraft:air", 0, false, null));
        }
        LookupOutcome.Page more = new LookupOutcome.Page(ten, true, List.of());
        assertEquals(new LookupTotal.AtLeast(11), LookupPager.firstTotal(new LookupTotal.AtLeast(7), more));
        assertEquals(new LookupTotal.AtLeast(500), LookupPager.firstTotal(new LookupTotal.AtLeast(500), more));
        assertEquals(new LookupTotal.Exact(10), LookupPager.firstTotal(new LookupTotal.AtLeast(7),
                new LookupOutcome.Page(ten, false, List.of())));
        assertEquals(new LookupTotal.Exact(10), LookupPager.firstTotal(new LookupTotal.Exact(12),
                new LookupOutcome.Page(ten, false, List.of())), "a count that took in newer events");
        assertEquals(new LookupTotal.Exact(12), LookupPager.firstTotal(new LookupTotal.Exact(12),
                new LookupOutcome.Page(ten, false, List.of(new LookupWarning("east", "down")))), "a shard was missing");
        assertEquals(new LookupTotal.Unknown(), LookupPager.firstTotal(new LookupTotal.Unknown(), more));
    }

    /** Waits until a sender's session has an exact total, as a background count gives it. */
    private static void awaitExactTotal(LookupSessions sessions, CommandSender sender) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!(sessions.get(sender).orElseThrow().total() instanceof LookupTotal.Exact)) {
            assertTrue(System.nanoTime() < deadline, "the background count never gave an exact total");
            Thread.sleep(5);
        }
    }

    /** Records {@code count} breaks and packs them all into archive segments of five events. */
    private void archiveInSegmentsOfFive(int count) throws Exception {
        LookupFixtures.breaks(Actors.NATURE, world, count);
        archiveRecorded(count);
    }

    /** Packs the events recorded so far in segments of five. */
    private void archiveRecorded(int count) throws Exception {
        TestPlugins.flush();
        Shard home = TestPlugins.awaitStorage().home();
        Archive archive = TestPlugins.bean(Archive.class);
        int packed = 0;
        int pass;
        while ((pass = archive.compact(home, new ArchiveSettings().withPacking(5, 60, 1), Long.MAX_VALUE / 4)) > 0) {
            packed += pass;
        }
        assertEquals(count, packed);
        assertEquals(count / 5, archive.totals(home).segments());
    }

    private static PageView shown(CompletableFuture<PageResult> result) throws Exception {
        return assertInstanceOf(PageResult.Shown.class, result.get(20, TimeUnit.SECONDS)).view();
    }
}
