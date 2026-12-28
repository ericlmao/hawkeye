package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongPredicate;
import org.jetbrains.annotations.NotNull;

/**
 * Runs the writer's database work on a thread of its own, one piece at a time. A database may leave a statement
 * without an answer for as long as it likes (a table locked for a backup, a network that drops every packet). Only
 * this thread is held up then: the writer stops waiting and keeps what is captured meanwhile on disk.
 */
final class DatabaseCalls {

    /** How often the one who waits is asked whether to go on. */
    private static final long SLICE_MILLIS = 250;

    private final ExecutorService thread =
            Executors.newSingleThreadExecutor(HawkeyeExecutors.threads("Hawkeye-Database"));
    /** When the work under way began, in {@link System#nanoTime()}; 0 between two pieces. */
    private volatile long beganNanos;

    /**
     * Begins a piece of work. The one before must have ended.
     *
     * @param work what to do
     * @param <T>  the result type
     * @return its answer
     */
    <T> @NotNull CompletableFuture<T> ask(@NotNull Callable<T> work) {
        CompletableFuture<T> answer = new CompletableFuture<>();
        beganNanos = Math.max(1, System.nanoTime());
        thread.execute(() -> {
            try {
                T result = work.call();
                beganNanos = 0;
                answer.complete(result);
            } catch (Throwable e) {
                beganNanos = 0;
                answer.completeExceptionally(e);
            }
        });
        return answer;
    }

    /**
     * Waits for an answer.
     *
     * @param answer  the answer
     * @param patient whether to go on waiting, asked with the nanoseconds waited so far
     * @return {@code false} when there is none and the wait is over; the work goes on
     */
    static boolean await(@NotNull CompletableFuture<?> answer, @NotNull LongPredicate patient) {
        long began = System.nanoTime();
        while (true) {
            try {
                answer.get(SLICE_MILLIS, TimeUnit.MILLISECONDS);
                return true;
            } catch (ExecutionException e) {
                return true;
            } catch (TimeoutException e) {
                if (!patient.test(System.nanoTime() - began)) {
                    return false;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return answer.isDone();
            }
        }
    }

    /**
     * How long the database has left the work under way without an answer. May be called from any thread.
     *
     * @return the milliseconds, 0 when it was not asked anything
     */
    long unansweredMillis() {
        long began = beganNanos;
        return began == 0 ? 0 : TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began);
    }

    /** Ends the thread; work under way is interrupted. */
    void stop() {
        thread.shutdownNow();
    }
}
