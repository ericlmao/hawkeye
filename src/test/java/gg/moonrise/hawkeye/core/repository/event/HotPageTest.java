package gg.moonrise.hawkeye.core.repository.event;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A search looks at every payload of a page, and the page may hold far more of them than fit into memory. */
public class HotPageTest {

    private static final int ROWS = 240;
    private static final EventFilter ALL = new EventFilter(0, Long.MAX_VALUE, Set.of(), List.of(),
            EventFilter.Bounds.NONE, Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY);
    private static final EventFilter ACTIVE = new EventFilter(0, Long.MAX_VALUE, Set.of(), List.of(),
            EventFilter.Bounds.NONE, Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ACTIVE);

    @TempDir
    private Path folder;

    @Test
    public void aPageOfLargePayloadsIsReadAFewMegabytesAtATime() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            EventRepository repository = new EventRepository();
            Sql sql = harness.database().sql();
            Random random = new Random(3);
            List<EventRow> rows = new ArrayList<>();
            for (int i = 0; i < ROWS; i++) {
                // 18 MB in all: most rows large, some small and some without a payload.
                byte[] data = i % 12 == 0 ? null : new byte[i % 12 == 1 ? 100 : 90_000];
                if (data != null) {
                    random.nextBytes(data);
                }
                rows.add(new EventRow(i + 1, 1, i, 1, 1, 1, 0, 0, 0, data));
            }
            harness.database().read(connection -> repository.insert(connection, sql, rows));

            harness.database().read(connection -> {
                BoundSql statement = EventSql.selectPage(sql.tables(), HotPage.Columns.ALL, ALL, 0, 1_000, false);
                assertTrue(payloadBytes(connection.prepareStatement(statement.sql()), statement) <= HotPage.BYTES);

                // The archiver takes row 200 and a rollback flags the other large ones while the search is at the first
                // of them, long before it reads on that far.
                List<EventRow> read = new ArrayList<>();
                HotPage page = repository.scan(connection, sql, HotPage.Columns.ALL, ACTIVE, 0, 1_000, false, row -> {
                    if (read.size() == 2) {
                        change(harness, 200);
                    }
                    return read.add(row);
                });
                assertTrue(read.stream().noneMatch(EventRow::rolledBack), "the rows are those the filter chose");
                assertEquals(new HotPage(ROWS, ROWS - 1, ROWS, false), page, "where the next page goes on");
                List<EventRow> expected = rows.stream().filter(row -> row.id() != 200).toList();
                assertEquals(expected.stream().map(EventRow::id).toList(), read.stream().map(EventRow::id).toList());
                for (int i = 0; i < expected.size(); i++) {
                    assertArrayEquals(expected.get(i).data(), read.get(i).data(), "row " + expected.get(i).id());
                }

                List<Long> newest = new ArrayList<>();
                repository.scan(connection, sql, HotPage.Columns.ALL, ALL, 0, 1_000, true, row -> {
                    newest.add(row.id());
                    return newest.size() < 3;
                });
                assertEquals(List.of(240L, 239L, 238L), newest, "it ends where the search has enough");
                return null;
            });
        }
    }

    /** Without a payload in its row an event has none, or one that is read later: only its length tells which. */
    @Test
    public void everyKindOfPageHandsOnTheSamePayloads() throws SQLException {
        int limit = 1_000;
        int share = (int) HotPage.share(limit);
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            EventRepository repository = new EventRepository();
            Sql sql = harness.database().sql();
            Random random = new Random(5);
            List<EventRow> rows = new ArrayList<>();
            for (int length : new int[] {-1, share + 1, 1, -1, share, 3 * share, -1}) {
                byte[] data = length < 0 ? null : new byte[length];
                if (data != null) {
                    random.nextBytes(data);
                }
                rows.add(new EventRow(rows.size() + 1, 1, 70 + rows.size(), 1, 1, 1, 0, 0, 0, data));
            }
            harness.database().read(connection -> repository.insert(connection, sql, rows));
            for (HotPage.Columns columns : HotPage.Columns.values()) {
                List<EventRow> read = new ArrayList<>();
                harness.database().read(connection -> repository.scan(connection, sql, columns, ALL, 0, limit, false,
                        read::add));
                assertEquals(rows.stream().map(EventRow::id).toList(), read.stream().map(EventRow::id).toList(),
                        columns.name());
                for (int i = 0; i < rows.size(); i++) {
                    assertArrayEquals(rows.get(i).data(), read.get(i).data(), columns + ", row " + (i + 1));
                    assertEquals(columns == HotPage.Columns.UNPLACED_PAYLOAD ? 0 : rows.get(i).position(),
                            read.get(i).position(), columns + ", row " + (i + 1));
                }
            }
        }
    }

    private static long payloadBytes(PreparedStatement statement, BoundSql query) throws SQLException {
        try (statement) {
            query.bind(statement);
            long bytes = 0;
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    byte[] data = rows.getBytes(10);
                    bytes += data == null ? 0 : data.length;
                }
            }
            return bytes;
        }
    }

    private static void change(SqliteHarness harness, long gone) {
        try {
            harness.database().read(connection -> {
                EventRepository repository = new EventRepository();
                Sql sql = harness.database().sql();
                repository.deleteIds(connection, sql, List.of(gone));
                List<Long> later = LongStream.rangeClosed(4, ROWS).boxed().toList();
                return repository.setRolledBack(connection, sql, later, true);
            });
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
