package gg.moonrise.hawkeye.core.repository.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class SettingRepositoryTest {

    @TempDir
    private Path folder;

    @Test
    public void theFirstServerFillsTheTableAndASaveReplaces() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            assertFirstWriterKeepsAndSaveReplaces(harness.database());
        }
    }

    /**
     * Two servers adding the keys they miss keep the first one's values, and a save replaces only the keys it
     * names. {@code ServerDatabaseIntegrationTest} runs it on MySQL and PostgreSQL.
     *
     * @param database a migrated database with an empty {@code setting} table
     * @throws SQLException when a statement fails
     */
    public static void assertFirstWriterKeepsAndSaveReplaces(@NotNull Database database) throws SQLException {
        SettingRepository settings = new SettingRepository();
        database.transaction(connection -> {
            settings.addMissing(connection, database.sql(), Map.of("lookup.page-size", "8", "logging.chat", "true"),
                    1, "survival");
            settings.addMissing(connection, database.sql(), Map.of("lookup.page-size", "20",
                    "commands.root-aliases", "[he]"), 2, "creative");
            settings.save(connection, database.sql(), Map.of("logging.chat", "false"), 3,
                    "a-player-name-longer-than-the-column-holds-".repeat(3));
            return null;
        });
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("commands.root-aliases", "[he]");
        expected.put("logging.chat", "false");
        expected.put("lookup.page-size", "8");
        assertEquals(expected, database.read(connection -> settings.all(connection, database.sql())));
    }
}
