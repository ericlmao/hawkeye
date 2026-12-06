package gg.moonrise.hawkeye.core.repository.event;

import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * The rows one archiving pass read ({@link EventRepository#oldestForArchive}).
 *
 * @param rows   the rows, oldest first
 * @param capped {@code true} when the rows' payload bytes reached the budget (the read stopped before the row
 *               that would have gone past it, or the budget is met exactly): a full segment's worth, however
 *               few rows
 */
public record ArchiveRows(@NotNull List<EventRow> rows, boolean capped) {
}
