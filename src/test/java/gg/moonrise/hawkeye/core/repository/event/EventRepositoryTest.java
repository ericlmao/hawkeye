package gg.moonrise.hawkeye.core.repository.event;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.core.sql.Dialect;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

public class EventRepositoryTest {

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
}
