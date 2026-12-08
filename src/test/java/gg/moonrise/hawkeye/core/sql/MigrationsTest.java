package gg.moonrise.hawkeye.core.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import gg.moonrise.hawkeye.config.file.StorageSettings;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class MigrationsTest {

    @TempDir
    private Path folder;

    private Database database;

    @BeforeEach
    public void setUp() {
        database = new DatabaseFactory(name -> Optional.empty()).open("home",
                new StorageSettings().withSqliteFile("m.db"), folder);
    }

    @AfterEach
    public void tearDown() {
        database.close();
    }

    @Test
    public void createsTheSchemaOnceAndIsIdempotent() throws SQLException {
        assertEquals(new MigrationResult.Migrated(0, Schema.CURRENT), migrate());
        assertEquals(new MigrationResult.UpToDate(Schema.CURRENT), migrate());
        // Every statement of the current version can run again (a second server migrating at once).
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                for (String sql : Schema.statements(1, database.dialect(), database.tables())) {
                    statement.execute(sql);
                }
            }
            return null;
        });
    }

    @Test
    public void refusesADatabaseFromANewerVersion() throws SQLException {
        migrate();
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("UPDATE " + database.tables().schemaVersion() + " SET version = 99");
            }
            return null;
        });
        assertInstanceOf(MigrationResult.DatabaseAhead.class, migrate());
    }

    @Test
    public void version3DiscardsTheDevelopmentArchiveAndKeepsHotEvents() throws SQLException {
        Tables t = database.tables();
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE TABLE IF NOT EXISTS " + t.schemaVersion()
                        + " (id INTEGER NOT NULL PRIMARY KEY, version INTEGER NOT NULL)");
                for (int version = 1; version <= 2; version++) {
                    for (String sql : Schema.statements(version, database.dialect(), t)) {
                        statement.execute(sql);
                    }
                }
                statement.execute("INSERT INTO " + t.schemaVersion() + " VALUES (1, 2)");
                statement.execute("INSERT INTO " + t.event() + " (id, world, pos, actor, action, subject) "
                        + "VALUES (7, 1, 0, 1, 1, 1)");
                statement.execute("INSERT INTO " + t.segment() + " (world, region, first_id, last_id, events, body) "
                        + "VALUES (1, 0, 1, 2, 2, x'00')");
                statement.execute("INSERT INTO " + t.legacySegmentActor() + " VALUES (1, 1)");
            }
            return null;
        });
        assertEquals(new MigrationResult.Migrated(2, Schema.CURRENT), migrate());
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                assertEquals(1, count(statement, "SELECT COUNT(*) FROM " + t.event()));
                assertEquals(0, count(statement, "SELECT COUNT(*) FROM " + t.segment()));
                assertEquals(0, count(statement, "SELECT COUNT(*) FROM " + t.segmentFlag()));
                assertEquals(0, count(statement, "SELECT COUNT(*) FROM sqlite_master WHERE name = '"
                        + t.legacySegmentActor() + "'"));
                statement.execute("INSERT INTO " + t.segment() + " (first_id, last_id, events, header, body) "
                        + "VALUES (1, 2, 2, x'02', x'00')");
            }
            return null;
        });
    }

    @Test
    public void version4MarksTheExistingSegmentsAsNotIndexed() throws SQLException {
        Tables t = database.tables();
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                applyUpTo(statement, 3);
                for (int i = 0; i < 3; i++) {
                    statement.execute("INSERT INTO " + t.segment() + " (first_id, last_id, events, header, body) "
                            + "VALUES (1, 2, 2, x'02', x'00')");
                }
                statement.execute("DELETE FROM " + t.segment() + " WHERE id = 3");
                for (String sql : Schema.statements(4, database.dialect(), t)) {
                    statement.execute(sql);
                }
                assertEquals(3, count(statement, "SELECT indexed_from FROM " + t.legacyPlaceState()),
                        "segments 1 and 2 exist and are not indexed");
                assertEquals(0, count(statement, "SELECT COUNT(*) FROM " + t.legacyPlaceRegion()));
                assertEquals(0, count(statement, "SELECT COUNT(*) FROM " + t.legacyPlaceChunk()));
                for (String sql : Schema.statements(4, database.dialect(), t)) {
                    statement.execute(sql);
                }
                assertEquals(1, count(statement, "SELECT COUNT(*) FROM " + t.legacyPlaceState()), "idempotent");
                assertEquals(3, count(statement, "SELECT indexed_from FROM " + t.legacyPlaceState()));
            }
            return null;
        });
    }

    @Test
    public void version5ReplacesTheVersion4IndexAndMarksEverySegmentAsNotIndexed() throws SQLException {
        Tables t = database.tables();
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                applyUpTo(statement, 4);
                statement.execute("INSERT INTO " + t.schemaVersion() + " VALUES (1, 4)");
                for (int i = 0; i < 4; i++) {
                    statement.execute("INSERT INTO " + t.segment() + " (first_id, last_id, events, header, body) "
                            + "VALUES (1, 2, 2, x'02', x'00')");
                }
                statement.execute("DELETE FROM " + t.segment() + " WHERE id = 2");
                statement.execute("UPDATE " + t.legacyPlaceState() + " SET indexed_from = 1");
                statement.execute("INSERT INTO " + t.legacyPlaceRegion() + " VALUES (1, 0, 4, x'00')");
                statement.execute("INSERT INTO " + t.legacyPlaceChunk() + " VALUES (1, 0, 4, x'00')");
            }
            return null;
        });
        assertEquals(new MigrationResult.Migrated(4, Schema.CURRENT), migrate());
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                for (String table : List.of(t.legacyPlaceRegion(), t.legacyPlaceChunk(), t.legacyPlaceState())) {
                    assertEquals(0, count(statement, "SELECT COUNT(*) FROM sqlite_master WHERE name = '" + table
                            + "'"), table + " is gone");
                }
                for (String table : List.of(t.regionSegment(), t.blockSegment(), t.actorSegment())) {
                    assertEquals(0, count(statement, "SELECT COUNT(*) FROM " + table), table + " is empty");
                }
                assertEquals(5, count(statement, "SELECT indexed_from FROM " + t.segmentIndex() + " WHERE id = 1"),
                        "segments 1, 3 and 4 exist and are not indexed");
                statement.execute("UPDATE " + t.segmentIndex() + " SET indexed_from = 2 WHERE id = 1");
                for (String sql : Schema.statements(5, database.dialect(), t)) {
                    statement.execute(sql);
                }
                assertEquals(1, count(statement, "SELECT COUNT(*) FROM " + t.segmentIndex() + " WHERE id = 1"),
                        "idempotent");
                assertEquals(2, count(statement, "SELECT indexed_from FROM " + t.segmentIndex() + " WHERE id = 1"),
                        "running version 5 again keeps the state");
            }
            return null;
        });
    }

    @Test
    public void version6AddsAnEmptyImportStateTableAndKeepsEverythingElse() throws SQLException {
        Tables t = database.tables();
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                applyUpTo(statement, 5);
                statement.execute("INSERT INTO " + t.schemaVersion() + " VALUES (1, 5)");
                statement.execute("INSERT INTO " + t.event() + " (id, world, pos, actor, action, subject) "
                        + "VALUES (7, 1, 0, 1, 1, 1)");
                statement.execute("INSERT INTO " + t.segment() + " (first_id, last_id, events, header, body) "
                        + "VALUES (1, 2, 2, x'02', x'00')");
                statement.execute("UPDATE " + t.segmentIndex() + " SET indexed_from = 1");
            }
            return null;
        });
        assertEquals(new MigrationResult.Migrated(5, Schema.CURRENT), migrate());
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                assertEquals(0, count(statement, "SELECT COUNT(*) FROM " + t.importState()));
                assertEquals(1, count(statement, "SELECT COUNT(*) FROM " + t.event()));
                assertEquals(1, count(statement, "SELECT COUNT(*) FROM " + t.segment()));
                assertEquals(1, count(statement, "SELECT indexed_from FROM " + t.segmentIndex()));
                statement.execute("INSERT INTO " + t.importState() + " VALUES ('coreprotect:survival:1:25.0', 1, "
                        + "'v=1', 5)");
                for (String sql : Schema.statements(6, database.dialect(), t)) {
                    statement.execute(sql);
                }
                assertEquals(1, count(statement, "SELECT COUNT(*) FROM " + t.importState()), "idempotent");
            }
            return null;
        });
    }

    @Test
    public void aFreshDatabaseEndsAtVersion8IndexingFromTheFirstSegment() throws SQLException {
        assertEquals(8, Schema.CURRENT);
        assertEquals(new MigrationResult.Migrated(0, 8), migrate());
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                Tables t = database.tables();
                assertEquals(1, count(statement, "SELECT indexed_from FROM " + t.segmentIndex() + " WHERE id = 1"));
                assertEquals(1, count(statement, "SELECT indexed_from FROM " + t.segmentIndex() + " WHERE id = 2"));
                assertEquals(0, count(statement, "SELECT COUNT(*) FROM " + t.importState()));
                assertEquals(1, count(statement, "SELECT COUNT(*) FROM " + t.dataMigration()));
                assertEquals(0, count(statement, "SELECT COUNT(*) FROM " + t.textSegment()));
                assertEquals(8, Migrations.version(connection, database.tables()));
            }
            return null;
        });
    }

    @Test
    public void version8MarksEveryExistingSegmentAsMissingItemTextsAndKeepsThePlaceIndex() throws SQLException {
        Tables t = database.tables();
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                applyUpTo(statement, 7);
                statement.execute("INSERT INTO " + t.schemaVersion() + " VALUES (1, 7)");
                for (int i = 0; i < 3; i++) {
                    statement.execute("INSERT INTO " + t.segment() + " (first_id, last_id, events, header, body) "
                            + "VALUES (1, 2, 2, x'02', x'00')");
                }
                statement.execute("UPDATE " + t.segmentIndex() + " SET indexed_from = 1 WHERE id = 1");
            }
            return null;
        });
        assertEquals(new MigrationResult.Migrated(7, 8), migrate());
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                assertEquals(1, count(statement, "SELECT indexed_from FROM " + t.segmentIndex() + " WHERE id = 1"),
                        "the place and actor index is kept");
                assertEquals(4, count(statement, "SELECT indexed_from FROM " + t.segmentIndex() + " WHERE id = 2"),
                        "segments 1 to 3 have no item texts indexed");
                statement.execute("UPDATE " + t.segmentIndex() + " SET indexed_from = 2 WHERE id = 2");
                for (String sql : Schema.statements(8, database.dialect(), t)) {
                    statement.execute(sql);
                }
                assertEquals(2, count(statement, "SELECT COUNT(*) FROM " + t.segmentIndex()), "idempotent");
                assertEquals(2, count(statement, "SELECT indexed_from FROM " + t.segmentIndex() + " WHERE id = 2"),
                        "running version 8 again keeps the state");
            }
            return null;
        });
    }

    @Test
    public void version7AddsThePendingKillVictimMigrationOnceAndKeepsItsProgress() throws SQLException {
        Tables t = database.tables();
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                applyUpTo(statement, 6);
                statement.execute("INSERT INTO " + t.schemaVersion() + " VALUES (1, 6)");
                statement.execute("INSERT INTO " + t.event() + " (id, world, pos, actor, action, subject) "
                        + "VALUES (7, 1, 0, 1, 1, 1)");
            }
            return null;
        });
        assertEquals(new MigrationResult.Migrated(6, Schema.CURRENT), migrate());
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                assertEquals(1, count(statement, "SELECT COUNT(*) FROM " + t.event()));
                assertEquals(0, count(statement, "SELECT phase FROM " + t.dataMigration() + " WHERE name = '"
                        + Schema.KILL_VICTIMS + "'"));
                statement.execute("UPDATE " + t.dataMigration() + " SET phase = 2");
                for (String sql : Schema.statements(7, database.dialect(), t)) {
                    statement.execute(sql);
                }
                assertEquals(1, count(statement, "SELECT COUNT(*) FROM " + t.dataMigration()), "idempotent");
                assertEquals(2, count(statement, "SELECT phase FROM " + t.dataMigration()), "progress kept");
            }
            return null;
        });
    }

    private void applyUpTo(Statement statement, int version) throws SQLException {
        statement.execute("CREATE TABLE IF NOT EXISTS " + database.tables().schemaVersion()
                + " (id INTEGER NOT NULL PRIMARY KEY, version INTEGER NOT NULL)");
        for (int next = 1; next <= version; next++) {
            for (String sql : Schema.statements(next, database.dialect(), database.tables())) {
                statement.execute(sql);
            }
        }
    }

    private static long count(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private MigrationResult migrate() throws SQLException {
        return database.read(connection -> Migrations.apply(connection, database.dialect(), database.tables()));
    }
}
