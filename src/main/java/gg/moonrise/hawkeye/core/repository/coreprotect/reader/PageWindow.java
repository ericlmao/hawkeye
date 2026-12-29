package gg.moonrise.hawkeye.core.repository.coreprotect.reader;

import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import java.util.EnumMap;
import java.util.Map;
import org.jetbrains.annotations.NotNull;

/**
 * How many rows a scan asks for, per table. A page ends at {@link SourceRowMapper#PAGE_BYTES} of blobs, but a server
 * engine sends what was asked for to its end, and the next page would ask for the rest of it again. So after a page
 * that ended early a table is asked for about as many rows as fitted, and for more again when they get smaller.
 */
final class PageWindow {

    private final Map<SourceTable, Integer> windows = new EnumMap<>(SourceTable.class);

    /**
     * How many rows to ask for.
     *
     * @param table the table
     * @param limit the most rows
     * @return between 1 and {@code limit}
     */
    int rows(@NotNull SourceTable table, int limit) {
        return Math.min(limit, windows.getOrDefault(table, limit));
    }

    /**
     * Learns from a page.
     *
     * @param table  the table it was read from
     * @param asked  what {@link #rows} said
     * @param passed the rows (or row ids) from the cursor to the last row of the page
     * @param bytes  the blob bytes of the page
     */
    void read(@NotNull SourceTable table, int asked, long passed, long bytes) {
        if (bytes >= SourceRowMapper.PAGE_BYTES) {
            windows.put(table, (int) Math.clamp(passed, 1, asked));
        } else if (bytes < SourceRowMapper.PAGE_BYTES / 2) {
            windows.computeIfPresent(table, (same, rows) -> Math.min(rows, Integer.MAX_VALUE / 2) * 2);
        }
    }
}
