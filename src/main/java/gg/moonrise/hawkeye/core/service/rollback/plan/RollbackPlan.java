package gg.moonrise.hawkeye.core.service.rollback.plan;

import gg.moonrise.hawkeye.core.service.rollback.RollbackMode;
import java.util.List;
import java.util.stream.Stream;
import org.jetbrains.annotations.NotNull;

/**
 * Everything a rollback or restore changes, grouped by chunk in the order the chunks are applied. Every
 * event it undoes or redoes belongs to one of the changes ({@link PlannedChange#events}).
 *
 * @param mode   the mode
 * @param chunks the chunks, nearest to the issuer first
 */
public record RollbackPlan(@NotNull RollbackMode mode, @NotNull List<ChunkPlan> chunks) {

    /**
     * Copies the chunks.
     *
     * @param mode   the mode
     * @param chunks the chunks
     */
    public RollbackPlan {
        chunks = List.copyOf(chunks);
    }

    /**
     * Whether the plan does nothing.
     *
     * @return {@code true} when no event is undone or redone
     */
    public boolean isEmpty() {
        return chunks.isEmpty();
    }

    /**
     * Every change, chunk by chunk.
     *
     * @return the changes
     */
    public @NotNull Stream<PlannedChange> changes() {
        return chunks.stream().flatMap(chunk -> chunk.changes().stream());
    }

    /**
     * Every event the plan undoes or redoes.
     *
     * @return the ids, oldest first
     */
    public @NotNull List<Long> eventIds() {
        return changes().flatMap(change -> change.events().stream()).sorted().toList();
    }

    /**
     * How many events the plan undoes or redoes.
     *
     * @return the count
     */
    public int events() {
        return changes().mapToInt(change -> change.events().size()).sum();
    }

    /**
     * Block states set.
     *
     * @return the number of {@link PlannedChange.SetBlock} changes
     */
    public int blocks() {
        return (int) changes().filter(PlannedChange.SetBlock.class::isInstance).count();
    }
}
