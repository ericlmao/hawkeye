package gg.moonrise.hawkeye.support;

import gg.moonrise.hawkeye.config.env.Environment;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jetbrains.annotations.NotNull;

/**
 * A reload that takes as long as the test wants, as on a slow disk. Validating {@link #CONFIG} looks a variable up,
 * after the files were read and before their values are published: {@link #hold} makes the next lookup wait.
 */
public final class HeldEnvironment implements Environment, AutoCloseable {

    /** A valid {@code config.yml} whose validation looks up a variable; keys can be appended. */
    public static final String CONFIG = """
            storage:
              type: POSTGRESQL
              host: db
              username: user
              password: "${HELD}"
            """;

    private static final long LIMIT_SECONDS = 20;

    private final AtomicReference<CountDownLatch> armed = new AtomicReference<>();
    private volatile CountDownLatch held = new CountDownLatch(1);
    private volatile CountDownLatch released = new CountDownLatch(1);
    private volatile boolean gaveUp;

    /** Holds up the next lookup, not those after it. */
    public void hold() {
        held = new CountDownLatch(1);
        released = new CountDownLatch(1);
        armed.set(released);
    }

    /** Waits until a reload is held up. */
    public void awaitHeld() {
        if (!await(held)) {
            throw new AssertionError("no reload began within " + LIMIT_SECONDS + " s");
        }
    }

    /** Lets the reload go on. Fails when it did already: something waited for it, or interrupted it. */
    public void release() {
        released.countDown();
        if (gaveUp) {
            throw new AssertionError("the test had to wait for the reload that was held up, or it was interrupted");
        }
    }

    /** Lets the reload go on whatever became of the test, so that its thread can end. */
    @Override
    public void close() {
        released.countDown();
    }

    @Override
    public @NotNull Optional<String> variable(@NotNull String name) {
        CountDownLatch gate = armed.getAndSet(null);
        if (gate != null) {
            held.countDown();
            if (!await(gate)) {
                gaveUp = true;
            }
        }
        return Optional.of("value");
    }

    private static boolean await(@NotNull CountDownLatch latch) {
        try {
            return latch.await(LIMIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
