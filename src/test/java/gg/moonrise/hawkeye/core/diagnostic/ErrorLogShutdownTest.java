package gg.moonrise.hawkeye.core.diagnostic;

import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.diagnostic.ProblemKind;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Closing the error log at shutdown while its writer is stuck (a hung disk) and its queue is full. */
public class ErrorLogShutdownTest {

    @TempDir
    private Path folder;

    @Test
    public void closeReturnsWithinItsWaitWhenTheWriterIsStuckAndTheQueueIsFull() throws Exception {
        CountDownLatch stuck = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ErrorLog errorLog = new ErrorLog(folder, Clock.systemUTC(), () -> new ServerSnapshot("1.21.1", "Paper",
                "Paper", "test", "21", "test", "26.4", List.of()), report -> {
                    stuck.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
        errorLog.start();
        try {
            errorLog.report(new Problem(System.currentTimeMillis(), ProblemKind.ERROR, "WARN", "test", "test",
                    "Stuck {}", "Stuck 1", null));
            assertTrue(stuck.await(10, TimeUnit.SECONDS), "the writer took the first problem");
            while (!errorLog.flush().isDone()) {
                // Queued behind the stuck writer until the queue is full; a full queue answers at once.
            }

            long start = System.nanoTime();
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> errorLog.close(Duration.ofMillis(200)),
                    "close waited for room in the queue");
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue(waited < 2_000, "close took " + waited + " ms with a wait of 200 ms");
        } finally {
            release.countDown();
        }
    }
}
