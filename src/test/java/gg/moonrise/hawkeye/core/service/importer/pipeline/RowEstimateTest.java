package gg.moonrise.hawkeye.core.service.importer.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.entity.importer.source.SourceCursor;
import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

public class RowEstimateTest {

    private static final List<SourceTable> TABLES = List.of(SourceTable.BLOCK, SourceTable.CHAT);

    private final AtomicBoolean failing = new AtomicBoolean();
    private final AtomicLong perTable = new AtomicLong(5);
    private final RowEstimate estimate = new RowEstimate((table, after) -> {
        if (failing.get()) {
            throw new SQLTimeoutException("the count timed out");
        }
        return perTable.get();
    }, "clickhouse default@ch:8123/default", 0);

    @Test
    public void aFailureKeepsThePreviousEstimateAndATableFailingHalfwayCountsNothing() {
        failing.set(true);
        assertEquals(0, estimate.refresh(TABLES, table -> SourceCursor.START, 0, 0), "nothing before the first count");
        assertEquals(0, estimate.left(0));

        failing.set(false);
        assertEquals(10, estimate.refresh(TABLES, table -> SourceCursor.START, 0, 0));
        failing.set(true);
        perTable.set(1);
        assertEquals(10, estimate.refresh(TABLES, table -> SourceCursor.START, 0, 0));
        assertEquals(10, estimate.refresh(TABLES, table -> SourceCursor.START, 0, 0),
                "every failure, not only the first");
        failing.set(false);
        assertEquals(2, estimate.refresh(TABLES, table -> SourceCursor.START, 0, 0));
        assertEquals(2, estimate.left(0));

        RowEstimate partial = new RowEstimate((table, after) -> {
            if (table == SourceTable.CHAT) {
                throw new SQLException("chat cannot be counted");
            }
            return 7;
        }, "test", 0);
        assertEquals(0, partial.refresh(TABLES, table -> SourceCursor.START, 0, 0), "not the other tables alone");
    }

    /**
     * A count on ClickHouse reads every row that is left and can run into its timeout. Counted for each progress
     * report, or tried again at once after a failure, it would take the import more time than reading.
     */
    @Test
    public void betweenTwoCountsTheRowsReadAreTakenOffAndAFailureWaitsAsLong() {
        AtomicInteger counts = new AtomicInteger();
        RowEstimate slow = new RowEstimate((table, after) -> {
            if (counts.incrementAndGet() > 3) {
                throw new SQLTimeoutException("the count timed out");
            }
            return 500;
        }, "test", 600);
        assertEquals(1_000, slow.refresh(TABLES, table -> SourceCursor.START, 0, 5_000));

        assertEquals(900, slow.refresh(TABLES, table -> SourceCursor.START, 100, 5_599));
        assertEquals(0, slow.left(1_001), "rows were added since");
        assertEquals(2, counts.get(), "one count of each table");

        assertEquals(700, slow.refresh(TABLES, table -> SourceCursor.START, 300, 5_600));
        assertEquals(600, slow.refresh(TABLES, table -> SourceCursor.START, 400, 6_199));
        assertEquals(4, counts.get(), "the second table failed, and nothing was counted since");
        slow.count(TABLES, table -> SourceCursor.START, 400, 6_199);
        assertEquals(5, counts.get(), "what is left for the next run is counted whenever it is asked for");
    }
}
