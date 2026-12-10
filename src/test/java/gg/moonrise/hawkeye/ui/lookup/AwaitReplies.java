package gg.moonrise.hawkeye.ui.lookup;

import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.moss.paper.MossPaper;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/**
 * Waits for replies that arrive asynchronously: lookups run on the query pool and reply through a
 * scheduled task on the sender's thread, so the test ticks the mocked scheduler until they arrive.
 * {@link #settled} checks that nothing arrives without a fixed wait: it ticks and waits for the query pool until
 * a whole round starts no work and delivers nothing.
 */
public final class AwaitReplies {

    private static final long TIMEOUT_SECONDS = 20;

    /** Ticks per {@link #settled} round: a game second, longer than any reply's scheduling delay. */
    private static final int SETTLE_TICKS = 20;

    /** How often {@link #settled} looks at the query pool while it works. */
    private static final long POLL_NANOS = TimeUnit.MICROSECONDS.toNanos(200);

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
     * Ticks until a player received at least {@code count} messages, keeping their components.
     *
     * @param server the mocked server
     * @param player the player
     * @param count  how many messages to wait for
     * @return the messages
     */
    public static @NotNull List<Component> components(@NotNull ServerMock server, @NotNull PlayerMock player,
            int count) {
        List<Component> received = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (received.size() < count) {
            server.getScheduler().performOneTick();
            Component message;
            while ((message = player.nextComponentMessage()) != null) {
                received.add(message);
            }
            if (System.nanoTime() > deadline) {
                throw new AssertionError("no reply within " + TIMEOUT_SECONDS + " s; received " + received);
            }
            pause();
        }
        return received;
    }

    /**
     * Ticks for a while and returns whatever arrived (for checks that nothing does).
     *
     * @param server the mocked server
     * @param sender the sender
     * @param millis how long to wait
     * @return the plain text of each message
     */
    public static @NotNull List<String> during(@NotNull ServerMock server, @NotNull CommandSender sender, long millis) {
        List<String> received = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (System.nanoTime() < deadline) {
            server.getScheduler().performOneTick();
            received.addAll(TestPlugins.drain(sender));
            pause();
        }
        return received;
    }

    /**
     * Ticks and waits until the plugin is quiet, and returns whatever arrived (for checks that nothing does).
     * Each round runs {@value #SETTLE_TICKS} ticks, then waits until the plugin's query pool (lookups, error
     * report counts, rollbacks, purges) has finished every task it was given; it stops after the first round in
     * which the pool ran no task and the sender received nothing. A reply that work on the query pool schedules
     * on the sender's thread is therefore always seen, however slow the machine, and a quiet plugin returns after
     * a round or two instead of a fixed wait.
     *
     * @param server the mocked server
     * @param sender the sender
     * @return the plain text of each message
     */
    public static @NotNull List<String> settled(@NotNull ServerMock server, @NotNull CommandSender sender) {
        Optional<ThreadPoolExecutor> pool = queryPool();
        List<String> received = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (true) {
            // A task given before this call may finish during the round and schedule a reply for a later tick, so
            // a round is quiet only when the pool ran nothing at all, not merely when it was given nothing new.
            long ranBefore = pool.map(ThreadPoolExecutor::getCompletedTaskCount).orElse(0L);
            server.getScheduler().performTicks(SETTLE_TICKS);
            pool.ifPresent(executor -> awaitIdle(executor, deadline));
            List<String> arrived = TestPlugins.drain(sender);
            received.addAll(arrived);
            if (arrived.isEmpty() && pool.map(ThreadPoolExecutor::getCompletedTaskCount).orElse(0L) == ranBefore) {
                return received;
            }
            if (System.nanoTime() > deadline) {
                throw new AssertionError("still busy after " + TIMEOUT_SECONDS + " s; received " + received);
            }
        }
    }

    /** The running plugin's query pool, when a plugin is loaded. */
    private static @NotNull Optional<ThreadPoolExecutor> queryPool() {
        if (MossPaper.CONTEXT == null || !MossPaper.CONTEXT.isActive()) {
            return Optional.empty();
        }
        ExecutorService query = TestPlugins.bean(HawkeyeExecutors.class).query();
        if (!(query instanceof ThreadPoolExecutor pool)) {
            throw new IllegalStateException("the query pool is no longer a ThreadPoolExecutor: " + query);
        }
        return Optional.of(pool);
    }

    /** Waits until every task the pool was given has completed. */
    private static void awaitIdle(@NotNull ThreadPoolExecutor pool, long deadline) {
        while (pool.getCompletedTaskCount() < pool.getTaskCount()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("the query pool is still busy after " + TIMEOUT_SECONDS + " s");
            }
            LockSupport.parkNanos(POLL_NANOS);
        }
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
