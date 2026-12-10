package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

public class EventQueueTest {

    private HawkeyeConfigProvider config;
    private EventQueue queue;

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        // The default configuration (writer.batch-size: 2000), without loading the whole plugin.
        config = new HawkeyeConfigProvider(MockBukkit.createMockPlugin("Hawkeye"), name -> Optional.empty());
        config.load();
        queue = new EventQueue(config);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void theEventThatFillsABatchWakesAWaitingWriterAtOnce() throws InterruptedException {
        Thread writer = new Thread(() -> {
            try {
                queue.awaitWork(TimeUnit.MINUTES.toMillis(1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        writer.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (writer.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertTrue(writer.isAlive(), "the writer waits while less than a batch is queued");

        int batch = config.get().writer().batchSize();
        for (int i = 0; i < batch; i++) {
            assertTrue(queue.offer(new PendingEvent(i, "world", BlockPositions.pack(i, 64, 0), Actors.NATURE,
                    Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, null)));
        }

        writer.join(TimeUnit.SECONDS.toMillis(20));
        assertFalse(writer.isAlive(), "woken by the full batch, not after its one-minute wait");
    }
}
