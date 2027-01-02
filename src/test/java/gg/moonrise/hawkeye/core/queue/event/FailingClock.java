package gg.moonrise.hawkeye.core.queue.event;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jetbrains.annotations.NotNull;

/**
 * The system clock for a writer of a test's own, set ahead by {@link #advance}. The first reading after
 * {@link #failNext} throws.
 */
final class FailingClock extends Clock {

    private final AtomicReference<RuntimeException> next = new AtomicReference<>();
    private final AtomicLong ahead = new AtomicLong();
    private volatile long stoppedAt;

    void advance(long millis) {
        ahead.addAndGet(millis);
    }

    /** Lets no time pass from now on but by {@link #advance}. */
    void stop() {
        stoppedAt = System.currentTimeMillis();
    }

    void failNext(@NotNull RuntimeException failure) {
        next.set(failure);
    }

    @Override
    public long millis() {
        RuntimeException failure = next.getAndSet(null);
        if (failure != null) {
            throw failure;
        }
        long now = stoppedAt == 0 ? System.currentTimeMillis() : stoppedAt;
        return now + ahead.get();
    }

    @Override
    public @NotNull Instant instant() {
        return Instant.ofEpochMilli(millis());
    }

    @Override
    public @NotNull ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public @NotNull Clock withZone(@NotNull ZoneId zone) {
        return this;
    }
}
