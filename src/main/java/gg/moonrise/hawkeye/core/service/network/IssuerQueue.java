package gg.moonrise.hawkeye.core.service.network;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Runs the work of one issuer in the order it was asked for, on one thread of a pool at a time, and that of different
 * issuers side by side. Work that has to wait for its issuer's earlier work takes neither a thread nor a place in the
 * pool until then.
 */
final class IssuerQueue {

    private final int most;
    /** By issuer, what waits behind the work that was given to the pool; no entry when the pool has none of theirs. */
    private final Map<String, Queue<Runnable>> waiting = new HashMap<>();
    private int count;

    /**
     * An empty queue.
     *
     * @param most how much work may wait behind other work, of all issuers together
     */
    IssuerQueue(int most) {
        this.most = most;
    }

    /**
     * Runs work once all earlier work of its issuer is over.
     *
     * @param issuer whose work it is
     * @param work   the work; it handles its own failures
     * @param pool   where it runs; never on the calling thread
     * @throws RejectedExecutionException when the pool has no room, or too much waits already
     */
    synchronized void execute(@NotNull String issuer, @NotNull Runnable work, @NotNull Executor pool) {
        Queue<Runnable> behind = waiting.get(issuer);
        if (behind == null) {
            // Under the lock, so nothing can wait behind work that the pool then refuses.
            pool.execute(() -> runAll(issuer, work));
            waiting.put(issuer, new ArrayDeque<>());
        } else if (count < most) {
            behind.add(work);
            count++;
        } else {
            throw new RejectedExecutionException(count + " wait already");
        }
    }

    private void runAll(@NotNull String issuer, @NotNull Runnable first) {
        for (Runnable work = first; work != null; work = next(issuer)) {
            work.run();
        }
    }

    private synchronized @Nullable Runnable next(@NotNull String issuer) {
        Runnable next = waiting.get(issuer).poll();
        if (next == null) {
            waiting.remove(issuer);
        } else {
            count--;
        }
        return next;
    }
}
