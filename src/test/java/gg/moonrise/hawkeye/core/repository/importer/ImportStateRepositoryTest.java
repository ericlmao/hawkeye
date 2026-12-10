package gg.moonrise.hawkeye.core.repository.importer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.entity.importer.ImportState;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class ImportStateRepositoryTest {

    private static final String SOURCE = "coreprotect:survival:1735689600:25.0";

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private Database database;
    private final ImportStateRepository repository = new ImportStateRepository();

    @BeforeEach
    public void setUp() throws SQLException {
        harness = SqliteHarness.open(folder);
        database = harness.database();
    }

    @AfterEach
    public void tearDown() {
        harness.close();
    }

    @Test
    public void aStateIsStoredOnceAndReadBackAndABadKeyOrTextIsAnError() throws SQLException {
        assertEquals(Optional.empty(), find());
        ImportState fresh = ImportState.fresh("survival-coreprotect", "rowid", 1_000);
        assertTrue(insert(fresh));
        assertFalse(insert(ImportState.fresh("other-coreprotect", "rowid", 2_000)), "the first one stays");
        assertEquals(Optional.of(fresh), find());

        String longKey = "x".repeat(ImportStateRepository.MAX_SOURCE_LENGTH + 1);
        assertThrows(SQLException.class, () -> database.read(connection -> repository.insert(connection,
                database.sql(), longKey, ImportState.fresh("n", "rowid", 0))), "an overlong source key");

        String unreadable = SOURCE + ":unreadable";
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("INSERT INTO " + database.tables().importState() + " VALUES ('" + unreadable
                        + "', 1, 'v=9', 0)");
            }
            return null;
        });
        assertThrows(SQLException.class, () -> database.read(connection -> repository.find(connection,
                database.sql(), unreadable)), "unreadable state text");
    }

    private boolean insert(ImportState state) throws SQLException {
        return database.read(connection -> repository.insert(connection, database.sql(), SOURCE, state));
    }

    private Optional<ImportState> find() throws SQLException {
        return database.read(connection -> repository.find(connection, database.sql(), SOURCE));
    }
}
