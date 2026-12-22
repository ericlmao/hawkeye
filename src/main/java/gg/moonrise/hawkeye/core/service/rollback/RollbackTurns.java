package gg.moonrise.hawkeye.core.service.rollback;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;

/**
 * Lets one operation at a time read events, change the world and flag them, in the order they were asked for.
 * Two at once would both read an event as not rolled back yet and both put its items back.
 */
final class RollbackTurns {

    private CompletableFuture<?> last = CompletableFuture.completedFuture(null);

    /**
     * Runs an operation once every earlier one is over.
     *
     * @param work    starts the operation; may complete exceptionally or throw
     * @param waiting called at once when another operation is still running
     * @param <T>     the operation's result
     * @return the operation's result
     */
    synchronized <T> @NotNull CompletableFuture<T> take(@NotNull Supplier<CompletableFuture<T>> work,
            @NotNull Runnable waiting) {
        if (!last.isDone()) {
            waiting.run();
        }
        CompletableFuture<T> result = last.thenCompose(ignored -> work.get());
        last = result.handle((value, error) -> null);
        return result;
    }
}
