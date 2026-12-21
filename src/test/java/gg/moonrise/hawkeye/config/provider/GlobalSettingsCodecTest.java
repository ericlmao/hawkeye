package gg.moonrise.hawkeye.config.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.file.CommandsConfig;
import gg.moonrise.hawkeye.config.file.HawkeyeConfig;
import gg.moonrise.hawkeye.config.file.LogCategory;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class GlobalSettingsCodecTest {

    private static final HawkeyeConfig CONFIG = new HawkeyeConfig();
    private static final CommandsConfig COMMANDS = new CommandsConfig();

    @Test
    public void tableValuesOfEveryKindReplaceOnlyTheSharedKeysAndExportBack() {
        Map<String, String> values = new LinkedHashMap<>(GlobalSettingsCodec.export(CONFIG, COMMANDS));
        values.put("logging.chat", "false");
        values.put("lookup.page-size", "12");
        values.put("logging.disabled-worlds", "[nether, the_end]");
        values.put("error-reports.webhook-url", "'${HAWKEYE_WEBHOOK_URL}'");
        values.put("commands.subcommand-aliases", "{lookup: [s]}");
        values.put("dev-mode.enabled", "true");
        // Keys outside the shared sections, and keys this build does not know, are never read.
        values.put("storage.type", "MYSQL");
        values.put("server.name", "intruder");
        values.put("logging.added-by-a-newer-build", "true");

        GlobalSettingsCodec.Decoded.Read read = assertInstanceOf(GlobalSettingsCodec.Decoded.Read.class,
                GlobalSettingsCodec.apply(CONFIG, COMMANDS, values));

        assertFalse(read.config().logging().enabled(LogCategory.CHAT));
        assertTrue(read.config().logging().enabled(LogCategory.BLOCK_BREAK));
        assertEquals(12, read.config().lookup().pageSize());
        assertTrue(read.config().logging().worldDisabled("the_end"));
        assertTrue(read.config().devMode().enabled());
        assertEquals(Map.of("lookup", List.of("s")), read.commands().subcommandAliases());
        assertEquals(CONFIG.storage(), read.config().storage());
        assertEquals(CONFIG.server(), read.config().server());
        GlobalSettingsCodec.export(read.config(), read.commands()).forEach((key, value) ->
                assertEquals(GlobalSettingsCodec.normalized(values.get(key)).orElseThrow(), value, key));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "lookup.page-size | abc | lookup.page-size: cannot read this value",
            "logging.chat | [unclosed | logging.chat: not valid YAML",
            "purge.batch-size | ~ | purge.batch-size: needs a value",
            "commands.root-aliases | {a: b} | commands.root-aliases: cannot read this value"})
    public void aValueThatCannotBeReadIsRefusedByItsKey(String key, String value, String problem) {
        GlobalSettingsCodec.Decoded.Invalid invalid = assertInstanceOf(GlobalSettingsCodec.Decoded.Invalid.class,
                GlobalSettingsCodec.apply(CONFIG, COMMANDS, Map.of(key, value)));
        assertTrue(invalid.problems().stream().anyMatch(text -> text.startsWith(problem)), invalid.problems()::toString);
    }
}
