package gg.moonrise.hawkeye.config.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.env.Environment;
import gg.moonrise.hawkeye.config.file.HawkeyeConfig;
import gg.moonrise.hawkeye.config.file.LogCategory;
import gg.moonrise.hawkeye.config.file.StorageLogin;
import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.config.file.StorageType;
import gg.moonrise.hawkeye.config.message.InspectMessages;
import gg.moonrise.hawkeye.config.message.LookupMessages;
import gg.moonrise.hawkeye.core.diagnostic.ConsoleLines;
import gg.moonrise.hawkeye.support.HeldEnvironment;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.config.Configurator;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.plugin.PluginMock;
import org.yaml.snakeyaml.Yaml;

/**
 * The provider only reads the plugin folder, so it runs on a bare mock plugin: no Spring context, no database.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class HawkeyeConfigProviderTest {

    private static final Environment NONE = name -> Optional.empty();

    private PluginMock plugin;
    private HawkeyeConfigProvider provider;

    @BeforeAll
    public void mockServer() {
        MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin("Hawkeye");
    }

    @AfterAll
    public void unmockServer() {
        MockBukkit.unmock();
    }

    @BeforeEach
    public void freshFolder() throws IOException {
        for (String file : List.of(HawkeyeConfigProvider.CONFIG_FILE, HawkeyeConfigProvider.MESSAGES_FILE,
                HawkeyeConfigProvider.COMMANDS_FILE, HawkeyeConfigProvider.GLOBAL_CACHE_FILE)) {
            Files.deleteIfExists(plugin.getDataPath().resolve(file));
        }
        provider = new HawkeyeConfigProvider(plugin, NONE);
        provider.load();
    }

    @Test
    public void writtenKeysAreTheOperatorContract() throws IOException {
        List<String> written = new ArrayList<>();
        for (String file : List.of(HawkeyeConfigProvider.CONFIG_FILE, HawkeyeConfigProvider.MESSAGES_FILE,
                HawkeyeConfigProvider.COMMANDS_FILE)) {
            written.add("# " + file);
            written.addAll(keys(file));
        }
        List<String> pinned;
        try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream("written-keys.txt"))) {
            pinned = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("##")).toList();
        }
        assertEquals(String.join("\n", pinned), String.join("\n", written),
                "a renamed, removed, moved or new key: update written-keys.txt only for an intended change");
    }

    @Test
    public void theDefaultFileReadsTheCredentialsFromTheEnvironmentAndSurvivesAReload() throws IOException {
        Path file = plugin.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE);
        String written = Files.readString(file);
        // SnakeYAML quotes a value with braces.
        assertTrue(written.contains("username: '${HAWKEYE_DB_USERNAME}'"), written);
        assertTrue(written.contains("password: '${HAWKEYE_DB_PASSWORD}'"), written);
        assertTrue(written.contains("host: '${HAWKEYE_DB_HOST}'"), written);
        assertTrue(written.contains("\n  port: 0\n"), "a numeric port is written as a number: " + written);
        assertTrue(written.contains("redis://:${HAWKEYE_REDIS_PASSWORD}@localhost:6379"), "the comment's example");
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        assertEquals(written, Files.readString(file), "a reload writes the references back unchanged");
        assertEquals(new StorageSettings(), provider.get().storage());
    }

    @Test
    public void defaultsAreValid() {
        assertEquals(List.of(), new HawkeyeConfig().problems(NONE));
    }

    @Test
    public void reloadAppliesAValidFileAndKeepsDefaultsForMissingKeys() {
        write(HawkeyeConfigProvider.CONFIG_FILE, "logging:\n  chat: false\nstorage:\n  type: POSTGRESQL\n"
                + "  host: db\n  username: hawkeye\n  password: literal\n");
        ReloadResult.Reloaded reloaded = assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        assertEquals(List.of("storage"), reloaded.restartRequired());
        assertFalse(provider.get().logging().enabled(LogCategory.CHAT));
        assertTrue(provider.get().logging().enabled(LogCategory.BLOCK_BREAK), "missing keys get their defaults");
        assertEquals(StorageType.POSTGRESQL, provider.get().storage().type());
        assertEquals(5432, provider.get().storage().address(NONE).port());
        assertEquals(new HawkeyeConfig().writer(), provider.get().writer());
    }

    @Test
    public void aFileThatFailsToLoadOrValidateKeepsThePreviousSnapshot() {
        HawkeyeConfig before = provider.get();
        write(HawkeyeConfigProvider.CONFIG_FILE, "writer:\n  batch-size: 0\n"
                + "archive:\n  segment-events: 1000\n  settle-seconds: 2\n");
        ReloadResult.Failed failed = assertInstanceOf(ReloadResult.Failed.class, provider.reloadConfig());
        for (String key : List.of("writer.batch-size", "archive.segment-events", "archive.settle-seconds")) {
            assertTrue(failed.reason().contains(key), failed.reason());
        }
        assertSame(before, provider.get());

        for (String invalid : List.of("/", "//tppos", "{world} {x}", "tppos {wid}", "tp {x}\\nstop")) {
            write(HawkeyeConfigProvider.CONFIG_FILE, "lookup:\n  teleport-command: \"" + invalid + "\"\n");
            assertInstanceOf(ReloadResult.Failed.class, provider.reloadConfig());
            assertSame(before, provider.get());
        }

        for (String zone : List.of("server: b, min-x: 0", "server: b, min-x: 4, max-x: 3",
                "server: 'Bad name', min-x: 1")) {
            write(HawkeyeConfigProvider.CONFIG_FILE, "network:\n  zones:\n"
                    + "    - {scope: shared, server: a, world: world, max-x: 0}\n"
                    + "    - {scope: shared, world: world, " + zone + "}\n");
            assertInstanceOf(ReloadResult.Failed.class, provider.reloadConfig());
            assertSame(before, provider.get());
        }

        write(HawkeyeConfigProvider.CONFIG_FILE, "auto-update-type: nightly\n");
        failed = assertInstanceOf(ReloadResult.Failed.class, provider.reloadConfig());
        assertTrue(failed.reason().contains("auto-update-type"), failed.reason());

        write(HawkeyeConfigProvider.CONFIG_FILE, "writer: [not, a, section]\n");
        assertInstanceOf(ReloadResult.Failed.class, provider.reloadConfig());
        assertSame(before, provider.get());
    }

    @Test
    public void aFileWithTheRemovedBatchEventsKeyStillLoads() throws IOException {
        write(HawkeyeConfigProvider.CONFIG_FILE, "archive:\n  enabled: true\n  after-hours: 12\n"
                + "  interval-minutes: 30\n  batch-events: 50000\n");
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        assertEquals(12, provider.get().archive().afterHours());
        assertEquals(30, provider.get().archive().intervalMinutes());
        assertEquals(262_144, provider.get().archive().segmentEvents(), "a key missing from the file gets its default");
        assertEquals(60, provider.get().archive().settleSeconds());
        // The reload writes the file back with the current keys: the removed one is dropped, the new ones added.
        String written = Files.readString(plugin.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE));
        assertFalse(written.contains("batch-events"), written);
        assertTrue(written.contains("segment-events: 262144") && written.contains("settle-seconds: 60"), written);
        assertTrue(written.contains("after-hours: 12"), written);
    }

    @Test
    public void pagingLinesLeftAtAnOldDefaultGetTheNewOneAndEditedOnesAreKept() throws IOException {
        write(HawkeyeConfigProvider.MESSAGES_FILE, """
                lookup:
                  header: "<#7dd3fc>----- Hawkeye</#7dd3fc> <gray>results</gray> <#7dd3fc>-----"
                  footer: "<gray>Page <white><page></white>/<white><pages></white></gray> <previous> <next>"
                  next: "<click:run_command:'/hawkeye page <page>'><#7dd3fc>[next >]</#7dd3fc></click>"
                  previous: "<red>back"
                inspect:
                  header: "<#7dd3fc>----- Hawkeye</#7dd3fc> <gray><x> <y> <z></gray> <#7dd3fc>-----"
                """);
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());

        LookupMessages defaults = new LookupMessages();
        LookupMessages lookup = provider.messages().getLookup();
        assertEquals(defaults.getHeader(), lookup.getHeader());
        assertEquals(defaults.getFooter(), lookup.getFooter());
        assertEquals(defaults.getNext(), lookup.getNext());
        assertEquals("<red>back", lookup.getPrevious());
        assertEquals(new InspectMessages().getHeader(), provider.messages().getInspect().getHeader());
        String written = Files.readString(plugin.getDataPath().resolve(HawkeyeConfigProvider.MESSAGES_FILE));
        assertTrue(written.contains("(page <page> of <pages>)") && written.contains("[Next page >]"), written);
        assertTrue(written.contains("previous: <red>back") || written.contains("previous: '<red>back'"), written);
    }

    @Test
    public void reloadableSwitchesApplyAndTurningDevModeOnIsAnnouncedOnceAtInfo() {
        String name = HawkeyeConfigProvider.class.getName();
        Level before = LogManager.getLogger(name).getLevel();
        Configurator.setLevel(name, Level.INFO);
        try (ConsoleLines console = ConsoleLines.attach()) {
            write(HawkeyeConfigProvider.CONFIG_FILE, "dev-mode:\n  enabled: true\nexperimental:\n"
                    + "  dialog-lookup: true\n");
            ReloadResult.Reloaded reloaded = assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
            assertEquals(List.of(), reloaded.restartRequired());
            assertTrue(provider.get().devMode().enabled());
            assertTrue(provider.get().experimental().dialogLookup());
            assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());

            List<LogEvent> announced = console.of(name).stream()
                    .filter(event -> event.getMessage().getFormattedMessage().contains("Dev mode is on")).toList();
            assertEquals(1, announced.size(), announced.toString());
            assertEquals(Level.INFO, announced.getFirst().getLevel());

            write(HawkeyeConfigProvider.CONFIG_FILE, "dev-mode:\n  enabled: false\n");
            assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
            write(HawkeyeConfigProvider.CONFIG_FILE, "dev-mode:\n  enabled: true\n");
            assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
            assertEquals(2, console.of(name).stream()
                    .filter(event -> event.getMessage().getFormattedMessage().contains("Dev mode is on")).count(),
                    "announced again after it was off");
        } finally {
            Configurator.setLevel(name, before);
        }
    }

    @Test
    public void globalSettingsReplaceTheSharedSectionsAcrossReloadsAndRestartsUntilTurnedOff() {
        String storage = "storage:\n  type: POSTGRESQL\n  host: db\n  username: u\n  password: p\nlookup:\n"
                + "  page-size: 20\n";
        write(HawkeyeConfigProvider.CONFIG_FILE, "global-settings:\n  enabled: true\n");
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        assertInstanceOf(GlobalResult.Rejected.class, provider.applyGlobal(provider.fileGlobalValues()),
                "SQLite cannot share settings");

        write(HawkeyeConfigProvider.CONFIG_FILE, storage + "global-settings:\n  enabled: true\n");
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        Map<String, String> table = new LinkedHashMap<>(provider.fileGlobalValues());
        table.put("lookup.page-size", "9");
        table.put("commands.root-aliases", "[he, co]");
        GlobalResult.Applied applied = assertInstanceOf(GlobalResult.Applied.class, provider.applyGlobal(table));
        assertEquals(List.of("lookup.page-size", "commands.root-aliases"), applied.changed());
        assertEquals(List.of(HawkeyeConfigProvider.COMMANDS_FILE), applied.restartRequired());
        assertEquals(9, provider.get().lookup().pageSize());
        assertEquals("9", provider.activeGlobalValues().get("lookup.page-size"), "what the editor shows");
        assertEquals("20", provider.fileGlobalValues().get("lookup.page-size"), "what an empty table gets");
        assertEquals(StorageType.POSTGRESQL, provider.get().storage().type(), "only the shared sections change");
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        assertEquals(9, provider.get().lookup().pageSize(), "a reload of the files keeps the table's values");

        write(HawkeyeConfigProvider.CONFIG_FILE, storage + "server:\n  name: renamed\nglobal-settings:\n  enabled: true\n");
        ReloadResult.Reloaded renamed = assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        assertTrue(renamed.restartRequired().contains("server"), renamed.restartRequired()::toString);
        assertEquals("server", provider.get().server().name(), "a reload keeps the running server name");
        table.put("lookup.page-size", "8");
        assertInstanceOf(GlobalResult.Applied.class, provider.applyGlobal(table));
        assertEquals("server", provider.get().server().name(), "a change of the table keeps the running server name");
        assertEquals("8", provider.activeGlobalValues().get("lookup.page-size"));
        table.put("lookup.page-size", "9");
        assertInstanceOf(GlobalResult.Applied.class, provider.applyGlobal(table));

        String renamedOn = storage + "server:\n  name: renamed\nglobal-settings:\n  enabled: true\n";
        write(HawkeyeConfigProvider.CONFIG_FILE, storage + "server:\n  name: renamed\n");
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        write(HawkeyeConfigProvider.CONFIG_FILE, renamedOn);
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        assertInstanceOf(GlobalResult.Unchanged.class, provider.applyGlobal(table));
        assertTrue(Files.exists(plugin.getDataPath().resolve(HawkeyeConfigProvider.GLOBAL_CACHE_FILE)),
                "turned off and on again before a poll, the cache the reload deleted is written again");

        assertEquals(List.of(), provider.checkGlobal(table, Map.of("lookup.page-size", "5")));
        assertEquals(List.of(), provider.checkGlobal(Map.of("lookup.page-size", "abc", "commands.root-aliases",
                "[he, he]"), Map.of("logging.chat", "false")), "a broken key the save leaves alone is checked at its "
                + "active value, in any section");
        assertEquals(List.of(), provider.checkGlobal(Map.of("lookup.near-radius", "[x", "lookup.page-size", "0"),
                Map.of("lookup.near-radius", "5")), "also one that the first refusal hid");
        List<String> stillBad = provider.checkGlobal(Map.of("lookup.page-size", "abc"),
                Map.of("logging.chat", "[x"));
        assertTrue(stillBad.stream().anyMatch(problem -> problem.startsWith("logging.chat:")), stillBad::toString);

        table.put("lookup.page-size", "0");
        table.put("commands.root-aliases", "[he, he]");
        GlobalResult.Rejected rejected = assertInstanceOf(GlobalResult.Rejected.class, provider.applyGlobal(table));
        assertTrue(rejected.problems().stream().anyMatch(problem -> problem.startsWith("lookup.page-size ")),
                rejected.problems()::toString);
        assertTrue(rejected.problems().stream().anyMatch(problem -> problem.startsWith("commands.root-aliases:")),
                "a problem names the key as the table does: " + rejected.problems());
        assertEquals(9, provider.get().lookup().pageSize(), "refused values keep the previous ones");
        assertEquals("9", provider.activeGlobalValues().get("lookup.page-size"));

        HawkeyeConfigProvider restarted = new HawkeyeConfigProvider(plugin, NONE);
        restarted.load();
        assertEquals(9, restarted.get().lookup().pageSize(), "a restart starts from the cache");
        assertEquals(List.of("he", "co"), restarted.commands().rootAliases(), "so the registered aliases are shared");

        write(HawkeyeConfigProvider.CONFIG_FILE, storage);
        new HawkeyeConfigProvider(plugin, NONE).load();
        assertFalse(Files.exists(plugin.getDataPath().resolve(HawkeyeConfigProvider.GLOBAL_CACHE_FILE)),
                "turned off while the server was stopped, the cache goes at start");
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        assertEquals(20, provider.get().lookup().pageSize(), "turned off, the files apply at once");
        assertInstanceOf(GlobalResult.Applied.class, provider.clearGlobal());

        write(HawkeyeConfigProvider.GLOBAL_CACHE_FILE, "lookup.page-size: '2'\n");
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        assertFalse(Files.exists(plugin.getDataPath().resolve(HawkeyeConfigProvider.GLOBAL_CACHE_FILE)),
                "a reload with global settings off drops a cache that a start without readable files kept");
    }

    @Test
    public void aSlowReloadKeepsGlobalSettingsMadeMeanwhileAndASecondOneWaitsForItsTurn() throws Exception {
        HeldEnvironment disk = new HeldEnvironment();
        HawkeyeConfigProvider slow = new HawkeyeConfigProvider(plugin, disk);
        String shared = HeldEnvironment.CONFIG + "global-settings:\n  enabled: true\n";
        write(HawkeyeConfigProvider.CONFIG_FILE, shared);
        slow.load();
        Map<String, String> table = new LinkedHashMap<>(slow.fileGlobalValues());

        disk.hold();
        // Should this fail, the reload that is held up goes on by itself after a while.
        Thread first = Thread.ofPlatform().start(slow::reloadConfig);
        disk.awaitHeld();
        table.put("lookup.page-size", "8");
        assertInstanceOf(GlobalResult.Applied.class, slow.applyGlobal(table));
        write(HawkeyeConfigProvider.CONFIG_FILE, shared + "auto-update: true\n");
        Thread second = Thread.ofPlatform().start(slow::reload);
        while (second.getState() != Thread.State.BLOCKED && second.isAlive()) {
            Thread.onSpinWait();
        }
        disk.release();
        assertTrue(first.join(Duration.ofSeconds(20)) && second.join(Duration.ofSeconds(20)), "both end");
        assertEquals(8, slow.get().lookup().pageSize(), "the reload brought back the table as it was when it began");
        assertTrue(slow.get().autoUpdate(), "the older files were published last");
    }

    @Test
    public void anUnsetVariableFailsTheReloadByName() throws IOException {
        write(HawkeyeConfigProvider.CONFIG_FILE, "storage:\n  type: POSTGRESQL\n  host: db\n"
                + "  port: '${HAWKEYE_DB_PORT}'\n");
        ReloadResult.Failed failed = assertInstanceOf(ReloadResult.Failed.class, provider.reloadConfig());
        assertTrue(failed.reason().contains("storage.username: the environment variable HAWKEYE_DB_USERNAME is not set"),
                failed.reason());
        assertTrue(failed.reason().contains("storage.password: the environment variable HAWKEYE_DB_PASSWORD is not set"),
                failed.reason());
        assertTrue(failed.reason().contains("storage.port: the environment variable HAWKEYE_DB_PORT is not set"),
                failed.reason());

        Environment set = name -> Optional.ofNullable(Map.of(StorageSettings.USERNAME_VARIABLE, "alex",
                StorageSettings.PASSWORD_VARIABLE, "s3cr3t", StorageSettings.PORT_VARIABLE, "6432").get(name));
        HawkeyeConfigProvider configured = new HawkeyeConfigProvider(plugin, set);
        assertInstanceOf(ReloadResult.Reloaded.class, configured.reloadConfig());
        assertEquals("db:6432", configured.get().storage().address(set).authority());
        String written = Files.readString(plugin.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE));
        assertTrue(written.contains("port: '${HAWKEYE_DB_PORT}'"), "the reference is written back: " + written);
        StorageLogin login = configured.get().storage().login(set);
        assertEquals("alex", login.username());
        assertEquals("s3cr3t", login.password());
    }

    @Test
    public void aNumericPasswordIsText() {
        write(HawkeyeConfigProvider.CONFIG_FILE, "storage:\n  type: POSTGRESQL\n  host: db\n  username: 4711\n"
                + "  password: 123456\n  parameters:\n    connectTimeout: 5\n");
        assertInstanceOf(ReloadResult.Reloaded.class, provider.reloadConfig());
        StorageLogin login = provider.get().storage().login(NONE);
        assertEquals("4711", login.username());
        assertEquals("123456", login.password());
        assertEquals(Map.of("connectTimeout", "5"), login.parameters());
    }

    /**
     * Files whose reload fails: the reason names the problem, and never shows a credential.
     *
     * @return the file, what the reason must name, and what it must not show
     */
    public static Stream<Arguments> failuresThatMustNotShowACredential() {
        return Stream.of(
                // A YAML error on the password line.
                Arguments.of("storage:\n  type: POSTGRESQL\n  password: \"hunter2-secret\n  pool-size: 6\n",
                        List.of("YAML"), List.of("hunter2")),
                // A wrongly typed credential is named, not quoted.
                Arguments.of("storage:\n  type: POSTGRESQL\n  password: [alpha-secret, beta-secret]\n",
                        List.of("storage.password"), List.of("secret")),
                Arguments.of("network:\n  redis-uri: {host: hunter2-secret}\n",
                        List.of("network.redis-uri"), List.of("hunter2")),
                // A wrong type next to a credential does not show the section around it.
                Arguments.of("storage:\n  type: POSTGRESQL\n  username: alexander\n  password: hunter2-secret\n"
                        + "  pool-size: many\n", List.of("storage.pool-size"), List.of("hunter2", "alexander")),
                Arguments.of("network:\n  shards:\n  - name: eu\n    storage:\n      password: shard-secret\n"
                        + "  - 5\n", List.of("network.shards"), List.of("shard-secret")),
                // Other errors keep their detail.
                Arguments.of("storage:\n  type: ORACLE\n  password: hunter2-secret\n",
                        List.of("storage.type", "ORACLE", "POSTGRESQL"), List.of("hunter2")));
    }

    @ParameterizedTest
    @MethodSource("failuresThatMustNotShowACredential")
    public void aFailedReloadNamesTheProblemButNeverACredential(String config, List<String> named,
            List<String> hidden) {
        write(HawkeyeConfigProvider.CONFIG_FILE, config);
        ReloadResult.Failed failed = assertInstanceOf(ReloadResult.Failed.class, provider.reloadConfig());
        named.forEach(text -> assertTrue(failed.reason().contains(text), failed.reason()));
        hidden.forEach(text -> assertFalse(failed.reason().contains(text), failed.reason()));
    }

    private void write(@NotNull String file, @NotNull String content) {
        try {
            Files.writeString(plugin.getDataPath().resolve(file), content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private @NotNull List<String> keys(@NotNull String file) throws IOException {
        Map<String, Object> root = new Yaml().load(Files.readString(plugin.getDataPath().resolve(file)));
        List<String> keys = new ArrayList<>();
        flatten("", root, keys);
        return keys;
    }

    @SuppressWarnings("unchecked")
    private static void flatten(@NotNull String prefix, @NotNull Map<String, Object> section,
            @NotNull List<String> keys) {
        section.forEach((key, value) -> {
            String path = prefix + key;
            if (value instanceof Map<?, ?> map && !map.isEmpty()) {
                flatten(path + ".", (Map<String, Object>) map, keys);
            } else {
                keys.add(path);
            }
        });
    }
}
