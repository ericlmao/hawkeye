package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.entity.event.PendingEvent;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import org.jetbrains.annotations.NotNull;

/**
 * A statement the database has not answered. It may still succeed, so what it stores is noted when the answer comes,
 * once, and nothing of it is written a second time.
 *
 * @param answer   its answer, once there is one
 * @param accept   deals with the answer; {@code false} when the statement failed
 * @param stored   what to do once it has succeeded
 * @param inMemory the events it writes, while they are in no file and still wait in the {@link EventIntake}
 */
record Unanswered(@NotNull CompletableFuture<?> answer, @NotNull BooleanSupplier accept, @NotNull Runnable stored,
        @NotNull List<PendingEvent> inMemory) {

    /**
     * A statement that stores nothing that waits anywhere.
     *
     * @param answer its answer, once there is one
     * @param accept deals with the answer; {@code false} when the statement failed
     */
    Unanswered(@NotNull CompletableFuture<?> answer, @NotNull BooleanSupplier accept) {
        this(answer, accept, () -> {
        }, List.of());
    }

    /**
     * The same statement, which writes events that wait in the {@link EventIntake}.
     *
     * @param events the events
     * @param then   what to do once they are stored
     * @return the statement
     */
    @NotNull Unanswered of(@NotNull List<PendingEvent> events, @NotNull Runnable then) {
        return new Unanswered(answer, accept, then, events);
    }

    /**
     * The same statement, which writes events that are in a spool file.
     *
     * @param then what to do once they are stored
     * @return the statement
     */
    @NotNull Unanswered inFile(@NotNull Runnable then) {
        return new Unanswered(answer, accept, then, List.of());
    }
}
