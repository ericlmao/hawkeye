package gg.moonrise.hawkeye.core.service.network;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import org.junit.jupiter.api.Test;

public class IssuerQueueTest {

    /** One issuer with a lot to do, or whose work fails, keeps nobody else from their turn. */
    @Test
    public void issuersTakeTurnsAlsoAfterAFailureAndWithWorkThatAsksForMore() {
        Queue<Runnable> pool = new ArrayDeque<>();
        List<String> done = new ArrayList<>();
        IssuerQueue queue = new IssuerQueue(4, 1);
        queue.execute("Alex", () -> {
            done.add("Alex 1");
            queue.execute("Alex", () -> done.add("Alex 3"), pool::add);
            queue.execute("Steve", () -> done.add("Steve 2"), pool::add);
            throw new IllegalStateException("failed on purpose");
        }, pool::add);
        queue.execute("Alex", () -> done.add("Alex 2"), pool::add);
        queue.execute("Steve", () -> done.add("Steve 1"), pool::add);

        pool.remove().run();
        assertEquals(List.of("Alex 1", "Steve 1", "Alex 2", "Steve 2", "Alex 3"), done);
        assertEquals(0, pool.size());

        // The thread was given back, so the next work asks the pool for one.
        queue.execute("Steve", () -> done.add("Steve 3"), pool::add);
        pool.remove().run();
        assertEquals("Steve 3", done.getLast());
    }
}
