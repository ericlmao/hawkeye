package gg.moonrise.hawkeye.core.repository.index;

import java.util.List;
import java.util.function.ToIntFunction;
import org.jetbrains.annotations.NotNull;

/** How many rows of an index table one multi-row upsert takes. */
final class UpsertBatches {

    /**
     * Body bytes per upsert, unless one row alone has more: a statement is one packet for MySQL and MariaDB (whose
     * {@code max_allowed_packet} is 4 MiB at the least common default), with every byte written as up to two.
     */
    static final int BYTES = 1024 * 1024;

    private UpsertBatches() {
    }

    /**
     * Where the upsert that starts at a row ends: after a number of rows or {@link #BYTES} of bodies, and never before
     * one row.
     *
     * @param rows  the rows to write
     * @param from  the first row of the upsert
     * @param most  the most rows
     * @param bytes the size of a row's body
     * @param <R>   the kind of row
     * @return the index after its last row
     */
    static <R> int end(@NotNull List<R> rows, int from, int most, @NotNull ToIntFunction<R> bytes) {
        int to = from + 1;
        long sum = bytes.applyAsInt(rows.get(from));
        while (to < rows.size() && to - from < most && sum + bytes.applyAsInt(rows.get(to)) <= BYTES) {
            sum += bytes.applyAsInt(rows.get(to++));
        }
        return to;
    }
}
