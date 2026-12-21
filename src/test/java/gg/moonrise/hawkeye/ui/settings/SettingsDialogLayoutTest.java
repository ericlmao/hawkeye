package gg.moonrise.hawkeye.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.config.file.CommandsConfig;
import gg.moonrise.hawkeye.config.file.HawkeyeConfig;
import gg.moonrise.hawkeye.config.message.SettingsMessages;
import gg.moonrise.hawkeye.config.provider.GlobalSettingsCodec;
import gg.moonrise.hawkeye.ui.dialog.DialogAnswers;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

public class SettingsDialogLayoutTest {

    private static final String WEBHOOK = "https://discord.com/api/webhooks/1/token";

    private final SettingsMessages messages = new SettingsMessages();
    private final SettingsDialogLayout layout = new SettingsDialogLayout(messages);

    @Test
    public void saveWritesOnlyChangedFieldsAndNeverTheMaskOfASecret() {
        Map<String, String> active = new LinkedHashMap<>(GlobalSettingsCodec.export(new HawkeyeConfig(),
                new CommandsConfig()));
        active.put("error-reports.webhook-url", WEBHOOK);
        Map<String, String> texts = new LinkedHashMap<>();
        Map<String, Boolean> toggles = new LinkedHashMap<>();
        // Every field as the dialog showed it: nothing changed.
        for (String section : SettingsDialogLayout.SECTIONS) {
            for (SettingsDialogLayout.Entry entry : layout.entries(section, active)) {
                switch (entry.kind()) {
                    case TOGGLE -> toggles.put(entry.field(), Boolean.parseBoolean(entry.shown()));
                    case TEXT, YAML -> texts.put(entry.field(), entry.shown());
                }
            }
        }
        assertEquals(messages.getHiddenValue(), texts.get("webhook_url"), "a literal webhook URL is never shown");
        assertEquals(Map.of(), edits("error-reports", active, texts, toggles).changed());
        assertEquals(Map.of(), edits("logging", active, texts, toggles).changed());

        toggles.put("webhook_errors", false);
        texts.put("redacted_commands", "[login,   l]");
        texts.put("page_size", "12");
        texts.put("root_aliases", "[he, co]");
        assertEquals(Map.of("error-reports.webhook-errors", "false"),
                edits("error-reports", active, texts, toggles).changed());
        assertEquals(Map.of("logging.redacted-commands", "[login, l]"), edits("logging", active, texts, toggles)
                .changed());
        assertEquals(Map.of("lookup.page-size", "12"), edits("lookup", active, texts, toggles).changed());
        assertEquals(Map.of("commands.root-aliases", "[he, co]"), edits("commands", active, texts, toggles).changed());

        texts.put("webhook_url", "");
        assertEquals("''", edits("error-reports", active, texts, toggles).changed().get("error-reports.webhook-url"),
                "an emptied secret is cleared");
        texts.put("page_size", "8");
        assertEquals(Map.of(), edits("lookup", active, texts, toggles).changed(), "a field left as shown is kept");
        assertEquals(Map.of("lookup.page-size", "8"), layout.edits(layout.entries("lookup", active),
                Set.of("lookup.page-size"), new DialogAnswers(texts, toggles)).changed(),
                "the shown value is written over one the table cannot use");
        texts.put("disabled_worlds", "[nether");
        assertEquals(List.of("logging.disabled-worlds: not valid YAML"),
                edits("logging", active, texts, toggles).invalid());
    }

    @Test
    public void theKeysTheTableCannotUseAreFoundFromTheProblemsOfEveryKind() {
        HawkeyeConfig config = new HawkeyeConfig();
        CommandsConfig commands = new CommandsConfig();
        Map<String, String> active = GlobalSettingsCodec.export(config, commands);
        List<String> problems = new ArrayList<>(((GlobalSettingsCodec.Decoded.Invalid) GlobalSettingsCodec.apply(
                config, commands, Map.of("commands.root-aliases", "{a: b}", "lookup.near-radius", "[x"))).problems());
        HawkeyeConfig invalid = ((GlobalSettingsCodec.Decoded.Read) GlobalSettingsCodec.apply(config, commands,
                Map.of("lookup.page-size", "0"))).config();
        problems.addAll(invalid.problems(name -> Optional.empty()));

        assertEquals(Set.of("lookup.page-size", "lookup.near-radius"),
                SettingsDialogLayout.broken(layout.entries("lookup", active), problems));
        assertEquals(Set.of(), SettingsDialogLayout.broken(layout.entries("commands", active), problems),
                "a value that is not YAML is refused before commands.yml is read");
        List<String> aliases = ((GlobalSettingsCodec.Decoded.Invalid) GlobalSettingsCodec.apply(config, commands,
                Map.of("commands.root-aliases", "{a: b}"))).problems();
        assertEquals(Set.of("commands.root-aliases"), SettingsDialogLayout.broken(layout.entries("commands", active),
                aliases));
    }

    private SettingsDialogLayout.Edits edits(String section, Map<String, String> active, Map<String, String> texts,
            Map<String, Boolean> toggles) {
        return layout.edits(layout.entries(section, active), Set.of(), new DialogAnswers(texts, toggles));
    }
}
