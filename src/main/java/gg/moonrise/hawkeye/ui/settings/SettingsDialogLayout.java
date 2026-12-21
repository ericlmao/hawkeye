package gg.moonrise.hawkeye.ui.settings;

import gg.moonrise.engine.message.Message;
import gg.moonrise.hawkeye.config.message.SettingsMessages;
import gg.moonrise.hawkeye.config.provider.GlobalSettingsCodec;
import gg.moonrise.hawkeye.ui.dialog.DialogAnswers;
import gg.moonrise.hawkeye.ui.dialog.DialogScreen;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The screens of {@code /hawkeye settings} and what a section's Save button turns the fields into. Pure: no server,
 * no database. A boolean is a checkbox, text a text field showing the text, anything else a text field showing one
 * line of YAML; a secret (the webhook URL) shows {@link SettingsMessages#getHiddenValue()} unless it is empty or an
 * environment variable reference.
 *
 * @param messages the editor's messages
 */
public record SettingsDialogLayout(@NotNull SettingsMessages messages) {

    /** How wide the text and the fields are drawn. */
    static final int WIDTH = 320;

    /** The most characters a field takes. */
    static final int MAX_LENGTH = 4_096;

    /** The sections of the first dialog, in order: those of config.yml, then commands.yml. */
    public static final List<String> SECTIONS = sections();

    /**
     * The first dialog: one button per section.
     *
     * @param notices     lines above the hint (an invalid table)
     * @param pollSeconds how often servers read the table
     * @param open        what a section's button does
     * @return the screen
     */
    public @NotNull DialogScreen menu(@NotNull List<Component> notices, int pollSeconds,
            @NotNull Function<String, Consumer<DialogAnswers>> open) {
        List<Component> body = new ArrayList<>(notices);
        body.add(Message.of(messages.getMenuHint()).asComponent(Placeholder.unparsed("seconds",
                Integer.toString(pollSeconds))));
        List<DialogScreen.Press> buttons = SECTIONS.stream()
                .map(section -> new DialogScreen.Press(Message.of(messages.getSectionButton())
                        .asComponent(Placeholder.unparsed("section", section)), open.apply(section)))
                .toList();
        return new DialogScreen(render(messages.getTitle()), body, WIDTH, List.of(),
                new DialogScreen.Buttons.Listed(buttons, new DialogScreen.Close(render(messages.getClose()))));
    }

    /**
     * A section's dialog: one field per key.
     *
     * @param section the section
     * @param notices lines above the hint (saved, refused)
     * @param entries the section's fields ({@link #entries})
     * @param typed   what the player typed last, shown instead of the values (after a refused save); null for none
     * @param save    what Save does
     * @param back    what Back does
     * @return the screen
     */
    public @NotNull DialogScreen section(@NotNull String section, @NotNull List<Component> notices,
            @NotNull List<Entry> entries, @Nullable DialogAnswers typed, @NotNull Consumer<DialogAnswers> save,
            @NotNull Consumer<DialogAnswers> back) {
        List<Component> body = new ArrayList<>(notices);
        body.add(render(messages.getSectionHint()));
        List<DialogScreen.Field> fields = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            Component label = Message.of(messages.getField()).asComponent(Placeholder.unparsed("key",
                    entry.key().substring(section.length() + 1)));
            if (entry.kind() == GlobalSettingsCodec.Kind.TOGGLE) {
                boolean initial = typed == null ? Boolean.parseBoolean(entry.shown()) : typed.toggle(entry.field());
                fields.add(new DialogScreen.Field.Toggle(entry.field(), label, initial));
            } else {
                String initial = typed == null ? entry.shown() : typed.text(entry.field());
                fields.add(new DialogScreen.Field.Text(entry.field(), label, initial, MAX_LENGTH));
            }
        }
        List<DialogScreen.Press> buttons = List.of(
                new DialogScreen.Press(render(messages.getSave()), save),
                new DialogScreen.Press(render(messages.getBack()), back));
        return new DialogScreen(Message.of(messages.getSectionTitle()).asComponent(Placeholder.unparsed("section",
                section)), body, WIDTH, fields,
                new DialogScreen.Buttons.Listed(buttons, new DialogScreen.Close(render(messages.getClose()))));
    }

    /**
     * The fields of a section.
     *
     * @param section the section
     * @param active  every shared key and its active value
     * @return one entry per key of the section, in order
     */
    public @NotNull List<Entry> entries(@NotNull String section, @NotNull Map<String, String> active) {
        List<Entry> entries = new ArrayList<>();
        active.forEach((key, value) -> {
            if (GlobalSettingsCodec.sectionOf(key).equals(section)) {
                String field = key.substring(section.length() + 1).replace('-', '_');
                entries.add(new Entry(key, field, GlobalSettingsCodec.kind(value), shown(key, value), value));
            }
        });
        return entries;
    }

    /**
     * What Save writes: the fields the player changed from what the dialog showed. A field left as shown is not
     * written, so a value another server saved while the dialog was open is kept; only a key the table holds a
     * value of that cannot be used is written as shown, which is how typing over such a value fixes it.
     *
     * @param entries the section's fields, as the dialog showed them
     * @param broken  the keys whose value in the table cannot be used
     * @param answers what the fields held
     * @return the changed values, and the keys whose text is not valid YAML
     */
    public @NotNull Edits edits(@NotNull List<Entry> entries, @NotNull Set<String> broken,
            @NotNull DialogAnswers answers) {
        Map<String, String> changed = new LinkedHashMap<>();
        List<String> invalid = new ArrayList<>();
        for (Entry entry : entries) {
            Optional<String> value = switch (entry.kind()) {
                case TOGGLE -> Optional.of(GlobalSettingsCodec.toggle(answers.toggle(entry.field())));
                case TEXT, YAML -> {
                    String text = answers.text(entry.field());
                    if (GlobalSettingsCodec.secret(entry.key()) && text.equals(messages.getHiddenValue())) {
                        yield Optional.empty();
                    }
                    Optional<String> typed = GlobalSettingsCodec.typed(entry.kind(), text);
                    if (typed.isEmpty()) {
                        invalid.add(entry.key() + ": not valid YAML");
                    }
                    yield typed;
                }
            };
            String normalized = GlobalSettingsCodec.normalized(entry.value()).orElse(entry.value());
            value.filter(next -> broken.contains(entry.key()) || !next.equals(normalized))
                    .ifPresent(next -> changed.put(entry.key(), next));
        }
        return new Edits(changed, invalid);
    }

    /**
     * The keys of a section that the table's problems name: their value there cannot be used. A problem starts with
     * the key's name, then a colon, a space or (a nested path, {@code commands.subcommand-aliases.lookup}) a dot.
     *
     * @param entries  the section's fields
     * @param problems why the table was refused
     * @return the keys named
     */
    public static @NotNull Set<String> broken(@NotNull List<Entry> entries, @NotNull List<String> problems) {
        Set<String> broken = new HashSet<>();
        for (Entry entry : entries) {
            String key = entry.key();
            if (problems.stream().anyMatch(problem -> problem.startsWith(key + ":") || problem.startsWith(key + " ")
                    || problem.startsWith(key + "."))) {
                broken.add(key);
            }
        }
        return broken;
    }

    private @NotNull String shown(@NotNull String key, @NotNull String value) {
        String text = GlobalSettingsCodec.shown(value);
        if (GlobalSettingsCodec.secret(key) && !text.isBlank() && !text.contains("${")) {
            return messages.getHiddenValue();
        }
        return text;
    }

    private static @NotNull Component render(@NotNull String template) {
        return Message.of(template).asComponent();
    }

    private static @NotNull List<String> sections() {
        List<String> sections = new ArrayList<>(GlobalSettingsCodec.CONFIG_SECTIONS);
        sections.add(GlobalSettingsCodec.COMMANDS_SECTION);
        return List.copyOf(sections);
    }

    /**
     * One field of a section.
     *
     * @param key   the shared key ({@code logging.chat})
     * @param field the dialog field's key ({@code chat}): letters, digits and underscores
     * @param kind  how it is edited
     * @param shown what the field starts with
     * @param value the value it showed, as one line of YAML
     */
    public record Entry(@NotNull String key, @NotNull String field, @NotNull GlobalSettingsCodec.Kind kind,
            @NotNull String shown, @NotNull String value) {
    }

    /**
     * What a Save would write.
     *
     * @param changed key to new value, for the fields that changed
     * @param invalid one message per field whose text is not valid YAML
     */
    public record Edits(@NotNull Map<String, String> changed, @NotNull List<String> invalid) {

        /** Copies the collections. */
        public Edits {
            changed = Collections.unmodifiableMap(new LinkedHashMap<>(changed));
            invalid = List.copyOf(invalid);
        }
    }
}
