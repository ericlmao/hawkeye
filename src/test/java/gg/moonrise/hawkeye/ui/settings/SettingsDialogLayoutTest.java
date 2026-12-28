package gg.moonrise.hawkeye.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.engine.message.Message;
import gg.moonrise.hawkeye.config.file.CommandsConfig;
import gg.moonrise.hawkeye.config.file.HawkeyeConfig;
import gg.moonrise.hawkeye.config.message.SettingsMessages;
import gg.moonrise.hawkeye.config.provider.GlobalSettingsCodec;
import gg.moonrise.hawkeye.ui.dialog.DialogAnswers;
import gg.moonrise.hawkeye.ui.dialog.DialogScreen;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

public class SettingsDialogLayoutTest {

    private static final String WEBHOOK = "https://discord.com/api/webhooks/1/token";

    private final SettingsMessages messages = new SettingsMessages();
    private final SettingsDialogLayout layout = new SettingsDialogLayout(messages,
            Set.of("status", "inspect", "lookup", "rollback", "restore", "near"));

    @Test
    public void aSectionShowsSlidersAndOneBoxPerEntryAndSaveWritesOnlyWhatChanged() {
        Map<String, String> active = new LinkedHashMap<>(GlobalSettingsCodec.export(new HawkeyeConfig(),
                new CommandsConfig()));
        active.put("error-reports.webhook-url", WEBHOOK);
        active.put("disk-monitor.webhook-url", WEBHOOK);
        active.put("logging.redacted-commands", "['', ' /login ']");

        Map<String, DialogScreen.Field> lookup = fields("lookup", active);
        assertEquals(new DialogScreen.Field.Range("page_size", label("Page size"), 1, 100, 8), lookup.get("page_size"));
        assertInstanceOf(DialogScreen.Field.Text.class, lookup.get("max_radius"), "an open-ended number is typed");
        Map<String, DialogScreen.Field> commands = fields("commands", active);
        assertEquals(List.of("root_aliases__0", "root_aliases__1", "subcommand_aliases__0", "subcommand_aliases__1",
                "subcommand_aliases__2", "subcommand_aliases__3", "subcommand_aliases__4", "subcommand_aliases__5"),
                List.copyOf(commands.keySet()));
        assertEquals(new DialogScreen.Field.Text("root_aliases__0", label("Root aliases"), true, "he",
                SettingsDialogLayout.MAX_LENGTH, SettingsDialogLayout.ITEM_WIDTH), commands.get("root_aliases__0"));
        DialogScreen.Field.Text spare = (DialogScreen.Field.Text) commands.get("root_aliases__1");
        assertEquals("", spare.initial(), "an empty box adds an entry");
        assertFalse(spare.labelVisible(), "only a list's first box is labelled");
        DialogScreen.Field.Text group = (DialogScreen.Field.Text) commands.get("subcommand_aliases__1");
        assertEquals("Subcommand aliases › lookup", PlainTextComponentSerializer.plainText().serialize(group.label()));
        assertEquals("l", group.initial());
        DialogScreen.Field.Text none = (DialogScreen.Field.Text) commands.get("subcommand_aliases__4");
        assertEquals("Subcommand aliases › near", PlainTextComponentSerializer.plainText().serialize(none.label()));
        assertEquals("", none.initial(), "a subcommand with no aliases yet gets an empty box");

        Answers answers = new Answers();
        for (String section : SettingsDialogLayout.SECTIONS) {
            List<SettingsDialogLayout.Entry> entries = layout.entries(section, active);
            answers.asShown(entries);
            assertEquals(Map.of(), edits(entries, answers).changed(),
                    section + ": every field as the dialog showed it");
        }
        // Both name the field webhook_url; the answers below are for error-reports.
        for (String section : List.of("disk-monitor", "error-reports")) {
            answers.asShown(layout.entries(section, active));
            assertEquals(messages.getHiddenValue(), answers.texts.get("webhook_url"),
                    section + ": a literal webhook URL is never shown");
        }

        answers.toggles.put("webhook_errors", false);
        List<String> redacted = GlobalSettingsCodec.items(active.get("logging.redacted-commands"));
        for (int i = 0; i <= redacted.size(); i++) {
            answers.texts.put("redacted_commands__" + i, i == 0 ? "login" : i == 1 ? "  l " : "");
        }
        answers.texts.put("disabled_worlds__0", "world_nether");
        answers.numbers.put("page_size", 12f);
        answers.texts.put("root_aliases__1", "co");
        answers.texts.put("subcommand_aliases__1", "l,  search,");
        answers.texts.put("subcommand_aliases__5", " st ");
        assertEquals(Map.of("error-reports.webhook-errors", "false"),
                edits("error-reports", active, answers).changed());
        assertEquals(Map.of("logging.redacted-commands", "[login, l]", "logging.disabled-worlds", "[world_nether]"),
                edits("logging", active, answers).changed(), "blank boxes are dropped, the others stripped");
        assertEquals(Map.of("lookup.page-size", "12"), edits("lookup", active, answers).changed());
        assertEquals(Map.of("commands.root-aliases", "[he, co]", "commands.subcommand-aliases",
                "{inspect: [i], lookup: [l, search], rollback: [rb], restore: [rs], status: [st]}"),
                edits("commands", active, answers).changed());

        assertEquals(new DialogScreen.Field.Range("page_size", label("Page size"), 1, 100, 12),
                fields("lookup", active, answers).get("page_size"), "a refused save shows what was typed");
        assertEquals("co", ((DialogScreen.Field.Text) fields("commands", active, answers).get("root_aliases__1"))
                .initial());
        answers.numbers.remove("page_size");
        assertEquals(8, ((DialogScreen.Field.Range) fields("lookup", active, answers).get("page_size")).initial(),
                "a slider the answers lack shows its value");

        answers.texts.put("webhook_url", "");
        assertEquals("''", edits("error-reports", active, answers).changed().get("error-reports.webhook-url"),
                "an emptied secret is cleared");
        answers.numbers.put("page_size", 8f);
        assertEquals(Map.of(), edits("lookup", active, answers).changed(), "a field left as shown is kept");
        assertEquals(Map.of("lookup.page-size", "8"), layout.edits(layout.entries("lookup", active),
                Set.of("lookup.page-size"), answers.get()).changed(),
                "the shown value is written over one the table cannot use");
        answers.texts.put("max_radius", "[x");
        assertEquals(List.of("lookup.max-radius: not valid YAML"), edits("lookup", active, answers).invalid());
    }

    @Test
    public void everySliderCoversExactlyTheValuesTheFileAccepts() {
        SettingsDialogLayout.SLIDERS.forEach((key, bounds) -> {
            assertTrue(accepted(key, bounds.min()) && accepted(key, bounds.max()), key);
            assertFalse(accepted(key, bounds.min() - 1), key);
            assertFalse(accepted(key, bounds.max() + 1), key);
        });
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

    private SettingsDialogLayout.Edits edits(String section, Map<String, String> active, Answers answers) {
        return edits(layout.entries(section, active), answers);
    }

    private SettingsDialogLayout.Edits edits(List<SettingsDialogLayout.Entry> entries, Answers answers) {
        return layout.edits(entries, Set.of(), answers.get());
    }

    private Map<String, DialogScreen.Field> fields(String section, Map<String, String> active) {
        return fields(section, active, null);
    }

    private Map<String, DialogScreen.Field> fields(String section, Map<String, String> active, Answers typed) {
        DialogScreen screen = layout.section(section, List.of(), layout.entries(section, active),
                typed == null ? null : typed.get(),
                answers -> {
                }, answers -> {
                });
        Map<String, DialogScreen.Field> fields = new LinkedHashMap<>();
        screen.fields().forEach(field -> fields.put(field.key(), field));
        return fields;
    }

    private Component label(String name) {
        return Message.of(messages.getField()).asComponent(Placeholder.unparsed("name", name));
    }

    private static boolean accepted(String key, int value) {
        return GlobalSettingsCodec.apply(new HawkeyeConfig(), new CommandsConfig(), Map.of(key,
                Integer.toString(value))) instanceof GlobalSettingsCodec.Decoded.Read read
                && read.config().problems(name -> Optional.empty()).isEmpty();
    }

    /** What the dialog's fields hold, as a player leaves or changes them. */
    private static final class Answers {

        private final Map<String, String> texts = new LinkedHashMap<>();
        private final Map<String, Boolean> toggles = new LinkedHashMap<>();
        private final Map<String, Float> numbers = new LinkedHashMap<>();

        /** Every field of a section as the dialog showed it. */
        void asShown(List<SettingsDialogLayout.Entry> entries) {
            for (SettingsDialogLayout.Entry entry : entries) {
                entry.parts().forEach(part -> texts.put(part.field(), part.shown()));
                switch (entry.kind()) {
                    case TOGGLE -> toggles.put(entry.field(), Boolean.parseBoolean(entry.shown()));
                    case NUMBER -> {
                        texts.put(entry.field(), entry.shown());
                        numbers.put(entry.field(), Float.parseFloat(entry.shown()));
                    }
                    case TEXT, YAML -> texts.put(entry.field(), entry.shown());
                    case LIST, MAP -> {
                        // Their boxes are the parts.
                    }
                }
            }
        }

        DialogAnswers get() {
            return new DialogAnswers(texts, toggles, numbers);
        }
    }
}
