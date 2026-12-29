package gg.moonrise.hawkeye.core.repository.event;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.sql.StatementSizes;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.LongStream;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

public class EventRepositoryTest {

    @TempDir
    private Path folder;

    private Dialect dialect;

    /**
     * What fits one statement is stored without a transaction around it on MySQL and MariaDB. A batch that is said to
     * fit and does not would be stored in part when its second statement fails.
     */
    @ParameterizedTest
    @EnumSource(Dialect.class)
    public void aBatchFitsOneStatementUpToItsRowsAndPayloadBytes(@NotNull Dialect dialect) {
        this.dialect = dialect;
        int most = dialect == Dialect.MYSQL ? EventRepository.MYSQL_STATEMENT_BYTES : EventRepository.STATEMENT_BYTES;
        int rows = EventRepository.ROWS_PER_STATEMENT;
        assertEquals(List.of(true, true, false), List.of(fits(new int[1]), fits(new int[rows]),
                fits(new int[rows + 1])));
        assertEquals(List.of(true, false, false), List.of(fits(most - 5, 5, 0), fits(most - 5, 5, 1), fits(5, most)));
        // A single row has to go whatever it has.
        assertEquals(List.of(true, false), List.of(fits(most + 1), fits(most + 1, 0)));
    }

    private boolean fits(@NotNull int... payloads) {
        List<EventRow> rows = new ArrayList<>(Collections.nCopies(payloads.length, null));
        for (int i = 0; i < payloads.length; i++) {
            rows.set(i, new EventRow(i + 1, 1, 0, 1, 1, 1, 0, 0, 0, new byte[payloads[i]]));
        }
        return EventRepository.fitsOneStatement(dialect, rows);
    }

    /**
     * A migration writes thousands of payloads in one transaction. Statement by statement that takes a server engine
     * seconds, and in one statement more than it accepts. An event packed or purged meanwhile must not come back.
     */
    @Test
    public void payloadsAreReplacedManyToAStatementAndOnlyThoseGiven() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            Sql sql = harness.database().sql();
            EventRepository repository = new EventRepository();
            List<EventRow> rows = LongStream.rangeClosed(1, 1_300).mapToObj(id -> new EventRow(id, 1, 0, 1, 1, 1, 0, 0,
                    0, id % 2 == 0 ? new byte[] {1} : null)).toList();
            Map<Long, byte[]> payloads = new HashMap<>();
            for (long id = 1; id <= 1_201; id++) {
                payloads.put(id, new byte[] {(byte) id, 0, (byte) (id >> 8)});
            }
            for (long id = 1_202; id <= 1_203; id++) {
                payloads.put(id, new byte[EventRepository.STATEMENT_BYTES / 2]);
            }
            payloads.put(5_000L, new byte[] {1});
            List<Long> statements = new ArrayList<>();

            int updated = harness.database().transaction(connection -> {
                repository.insert(connection, sql, rows);
                return repository.setData(StatementSizes.measured(connection, statements), sql, payloads);
            });

            assertEquals(1_203, updated, "an event that is gone does not count");
            assertEquals(14, statements.size(), "twelve full ones, one up to its bytes, and the rest");
            assertTrue(statements.stream().allMatch(bytes -> bytes <= EventRepository.STATEMENT_BYTES),
                    statements::toString);
            List<EventRow> stored = harness.database().read(connection -> repository.find(connection, sql,
                    EventFilter.everything(0, Long.MAX_VALUE), 0, 2_000, false));
            assertEquals(1_300, stored.size());
            // Of an event that was purged since it was listed, nobody can say that it had no payload.
            assertEquals(Set.of(1_205L, 1_207L), harness.database().read(connection -> repository.withoutPayload(
                    connection, sql, LongStream.concat(LongStream.rangeClosed(1, 1_208), LongStream.of(9_000))
                            .boxed().toList())));
            for (int i = 0; i < 1_300; i++) {
                EventRow row = rows.get(i);
                assertArrayEquals(payloads.getOrDefault(row.id(), row.data()), stored.get(i).data(),
                        "event " + row.id());
                assertEquals(row.withData(null), stored.get(i).withData(null));
            }
        }
    }
}
