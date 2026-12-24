package gg.moonrise.hawkeye.core.repository.index;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class TextIndexRepositoryTest {

    @TempDir
    Path folder;

    /**
     * A statement is one packet for MySQL and MariaDB, and a row grows with the archive: rows are written so many
     * bytes at a time, a row larger than that alone, and none is left out.
     */
    @Test
    public void anUpsertHoldsOnlySoManyRowsAndBodyBytes() throws SQLException {
        int third = TextIndexRepository.WRITE_BYTES / 3;
        int[] sizes = {third, third, third, 1, TextIndexRepository.WRITE_BYTES + 1, 5,
                TextIndexRepository.WRITE_BYTES - 5, 1};
        List<TextIndexRepository.Row> rows = new ArrayList<>();
        for (int size : sizes) {
            byte[] body = new byte[size];
            body[0] = (byte) rows.size();
            rows.add(new TextIndexRepository.Row(rows.size(), 7, body));
        }
        for (int i = 0; i <= TextIndexRepository.WRITE_BATCH; i++) {
            rows.add(new TextIndexRepository.Row(rows.size(), 7, new byte[] {(byte) i}));
        }
        List<Integer> ends = new ArrayList<>();
        for (int from = 0; from < rows.size(); from = ends.getLast()) {
            ends.add(TextIndexRepository.batchEnd(rows, from));
        }
        assertEquals(List.of(4, 5, 7, 8 + TextIndexRepository.WRITE_BATCH - 1, 8 + TextIndexRepository.WRITE_BATCH + 1),
                ends);

        TextIndexRepository repository = new TextIndexRepository();
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            harness.database().transaction(connection -> {
                repository.write(connection, harness.database().sql(), rows);
                return null;
            });
            Map<Long, byte[]> stored = harness.database().read(connection -> repository.read(connection,
                    harness.database().sql(), rows.stream().map(TextIndexRepository.Row::gram).toList()));
            assertEquals(rows.size(), stored.size());
            for (TextIndexRepository.Row row : rows) {
                assertArrayEquals(row.body(), stored.get(row.gram()));
            }
        }
    }
}
