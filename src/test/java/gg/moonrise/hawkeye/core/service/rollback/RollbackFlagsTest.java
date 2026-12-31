package gg.moonrise.hawkeye.core.service.rollback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.sql.StatementCancel;
import gg.moonrise.hawkeye.core.storage.archive.SpaceReclaimer;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.lang.reflect.Field;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

public class RollbackFlagsTest {

    private World world;

    @BeforeEach
    public void setUp() {
        world = MockBukkit.mock().addSimpleWorld("world");
        TestPlugins.load();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void anOperationThatEndsWhileAnEarlierWriteRunsStillStoresItsLastEvents() throws Exception {
        Shard home = TestPlugins.awaitStorage().home();
        List<Long> ids = twoEvents(home);
        RollbackFlags.Operation operation = TestPlugins.bean(RollbackFlags.class).open(home, true);
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread slow = Thread.ofPlatform().daemon().start(() -> {
            try {
                home.database().transaction(connection -> {
                    writing.countDown();
                    return await(release);
                });
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        CompletableFuture<EventIdSet> done;
        try {
            assertTrue(await(writing));
            operation.add(ids.subList(0, 1));
            // Less than the holder of the database waits.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!storingFlags()) {
                assertTrue(System.nanoTime() < deadline, "the first event's flag is being written");
                Thread.onSpinWait();
            }
            operation.add(ids.subList(1, 2));
            done = operation.finish();
        } finally {
            release.countDown();
            slow.join(TimeUnit.SECONDS.toMillis(20));
        }

        assertEquals(2, done.get(20, TimeUnit.SECONDS).size());
        assertTrue(events(home).stream().allMatch(StoredEvent::rolledBack), "flagged before the operation is over");
    }

    /** The network of a database can fail without a word: the server could then never stop. */
    @Test
    public void aStoppingServerGivesUpOnADatabaseThatDoesNotAnswerAndSaysSo() throws Exception {
        Shard home = TestPlugins.awaitStorage().home();
        List<Long> ids = twoEvents(home);
        RollbackFlags flags = TestPlugins.bean(RollbackFlags.class);
        CountDownLatch silent = new CountDownLatch(1);
        CountDownLatch answers = new CountDownLatch(1);
        Thread database = Thread.ofPlatform().daemon().start(() -> {
            try {
                home.database().exclusive(Duration.ofSeconds(20), connection -> {
                    silent.countDown();
                    return await(answers);
                });
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertTrue(await(silent));
        CompletableFuture<EventIdSet> first = started(flags.open(home, true), ids.subList(0, 1));
        CompletableFuture<EventIdSet> second = started(flags.open(home, true), ids.subList(1, 2));

        flags.close(Duration.ofMillis(300));

        assertEquals(1, answers.getCount(), "the database is still silent");
        assertTrue(first.isCompletedExceptionally() && second.isCompletedExceptionally(), "nobody is told it is done");
        answers.countDown();
        database.join(TimeUnit.SECONDS.toMillis(20));

        // What waited for the database reaches it now, and has to be done before the rest of this test.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!events(home).stream().allMatch(StoredEvent::rolledBack)) {
            assertTrue(System.nanoTime() < deadline, "the flags that waited are stored");
            Thread.sleep(5);
        }

        // The other way round, so that nothing stored above counts.
        RollbackFlags.Operation running = flags.open(home, false);
        running.add(ids);
        flags.close();
        assertTrue(events(home).stream().noneMatch(StoredEvent::rolledBack), "a database that answers has them now");
        assertEquals(2, running.finish().get(20, TimeUnit.SECONDS).size());
    }

    /** A compaction keeps every other use of the database waiting, longer than a stopping server waits for flags. */
    @Test
    public void aStoppingServerEndsACompactionBeforeItStoresTheLastFlags() throws Exception {
        Shard home = TestPlugins.awaitStorage().home();
        List<Long> ids = twoEvents(home);
        StatementCancel compaction = new StatementCancel();
        Field running = SpaceReclaimer.class.getDeclaredField("running");
        running.setAccessible(true);
        running.set(TestPlugins.bean(SpaceReclaimer.class), compaction);
        CountDownLatch exclusive = new CountDownLatch(1);
        Thread compacting = Thread.ofPlatform().daemon().start(() -> assertThrows(SQLException.class,
                () -> home.database().exclusive(Duration.ofSeconds(20), connection -> {
                    try (Statement statement = connection.createStatement()) {
                        while (true) {
                            compaction.running(statement);
                            exclusive.countDown();
                            statement.executeQuery("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n "
                                    + "WHERE i < 100000) SELECT COUNT(*) FROM n").close();
                        }
                    }
                })));
        assertTrue(await(exclusive));
        CompletableFuture<EventIdSet> flagged = started(TestPlugins.bean(RollbackFlags.class).open(home, true), ids);

        TestPlugins.bean(RollbackService.class).onDisable();

        assertEquals(2, flagged.get(20, TimeUnit.SECONDS).size());
        compacting.join(TimeUnit.SECONDS.toMillis(20));
        assertTrue(events(home).stream().allMatch(StoredEvent::rolledBack));
    }

    /** Heartbeats, job polls and settings share the maintenance thread, and any of them can wait for a database. */
    @Test
    public void flagsAreStoredWhileTheMaintenanceThreadWaits() throws Exception {
        Shard home = TestPlugins.awaitStorage().home();
        List<Long> ids = twoEvents(home);
        CountDownLatch release = new CountDownLatch(1);
        TestPlugins.bean(HawkeyeExecutors.class).maintenance().execute(() -> await(release));

        TestPlugins.bean(RollbackFlags.class).open(home, true).add(ids);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!events(home).stream().allMatch(StoredEvent::rolledBack)) {
            assertTrue(System.nanoTime() < deadline, "the flags wait for the maintenance thread");
            Thread.sleep(20);
        }
        release.countDown();
    }

    private static CompletableFuture<EventIdSet> started(RollbackFlags.Operation operation, List<Long> events) {
        operation.add(events);
        return operation.finish();
    }

    private List<Long> twoEvents(Shard home) throws Exception {
        EventRecorder recorder = TestPlugins.bean(EventRecorder.class);
        for (int x = 0; x < 2; x++) {
            recorder.record(Action.BLOCK_BREAK, Actors.NATURE, world, x, 64, 0, "minecraft:stone", "minecraft:air", 0,
                    null);
        }
        TestPlugins.flush();
        return events(home).stream().map(StoredEvent::id).toList();
    }

    private static boolean storingFlags() {
        return Thread.getAllStackTraces().values().stream().flatMap(Arrays::stream)
                .anyMatch(frame -> frame.getMethodName().equals("setRolledBack"));
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static List<StoredEvent> events(Shard home) throws Exception {
        return TestPlugins.bean(EventStore.class).find(home, LookupQuery.at(new Area.World("world")),
                new ShardScope.All(), 0, 10, false);
    }
}
