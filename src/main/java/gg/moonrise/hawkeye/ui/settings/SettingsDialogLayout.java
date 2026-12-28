package gg.moonrise.hawkeye.ui.settings;

import gg.moonrise.engine.message.Message;
import gg.moonrise.hawkeye.config.file.DiskMonitorSettings;
import gg.moonrise.hawkeye.config.file.LoggingSettings;
import gg.moonrise.hawkeye.config.file.LookupSettings;
import gg.moonrise.hawkeye.config.file.RollbackSettings;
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
import java.util.SequencedMap;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The screens of {@code /hawkeye settings} and what a section's Save button turns the fields into. Pure: no server,
 * no database. A boolean is a checkbox; a number with both ends bounded ({@link #SLIDERS}) a slider; a list of text
 * one box per entry and an empty one to add; text keys to lists (the subcommand aliases) one box per key holding its
 * entries separated by commas, and an empty one for each subcommand that has none yet; text and any other number a
 * text field; anything else one line of YAML. A secret (the webhook URL) shows
 * {@code settings.hidden-value} unless it is empty or an environment variable reference.
 *
 * @param messages    the editor's messages
 * @param subcommands the subcommands of {@code /hawkeye}, which the subcommand aliases are keyed by
 */
public record SettingsDialogLayout(@NotNull SettingsMessages messages, @NotNull Set<String> subcommands) {

    /** Copies the subcommands, sorted. */
    public SettingsDialogLayout {
        subcommands = Collections.unmodifiableSortedSet(new TreeSet<>(subcommands));
    }

    /** How wide the text and the fields are drawn. */
    static final int WIDTH = 320;

    /** How wide a list's entry boxes are drawn. */
    static final int ITEM_WIDTH = 200;

    /** The most characters a field takes. */
    static final int MAX_LENGTH = 4_096;

    /** The keys edited with a slider, and its range: exactly the values the file accepts. */
    static final Map<String, Bounds> SLIDERS = Map.of(
            "logging.hopper-merge-seconds", new Bounds(0, LoggingSettings.MAX_HOPPER_MERGE_SECONDS),
            "lookup.page-size", new Bounds(LookupSettings.MIN_PAGE_SIZE, LookupSettings.MAX_PAGE_SIZE),
            "lookup.background-counts", new Bounds(0, LookupSettings.MAX_BACKGROUND_COUNTS),
            "rollback.concurrent-chunks", new Bounds(1, RollbackSettings.MAX_CONCURRENT_CHUNKS),
            "disk-monitor.warn-percent", new Bounds(DiskMonitorSettings.MIN_WARN_PERCENT,
                    DiskMonitorSettings.MAX_WARN_PERCENT));

    /** Between a field's key and the number of one of its boxes. */
    private static final String PART = "__";

    /** The key whose boxes include one for each subcommand that has no aliases yet. */
    private static final String SUBCOMMAND_ALIASES = GlobalSettingsCodec.COMMANDS_SECTION + ".subcommand-aliases";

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
                .map(section -> new DialogScreen.Press(named(messages.getSectionButton(), section),
                        Optional.ofNullable(messages.getSectionTooltips().get(section))
                                .map(SettingsDialogLayout::render).orElse(null),
                        open.apply(section)))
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
        if (entries.stream().anyMatch(entry -> entry.kind() == GlobalSettingsCodec.Kind.LIST)) {
            body.add(render(messages.getListHint()));
        }
        if (entries.stream().anyMatch(entry -> entry.kind() == GlobalSettingsCodec.Kind.MAP)) {
            body.add(render(messages.getGroupHint()));
        }
        List<DialogScreen.Field> fields = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            fields.addAll(fields(entry, section, typed));
        }
        List<DialogScreen.Press> buttons = List.of(
                new DialogScreen.Press(render(messages.getSave()), save),
                new DialogScreen.Press(render(messages.getBack()), back));
        return new DialogScreen(named(messages.getSectionTitle(), section), body, WIDTH, fields,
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
                GlobalSettingsCodec.Kind kind = GlobalSettingsCodec.kind(value);
                entries.add(new Entry(key, field, kind, shown(key, value), value, parts(key, field, kind, value)));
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
                case LIST, MAP -> Optional.of(boxes(entry, part -> answers.text(part.field())));
                case NUMBER, TEXT, YAML -> {
                    if (slider(entry)) {
                        yield answers.number(entry.field()).map(number -> Integer.toString(number));
                    }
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
            String shown = entry.parts().isEmpty()
                    ? GlobalSettingsCodec.normalized(entry.value()).orElse(entry.value())
                    : boxes(entry, Part::shown);
            value.filter(next -> broken.contains(entry.key()) || !next.equals(shown))
                    .ifPresent(next -> changed.put(entry.key(), next));
        }
        return new Edits(changed, invalid);
    }

    /**
     * The keys of a section that the table's problems name ({@link GlobalSettingsCodec#names}): their value there
     * cannot be used.
     *
     * @param entries  the section's fields
     * @param problems why the table was refused
     * @return the keys named
     */
    public static @NotNull Set<String> broken(@NotNull List<Entry> entries, @NotNull List<String> problems) {
        Set<String> broken = new HashSet<>();
        for (Entry entry : entries) {
            String key = entry.key();
            if (problems.stream().anyMatch(problem -> GlobalSettingsCodec.names(problem, key))) {
                broken.add(key);
            }
        }
        return broken;
    }

    /** A key, or the last part of one, in words: {@code page-size} is "Page size". */
    static @NotNull String words(@NotNull String key) {
        String words = key.replace('-', ' ');
        return words.isEmpty() ? words : Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private @NotNull List<DialogScreen.Field> fields(@NotNull Entry entry, @NotNull String section,
            @Nullable DialogAnswers typed) {
        String inside = entry.key().substring(section.length() + 1);
        Component label = Message.of(messages.getField()).asComponent(Placeholder.unparsed("name", words(inside)),
                Placeholder.unparsed("key", inside));
        if (slider(entry)) {
            Bounds bounds = SLIDERS.get(entry.key());
            int shown = whole(entry.shown(), bounds.min());
            int initial = typed == null ? shown : typed.number(entry.field()).orElse(shown);
            return List.of(new DialogScreen.Field.Range(entry.field(), label, bounds.min(), bounds.max(), initial));
        }
        return switch (entry.kind()) {
            case TOGGLE -> List.of(new DialogScreen.Field.Toggle(entry.field(), label,
                    typed == null ? Boolean.parseBoolean(entry.shown()) : typed.toggle(entry.field())));
            case LIST -> {
                List<DialogScreen.Field> boxes = new ArrayList<>();
                for (int i = 0; i < entry.parts().size(); i++) {
                    Part part = entry.parts().get(i);
                    boxes.add(new DialogScreen.Field.Text(part.field(), label, i == 0,
                            typed == null ? part.shown() : typed.text(part.field()), MAX_LENGTH, ITEM_WIDTH));
                }
                yield boxes;
            }
            case MAP -> entry.parts().stream()
                    .<DialogScreen.Field>map(part -> new DialogScreen.Field.Text(part.field(),
                            Message.of(messages.getFieldGroup()).asComponent(
                                    Placeholder.unparsed("name", words(inside)), Placeholder.unparsed("key", inside),
                                    Placeholder.unparsed("group", part.group())),
                            typed == null ? part.shown() : typed.text(part.field()), MAX_LENGTH))
                    .toList();
            case TEXT, NUMBER, YAML -> List.of(new DialogScreen.Field.Text(entry.field(), label,
                    typed == null ? entry.shown() : typed.text(entry.field()), MAX_LENGTH));
        };
    }

    /**
     * The table value of a list or a map edited in boxes. A box of a map left empty, as it was shown, leaves its key
     * out: an empty list of aliases is the same as none.
     *
     * @param entry the list or map
     * @param text  what each box holds
     * @return one line of YAML
     */
    private static @NotNull String boxes(@NotNull Entry entry, @NotNull Function<Part, String> text) {
        if (entry.kind() == GlobalSettingsCodec.Kind.LIST) {
            return GlobalSettingsCodec.list(entry.parts().stream().map(text).toList());
        }
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (Part part : entry.parts()) {
            List<String> items = split(text.apply(part));
            if (!part.shown().isBlank() || items.stream().anyMatch(item -> !item.isBlank())) {
                groups.put(part.group(), items);
            }
        }
        return GlobalSettingsCodec.groups(groups);
    }

    private @NotNull List<Part> parts(@NotNull String key, @NotNull String field,
            @NotNull GlobalSettingsCodec.Kind kind, @NotNull String value) {
        List<Part> parts = new ArrayList<>();
        switch (kind) {
            case LIST -> {
                List<String> items = new ArrayList<>(GlobalSettingsCodec.items(value));
                items.add("");
                for (int i = 0; i < items.size(); i++) {
                    parts.add(new Part(field + PART + i, "", items.get(i)));
                }
            }
            case MAP -> {
                SequencedMap<String, List<String>> groups = GlobalSettingsCodec.groups(value);
                int i = 0;
                for (Map.Entry<String, List<String>> group : groups.entrySet()) {
                    parts.add(new Part(field + PART + i++, group.getKey(), String.join(", ", group.getValue())));
                }
                for (String subcommand : key.equals(SUBCOMMAND_ALIASES) ? subcommands : Set.<String>of()) {
                    if (!groups.containsKey(subcommand)) {
                        parts.add(new Part(field + PART + i++, subcommand, ""));
                    }
                }
            }
            default -> {
                // One field, no boxes.
            }
        }
        return parts;
    }

    /** Whether a key is edited with a slider: one of {@link #SLIDERS} holding a number. */
    private static boolean slider(@NotNull Entry entry) {
        return entry.kind() == GlobalSettingsCodec.Kind.NUMBER && SLIDERS.containsKey(entry.key());
    }

    private static @NotNull List<String> split(@NotNull String text) {
        return List.of(text.split(","));
    }

    private static int whole(@NotNull String text, int otherwise) {
        try {
            return Integer.parseInt(text.strip());
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    private @NotNull Component named(@NotNull String template, @NotNull String section) {
        return Message.of(template).asComponent(Placeholder.unparsed("name", words(section)),
                Placeholder.unparsed("section", section));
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
     * One key of a section.
     *
     * @param key   the shared key ({@code logging.chat})
     * @param field the dialog field's key ({@code chat}): letters, digits and underscores
     * @param kind  how it is edited
     * @param shown what the field starts with
     * @param value the value it showed, as one line of YAML
     * @param parts the boxes of a list (its entries and an empty one) or of text keys to lists (one per key); empty
     *              for one field
     */
    public record Entry(@NotNull String key, @NotNull String field, @NotNull GlobalSettingsCodec.Kind kind,
            @NotNull String shown, @NotNull String value, @NotNull List<Part> parts) {

        /** Copies the boxes. */
        public Entry {
            parts = List.copyOf(parts);
        }
    }

    /**
     * One box of a key edited in several.
     *
     * @param field the box's dialog field key ({@code root_aliases__0})
     * @param group the key of its list in a map ({@code lookup}); empty in a list
     * @param shown what it starts with
     */
    public record Part(@NotNull String field, @NotNull String group, @NotNull String shown) {
    }

    /**
     * A slider's range.
     *
     * @param min the smallest value
     * @param max the largest value
     */
    record Bounds(int min, int max) {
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
