package gg.moonrise.hawkeye.ui.lookup;

import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.mockbukkit.mockbukkit.ServerMock;

/**
 * Waits for replies that arrive asynchronously: lookups run on the query pool and reply through a
 * scheduled task on the sender's thread, so the test ticks the mocked scheduler until they arrive.
 * {@link #quiet} checks that nothing arrives without a fixed wait.
 */
public final class AwaitReplies {

    private static final long TIMEOUT_SECONDS = 20;

    private AwaitReplies() {
    }

    /**
     * Ticks until the sender received at least one message, and returns everything received.
     *
     * @param server the mocked server
     * @param sender the sender
     * @return the plain text of each message
     */
    public static @NotNull List<String> reply(@NotNull ServerMock server, @NotNull CommandSender sender) {
        return until(server, sender, received -> !received.isEmpty());
    }

    /**
     * Ticks until what the sender received satisfies {@code done}.
     *
     * @param server the mocked server
     * @param sender the sender
     * @param done   when to stop
     * @return the plain text of each message
     */
    public static @NotNull List<String> until(@NotNull ServerMock server, @NotNull CommandSender sender,
            @NotNull Predicate<List<String>> done) {
        List<String> received = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (true) {
            server.getScheduler().performOneTick();
            received.addAll(TestPlugins.drain(sender));
            if (done.test(received)) {
                return received;
            }
            if (System.nanoTime() > deadline) {
                throw new AssertionError("no reply within " + TIMEOUT_SECONDS + " s; received " + received);
            }
            pause();
        }
    }

    /**
     * Asks for something and waits, without a tick, until Hawkeye's query pool is done with it: the reply waits for the
     * sender's thread then.
     *
     * @param ask what makes the pool work
     */
    public static void answered(@NotNull Runnable ask) {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) TestPlugins.bean(HawkeyeExecutors.class).query();
        long before = pool.getCompletedTaskCount();
        ask.run();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        // The pool does not count a task that a thread has taken but not begun, so one look is not enough.
        for (int idle = 0; idle < 3; pause()) {
            long completed = pool.getCompletedTaskCount();
            idle = completed > before && pool.getTaskCount() == completed ? idle + 1 : 0;
            if (System.nanoTime() > deadline) {
                throw new AssertionError("the query pool did not settle within " + TIMEOUT_SECONDS + " s");
            }
        }
    }

    /**
     * Ticks until Hawkeye's query pool stayed idle across two ticks, and returns whatever arrived meanwhile (for
     * checks that nothing does). Lookups, counts and the error-file count run on that pool and reply through a
     * task on the sender's thread, so once the pool and the ticks are quiet nothing more can arrive.
     *
     * @param server the mocked server
     * @param sender the sender
     * @return the plain text of each message
     */
    public static @NotNull List<String> quiet(@NotNull ServerMock server, @NotNull CommandSender sender) {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) TestPlugins.bean(HawkeyeExecutors.class).query();
        List<String> received = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        int idleTicks = 0;
        while (idleTicks < 2) {
            // A task completes after its callbacks ran, so an idle pool has scheduled every reply it will make.
            boolean idle = pool.getTaskCount() == pool.getCompletedTaskCount();
            server.getScheduler().performOneTick();
            received.addAll(TestPlugins.drain(sender));
            idleTicks = idle ? idleTicks + 1 : 0;
            if (System.nanoTime() > deadline) {
                throw new AssertionError("the query pool did not settle within " + TIMEOUT_SECONDS + " s");
            }
            if (!idle) {
                pause();
            }
        }
        return received;
    }

    private static void pause() {
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted", e);
        }
    }
}
