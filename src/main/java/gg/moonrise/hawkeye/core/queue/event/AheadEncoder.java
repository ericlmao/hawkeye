package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.entity.event.QueuedEvent;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Encodes the payloads of queued events ahead of the writer, on a few threads of its own. An item with many components
 * (a full bundle) takes longer to serialize than its event takes to store, so on a server whose hoppers move such items
 * the writer alone falls behind.
 *
 * <p>Nothing is taken from the queue: the writer still drains it in order. It finds the payloads encoded, waits for one
 * that is being encoded and encodes itself what nobody has begun, so whatever happens here costs time, never an event.
 * A short queue is left to the writer: the threads only run while it is behind, and end when they have nothing to do.
 */
@Slf4j
final class AheadEncoder {

    /** Fewer events than this the writer encodes itself: a tenth of a second at worst. */
    private static final int MIN_EVENTS = 1_000;
    /** How many events a thread takes at a time. */
    private static final int STEP = 32;
    /** How many bytes one round encodes at most, so large items (shulker boxes full of books) do not fill the memory. */
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    /** More than two only wait for each other: the server's codecs share a cache with one lock. */
    private static final int THREADS = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 2);

    private final ThreadPoolExecutor threads = new ThreadPoolExecutor(THREADS, THREADS, 30, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), HawkeyeExecutors.threads("Hawkeye-Encoder"));
    private volatile Round current = new Round(List.of());
    /** Whether a round could not be begun, so that this is logged once. Only the writer reads and sets it. */
    private boolean refused;

    AheadEncoder() {
        threads.allowCoreThreadTimeOut(true);
    }

    /**
     * Begins to encode the oldest queued events, in place of what was begun before. Never fails: where the server may
     * start no more threads, the writer encodes everything itself.
     *
     * @param queue  the queue
     * @param events how many of its entries to look at
     */
    void start(@NotNull EventQueue queue, int events) {
        if (threads.isShutdown()) {
            return;
        }
        try {
            List<QueuedEvent> waiting = queue.size() < MIN_EVENTS ? List.of() : queue.unencoded(events);
            Round round = new Round(waiting.size() < MIN_EVENTS ? List.of() : waiting);
            current = round;
            // A thread still busy with the last round has not come to its next task: that one's events are out of date.
            threads.getQueue().clear();
            if (!round.events.isEmpty()) {
                for (int i = 0; i < THREADS; i++) {
                    threads.execute(() -> encode(round));
                }
            }
        } catch (RuntimeException | Error e) {
            if (!refused) {
                refused = true;
                log.warn("Could not encode events ahead of the writer, which does it alone now and is slower", e);
            }
        }
    }

    /** Ends the threads and waits for the item each is encoding, a second at most. */
    void stop() {
        current = new Round(List.of());
        threads.getQueue().clear();
        threads.shutdown();
        try {
            if (!threads.awaitTermination(1, TimeUnit.SECONDS)) {
                log.debug("An item takes long to serialize; its thread ends after it");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void encode(@NotNull Round round) {
        while (true) {
            int from = round.next.getAndAdd(STEP);
            if (from >= round.events.size()) {
                return;
            }
            for (QueuedEvent event : round.events.subList(from, Math.min(round.events.size(), from + STEP))) {
                if (current != round || round.bytes.get() >= MAX_BYTES) {
                    return;
                }
                try {
                    round.bytes.addAndGet(event.prepare());
                } catch (RuntimeException e) {
                    // Only work done ahead. The writer meets the same failure when it takes the event and reports it.
                } catch (Error e) {
                    // Short of memory, most likely: the rest is left to the writer.
                    return;
                }
            }
        }
    }

    /** Events to encode and how far the threads have come with them. */
    private static final class Round {

        private final List<QueuedEvent> events;
        private final AtomicInteger next = new AtomicInteger();
        private final AtomicLong bytes = new AtomicLong();

        private Round(@NotNull List<QueuedEvent> events) {
            this.events = events;
        }
    }
}
