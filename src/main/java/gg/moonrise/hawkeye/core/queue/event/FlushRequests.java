package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.entity.storage.SaveResult;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Predicate;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Those who wait until the events queued so far are stored. {@link #add} may be called from any thread, everything
 * else from the writer thread only.
 */
@Slf4j
final class FlushRequests {

    private final ConcurrentLinkedQueue<Request> added = new ConcurrentLinkedQueue<>();
    /** Requests taken up but not answered yet. */
    private final List<Request> waiting = new ArrayList<>();

    /**
     * Adds someone who waits.
     *
     * @param events how many events the queue has accepted by now
     * @param tested whether every event has to be stored, those in the spool too, and a database that takes no
     *               writes is to be noticed even when there is nothing to write
     * @return the answer
     */
    @NotNull CompletableFuture<SaveResult> add(long events, boolean tested) {
        Request request = new Request(new CompletableFuture<>(), events, tested, System.nanoTime());
        added.add(request);
        return request.done();
    }

    /**
     * Takes up what was added since.
     *
     * @return whether someone among them needs to know that the database takes writes
     */
    boolean take() {
        boolean tested = false;
        for (Request request = added.poll(); request != null; request = added.poll()) {
            waiting.add(request);
            tested |= request.tested();
        }
        return tested;
    }

    /**
     * Whether nobody waits.
     *
     * @return {@code true} without a request taken up
     */
    boolean isEmpty() {
        return waiting.isEmpty();
    }

    /**
     * Whether someone needs to know that the database takes writes.
     *
     * @return {@code true} with such a request taken up
     */
    boolean tested() {
        return waiting.stream().anyMatch(Request::tested);
    }

    /**
     * Answers everyone.
     *
     * @param result the answer
     */
    void release(@NotNull SaveResult result) {
        release(result, request -> true);
    }

    /**
     * Completes requests. A caller's dependent stage runs here, on the writer thread, and may throw (an executor that
     * rejects its task); that must never stop the writer.
     *
     * @param result   the answer
     * @param answered whom to answer
     */
    void release(@NotNull SaveResult result, @NotNull Predicate<Request> answered) {
        for (Iterator<Request> requests = waiting.iterator(); requests.hasNext();) {
            Request request = requests.next();
            if (!answered.test(request)) {
                continue;
            }
            requests.remove();
            try {
                request.done().complete(result);
            } catch (RuntimeException e) {
                log.warn("A flush waiter failed on the writer thread", e);
            }
        }
    }

    /**
     * Someone who waits for the events queued so far.
     *
     * @param done       completed once they are stored, or could not be
     * @param events     how many events the queue had accepted by then
     * @param tested     see {@link #add}
     * @param askedNanos when it was asked, in {@link System#nanoTime()}
     */
    record Request(@NotNull CompletableFuture<SaveResult> done, long events, boolean tested, long askedNanos) {
    }
}
