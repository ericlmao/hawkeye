package gg.moonrise.hawkeye.core.storage.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.DatabaseFactory;
import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.ServerDatabases;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.shard.Dictionaries;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.lang.reflect.Field;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Storing a batch of the writer on MySQL, MariaDB and PostgreSQL. */
@Tag("engines")
public class EventWriteIntegrationTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;

    @TempDir
    private Path folder;

    /**
     * A batch that fails is tried again as it is, so a part of it must never stay. That holds for one statement, which
     * needs no transaction on MySQL and MariaDB, and for a batch of several, however few events it has.
     */
    @ParameterizedTest
    @ValueSource(strings = {"HAWKEYE_TEST_MYSQL", "HAWKEYE_TEST_POSTGRES"})
    public void aBatchIsStoredWholeOrNotAtAllInOneStatementAndInSeveral(@NotNull String variable) throws Exception {
        String url = System.getenv(variable);
        assumeTrue(url != null && !url.isBlank(), variable + " is not set");
        StorageSettings settings = ServerDatabases.settings(URI.create(url),
                "batch" + Long.toHexString(System.nanoTime()) + "_");
        // One connection, which counts its commits and shows what a batch leaves behind in it.
        Field size = StorageSettings.class.getDeclaredField("poolSize");
        size.setAccessible(true);
        size.setInt(settings, 1);
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("it", settings, folder)) {
            try {
                ServerDatabases.migrate(database);
                ServerRepository servers = new ServerRepository();
                ServerNode node = database.read(connection -> servers.register(connection, database.sql(), "survival",
                        "survival", T0));
                Shard shard = new Shard("it", database.answeringWithin(Duration.ofMinutes(1)), new Dictionaries(
                        new DictionaryRepository(), new ActorRepository(), servers), true);
                EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                        new ActorRepository()), Archives.create());
                String event = database.tables().event();
                assertEquals(1, store.write(shard, node, "survival", batch(0, 1, 0, 1)), "its names are known now");
                run(database, "ALTER TABLE " + event + " ADD CONSTRAINT " + event + "_refused CHECK (amount <> 99)");

                int stored = 1;
                for (Batch batch : List.of(new Batch(1, 0, 1), new Batch(EventRepository.ROWS_PER_STATEMENT, 0, 1),
                        new Batch(EventRepository.ROWS_PER_STATEMENT + 1, 0, 2), new Batch(3, 600_000, 3))) {
                    assertThrows(SQLException.class, () -> store.write(shard, node, "survival",
                            batch(batch.events(), batch.events(), batch.bytes(), 99)), "the last event is refused");
                    assertEquals(stored, count(database, event), "nothing of " + batch);

                    List<PendingEvent> events = batch(batch.events(), batch.events(), batch.bytes(), 1);
                    long commits = commits(database);
                    assertEquals(batch.events(), store.write(shard, node, "survival", events));
                    if (database.dialect() == Dialect.MYSQL) {
                        assertEquals(batch.statements() == 1 ? 0 : 1, commits(database) - commits, batch.toString());
                    }
                    stored += batch.events();
                    assertEquals(stored, count(database, event));
                    store.write(shard, node, "survival", events);
                    assertEquals(stored, count(database, event), "again, because the answer was lost");
                    assertTrue(database.read(Connection::getAutoCommit));
                }
            } finally {
                ServerDatabases.drop(database);
            }
        }
    }

    /**
     * A batch to store.
     *
     * @param events     how many events
     * @param bytes      the payload of each
     * @param statements how many statements that takes
     */
    private record Batch(int events, int bytes, int statements) {
    }

    /** Events whose ids no other size of batch has; the last one has an amount of its own. */
    private static @NotNull List<PendingEvent> batch(int second, int events, int bytes, int lastAmount) {
        List<PendingEvent> batch = new ArrayList<>();
        for (int i = 0; i < events; i++) {
            batch.add(new PendingEvent(EventIds.stamp(T0 + second * 1_000L, i), "world", BlockPositions.pack(i, 64, 0),
                    Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:chest", "minecraft:air",
                    i == events - 1 ? lastAmount : 1, new byte[bytes]));
        }
        return batch;
    }

    private static long commits(@NotNull Database database) throws SQLException {
        return database.dialect() == Dialect.MYSQL
                ? number(database, "SHOW SESSION STATUS LIKE 'Com_commit'", 2) : 0;
    }

    private static long count(@NotNull Database database, @NotNull String table) throws SQLException {
        return number(database, "SELECT COUNT(*) FROM " + table, 1);
    }

    private static long number(@NotNull Database database, @NotNull String query, int column) throws SQLException {
        return database.read(connection -> {
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(query)) {
                assertTrue(rows.next());
                return rows.getLong(column);
            }
        });
    }

    private static void run(@NotNull Database database, @NotNull String statementSql) throws SQLException {
        database.read(connection -> {
            try (Statement statement = connection.createStatement()) {
                return statement.execute(statementSql);
            }
        });
    }
}
