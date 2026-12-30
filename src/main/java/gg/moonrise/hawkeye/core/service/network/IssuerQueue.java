package gg.moonrise.hawkeye.core.service.network;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Runs the work of one issuer in the order it was asked for, one after another, and that of different issuers side by
 * side, on a few threads of a pool that others need too. Issuers who wait for a thread take turns, one piece of work
 * each. What waits takes neither a thread nor a place in the pool.
 *
 * <p>A thread goes on until nothing waits. It does not go back into the pool in between: a full pool would refuse it,
 * and one that is stopped would forget it, with work behind it that was accepted already.
 */
@Slf4j
@RequiredArgsConstructor
final class IssuerQueue {

    /** How much work may wait, of all issuers together. */
    private final int most;
    /** How many threads of the pool this takes at most. */
    private final int threads;
    /** By issuer, what waits behind their work that runs or has its turn next; no entry when they have none. */
    private final Map<String, Queue<Runnable>> waiting = new HashMap<>();
    /** The issuers with work that waits and none that runs. There are some only while every thread is taken. */
    private final Queue<String> turns = new ArrayDeque<>();
    private int count;
    private int taken;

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
        if (behind == null && taken < threads) {
            // Under the lock, so nothing can wait behind work that the pool then refuses.
            pool.execute(() -> runAll(new Turn(issuer, work)));
            taken++;
            waiting.put(issuer, new ArrayDeque<>());
            return;
        }
        if (count >= most) {
            throw new RejectedExecutionException(count + " wait already");
        }
        if (behind == null) {
            behind = new ArrayDeque<>();
            waiting.put(issuer, behind);
            turns.add(issuer);
        }
        behind.add(work);
        count++;
    }

    private void runAll(@NotNull Turn first) {
        for (Turn turn = first; turn != null; turn = next(turn.issuer())) {
            try {
                turn.work().run();
            } catch (RuntimeException | Error e) {
                // The thread has to go on, or its place would be lost for good, and what waits with it.
                log.error("Work of {} failed", turn.issuer(), e);
            }
        }
    }

    /** What a thread does after some work of an issuer, or null when nothing waits and it goes back to the pool. */
    private synchronized @Nullable Turn next(@NotNull String over) {
        if (waiting.get(over).isEmpty()) {
            waiting.remove(over);
        } else {
            turns.add(over);
        }
        String issuer = turns.poll();
        if (issuer == null) {
            taken--;
            return null;
        }
        count--;
        return new Turn(issuer, waiting.get(issuer).remove());
    }

    private record Turn(@NotNull String issuer, @NotNull Runnable work) {
    }
}
