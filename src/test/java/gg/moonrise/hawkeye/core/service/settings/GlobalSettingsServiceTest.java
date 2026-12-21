package gg.moonrise.hawkeye.core.service.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.GlobalResult;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.repository.settings.SettingRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.plugin.PluginMock;

/**
 * The service against the booted plugin's SQLite database, with the configuration of a second server whose storage
 * is a database server (only the provider reads it, so no server is needed): what another server on the database
 * sees of the table.
 */
public class GlobalSettingsServiceTest {

    private static final String STORAGE = "storage:\n  type: POSTGRESQL\n  host: db\n  username: u\n  password: p\n";

    private final SettingRepository settings = new SettingRepository();

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        TestPlugins.load();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void theTableIsFilledFollowedRefusedWhenBrokenFixedByASaveAndLeftWhenTurnedOff() throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        PluginMock server = MockBukkit.createMockPlugin("HawkeyeOther");
        write(server, STORAGE + "global-settings:\n  enabled: true\n");
        HawkeyeConfigProvider config = new HawkeyeConfigProvider(server, name -> Optional.empty());
        config.load();
        GlobalSettingsService service = new GlobalSettingsService(config, TestPlugins.bean(StorageManager.class),
                settings, TestPlugins.bean(HawkeyeExecutors.class), Clock.systemUTC());

        assertInstanceOf(GlobalResult.Applied.class, service.sync());
        assertEquals(config.fileGlobalValues(), rows(database), "an empty table is filled from the files");
        assertEquals(GlobalSettingsStatus.ACTIVE, service.status());

        write(database, "lookup.page-size", "9");
        GlobalResult.Applied applied = assertInstanceOf(GlobalResult.Applied.class, service.sync());
        assertEquals(List.of("lookup.page-size"), applied.changed(), "another server's change applies");
        assertEquals(9, config.get().lookup().pageSize());

        write(database, "lookup.page-size", "abc");
        assertInstanceOf(GlobalResult.Rejected.class, service.sync());
        assertTrue(service.problems().getFirst().startsWith("lookup.page-size:"), service.problems()::toString);
        assertEquals(9, config.get().lookup().pageSize(), "a value the table cannot use keeps the previous one");
        assertInstanceOf(SettingsSaveOutcome.Rejected.class,
                service.save(Map.of("logging.chat", "[x"), "Alex").get(10, TimeUnit.SECONDS));
        assertInstanceOf(SettingsSaveOutcome.Saved.class,
                service.save(Map.of("logging.chat", "false"), "Alex").get(10, TimeUnit.SECONDS));
        assertEquals("false", rows(database).get("logging.chat"), "another key can be saved while one is broken");
        assertTrue(service.problems().getFirst().startsWith("lookup.page-size:"), service.problems()::toString);
        SettingsSaveOutcome.Saved saved = assertInstanceOf(SettingsSaveOutcome.Saved.class,
                service.save(Map.of("lookup.page-size", "4"), "Alex").get(10, TimeUnit.SECONDS));
        assertEquals(List.of("lookup.page-size"), saved.changed());
        assertEquals(List.of(), service.problems());
        assertEquals(4, config.get().lookup().pageSize());

        write(server, STORAGE);
        config.reloadConfig();
        assertInstanceOf(GlobalResult.Applied.class, service.sync());
        assertFalse(config.globalApplied());
        assertEquals(GlobalSettingsStatus.OFF, service.status());
        assertInstanceOf(SettingsSaveOutcome.Unavailable.class,
                service.save(Map.of("lookup.page-size", "5"), "Alex").get(10, TimeUnit.SECONDS));
    }

    private Map<String, String> rows(Database database) throws SQLException {
        return database.read(connection -> settings.all(connection, database.sql()));
    }

    private void write(Database database, String key, String value) throws SQLException {
        database.transaction(connection -> {
            settings.save(connection, database.sql(), Map.of(key, value), 1, "creative");
            return null;
        });
    }

    private static void write(PluginMock server, String config) throws IOException {
        Files.createDirectories(server.getDataPath());
        Files.writeString(server.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE), config);
    }
}
