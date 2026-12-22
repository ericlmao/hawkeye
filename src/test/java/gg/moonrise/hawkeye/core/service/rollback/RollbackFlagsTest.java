package gg.moonrise.hawkeye.core.service.rollback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.support.TestPlugins;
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
        EventRecorder recorder = TestPlugins.bean(EventRecorder.class);
        for (int x = 0; x < 2; x++) {
            recorder.record(Action.BLOCK_BREAK, Actors.NATURE, world, x, 64, 0, "minecraft:stone", "minecraft:air", 0,
                    null);
        }
        TestPlugins.flush();
        List<Long> ids = events(home).stream().map(StoredEvent::id).toList();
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
        assertTrue(await(writing));

        operation.add(ids.subList(0, 1));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!storingFlags() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        operation.add(ids.subList(1, 2));
        CompletableFuture<EventIdSet> done = operation.finish();
        release.countDown();
        slow.join(TimeUnit.SECONDS.toMillis(20));

        assertEquals(2, done.get(20, TimeUnit.SECONDS).size());
        assertTrue(events(home).stream().allMatch(StoredEvent::rolledBack), "flagged before the operation is over");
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
