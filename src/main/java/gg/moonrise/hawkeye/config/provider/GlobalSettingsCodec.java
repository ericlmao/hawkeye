package gg.moonrise.hawkeye.config.provider;

import de.exlll.configlib.YamlConfigurationProperties;
import de.exlll.configlib.YamlConfigurationStore;
import gg.moonrise.hawkeye.config.file.CommandsConfig;
import gg.moonrise.hawkeye.config.file.HawkeyeConfig;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.env.EnvScalarConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * The global settings as rows of the database's {@code setting} table: one row per key of a shared section, named
 * by its path ({@code logging.chat}, {@code lookup.page-size}, {@code commands.root-aliases}) and holding the value
 * as one line of YAML ({@code false}, {@code 8}, {@code [login, l]}, {@code {lookup: [l]}}, {@code ''}).
 *
 * <p>Both directions go through ConfigLib, with the same properties as the files: {@link #export} writes the
 * configuration as the file would hold it and reads the shared keys back, {@link #apply} puts the rows into that
 * text and reads it as the file would be read. A key added in a later version therefore joins the table by itself,
 * and a value the file would refuse is refused here with the same reason. Keys this build does not know (written by
 * a newer one) are ignored.
 */
public final class GlobalSettingsCodec {

    /** The sections of {@code config.yml} the table holds, in file order. */
    public static final List<String> CONFIG_SECTIONS = List.of("logging", "lookup", "rollback", "purge", "archive",
            "error-reports", "disk-monitor", "experimental", "dev-mode");

    /** The first part of the name of every {@code commands.yml} key. */
    public static final String COMMANDS_SECTION = "commands";

    /** Keys whose value may be a secret: they are never shown in full in game. */
    private static final Set<String> SECRET_KEYS = Set.of("error-reports.webhook-url", "disk-monitor.webhook-url");

    private GlobalSettingsCodec() {
    }

    /**
     * Every shared key and its value.
     *
     * @param config   the settings
     * @param commands the command aliases
     * @return key to one line of YAML, sections in {@link #CONFIG_SECTIONS} order, then {@code commands.yml}
     */
    public static @NotNull SequencedMap<String, String> export(@NotNull HawkeyeConfig config,
            @NotNull CommandsConfig commands) {
        SequencedMap<String, String> values = new LinkedHashMap<>();
        Map<String, Object> configTree = tree(write(HawkeyeConfig.class, config));
        for (String section : CONFIG_SECTIONS) {
            section(configTree, section).forEach((key, value) -> values.put(section + "." + key, line(value)));
        }
        tree(write(CommandsConfig.class, commands)).forEach((key, value) ->
                values.put(COMMANDS_SECTION + "." + key, line(value)));
        return values;
    }

    /**
     * The settings with the table's values in place of the shared sections' file values. Only the shared keys
     * change; every other section stays as {@code config} holds it.
     *
     * @param config   the settings read from {@code config.yml}
     * @param commands the aliases read from {@code commands.yml}
     * @param values   the table: key to one line of YAML
     * @return the settings, or why the values cannot be read (not validated: see {@link HawkeyeConfig#problems})
     */
    public static @NotNull Decoded apply(@NotNull HawkeyeConfig config, @NotNull CommandsConfig commands,
            @NotNull Map<String, String> values) {
        Map<String, Object> configTree = tree(write(HawkeyeConfig.class, config));
        Map<String, Object> commandsTree = tree(write(CommandsConfig.class, commands));
        List<String> problems = new ArrayList<>();
        values.forEach((key, text) -> target(configTree, commandsTree, key).ifPresent(target -> {
            try {
                Object value = parse(text);
                if (value == null) {
                    problems.add(key + ": needs a value");
                } else {
                    target.section().put(target.leaf(), value);
                }
            } catch (YAMLException e) {
                problems.add(key + ": not valid YAML");
            }
        }));
        if (!problems.isEmpty()) {
            return new Decoded.Invalid(problems);
        }
        HawkeyeConfig read;
        try {
            read = read(HawkeyeConfig.class, configTree);
        } catch (RuntimeException e) {
            return new Decoded.Invalid(List.of(ConfigFailures.reason(e)));
        }
        try {
            return new Decoded.Read(read, read(CommandsConfig.class, commandsTree));
        } catch (RuntimeException e) {
            // ConfigFailures names the key inside commands.yml; the table's name of it starts with "commands.".
            String reason = ConfigFailures.reason(e);
            boolean keyed = reason.contains(": cannot read") && !reason.startsWith(ConfigFailures.NO_KEY);
            return new Decoded.Invalid(List.of(keyed ? COMMANDS_SECTION + "." + reason
                    : HawkeyeConfigProvider.COMMANDS_FILE + ": " + reason));
        }
    }

    /**
     * The section a key belongs to.
     *
     * @param key a shared key
     * @return its first part ({@code logging}, {@code commands}), or the whole key when it has no dot
     */
    public static @NotNull String sectionOf(@NotNull String key) {
        int dot = key.indexOf('.');
        return dot < 0 ? key : key.substring(0, dot);
    }

    /**
     * Whether a problem of the table is about a key: it starts with the key's name, then a colon, a space or (a
     * nested path, {@code commands.subcommand-aliases.lookup}) a dot.
     *
     * @param problem why the table was refused, as {@link #apply} and the files' checks word it
     * @param key     a shared key
     * @return whether the problem names the key
     */
    public static boolean names(@NotNull String problem, @NotNull String key) {
        return problem.length() > key.length() && problem.startsWith(key)
                && ":. ".indexOf(problem.charAt(key.length())) >= 0;
    }

    /**
     * Whether a key's value may be a secret, so it is shown masked.
     *
     * @param key a shared key
     * @return {@code true} for a webhook URL
     */
    public static boolean secret(@NotNull String key) {
        return SECRET_KEYS.contains(key);
    }

    /**
     * How a value is edited.
     *
     * @param value one line of YAML from the table
     * @return {@link Kind#TOGGLE} for a boolean, {@link Kind#TEXT} for text, {@link Kind#NUMBER} for a number,
     *         {@link Kind#LIST} for a list of text, {@link Kind#MAP} for text keys to lists of text, and
     *         {@link Kind#YAML} for everything else
     */
    public static @NotNull Kind kind(@NotNull String value) {
        try {
            return switch (parse(value)) {
                case Boolean flag -> Kind.TOGGLE;
                case String text -> Kind.TEXT;
                case Number number -> Kind.NUMBER;
                case List<?> list when texts(list) -> Kind.LIST;
                case Map<?, ?> map when map.entrySet().stream().allMatch(entry -> entry.getKey() instanceof String
                        && entry.getValue() instanceof List<?> list && texts(list)) -> Kind.MAP;
                case null, default -> Kind.YAML;
            };
        } catch (YAMLException e) {
            return Kind.YAML;
        }
    }

    /**
     * The entries of a {@link Kind#LIST} value.
     *
     * @param value one line of YAML holding a list of text
     * @return its entries in order; empty for any other value
     */
    public static @NotNull List<String> items(@NotNull String value) {
        return kind(value) == Kind.LIST && parse(value) instanceof List<?> list
                ? list.stream().map(String.class::cast).toList() : List.of();
    }

    /**
     * The entries of a {@link Kind#MAP} value.
     *
     * @param value one line of YAML holding text keys to lists of text
     * @return each key and its list, in order; empty for any other value
     */
    public static @NotNull SequencedMap<String, List<String>> groups(@NotNull String value) {
        SequencedMap<String, List<String>> groups = new LinkedHashMap<>();
        if (kind(value) == Kind.MAP && parse(value) instanceof Map<?, ?> map) {
            map.forEach((key, list) -> groups.put((String) key,
                    ((List<?>) list).stream().map(String.class::cast).toList()));
        }
        return groups;
    }

    /**
     * The table value of a list of text.
     *
     * @param items the entries; blank ones are left out, the others stripped
     * @return one line of YAML
     */
    public static @NotNull String list(@NotNull List<String> items) {
        return line(clean(items));
    }

    /**
     * The table value of text keys to lists of text.
     *
     * @param groups each key and its entries; blank entries are left out, the others stripped
     * @return one line of YAML
     */
    public static @NotNull String groups(@NotNull Map<String, List<String>> groups) {
        Map<String, List<String>> cleaned = new LinkedHashMap<>();
        groups.forEach((key, items) -> cleaned.put(key, clean(items)));
        return line(cleaned);
    }

    /**
     * What an edit field shows for a value: text as it reads, anything else as its line of YAML.
     *
     * @param value one line of YAML from the table
     * @return the field's text
     */
    public static @NotNull String shown(@NotNull String value) {
        if (kind(value) == Kind.TEXT && parse(value) instanceof String text) {
            return text;
        }
        return value;
    }

    /**
     * The table value for what was typed into a value's field.
     *
     * @param kind  how the field was edited ({@link #kind} of the value it showed)
     * @param typed the field's text
     * @return one line of YAML, or empty when {@link Kind#YAML} text is not valid YAML
     */
    public static @NotNull Optional<String> typed(@NotNull Kind kind, @NotNull String typed) {
        return switch (kind) {
            case TEXT -> Optional.of(line(typed));
            case TOGGLE -> Optional.of(line(Boolean.parseBoolean(typed.strip())));
            case NUMBER, LIST, MAP, YAML -> normalized(typed);
        };
    }

    /**
     * The table value for a checkbox.
     *
     * @param ticked whether it is ticked
     * @return {@code true} or {@code false}
     */
    public static @NotNull String toggle(boolean ticked) {
        return line(ticked);
    }

    /**
     * A value written the way {@link #export} writes it, so two spellings of one value compare equal.
     *
     * @param value one line of YAML
     * @return the same value as {@link #export} writes it, or empty when it is not valid YAML
     */
    public static @NotNull Optional<String> normalized(@NotNull String value) {
        try {
            return Optional.of(line(parse(value)));
        } catch (YAMLException e) {
            return Optional.empty();
        }
    }

    /**
     * Writes a value map as a YAML document, for the cache file.
     *
     * @param values key to one line of YAML
     * @return the document
     */
    static @NotNull String document(@NotNull Map<String, String> values) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setSplitLines(false);
        return dumper(options).dump(new LinkedHashMap<>(values));
    }

    /**
     * Reads a value map written by {@link #document}.
     *
     * @param text the document
     * @return key to one line of YAML
     * @throws YAMLException when the text is not YAML or not a map
     */
    static @NotNull SequencedMap<String, String> values(@NotNull String text) {
        Object root = loader().load(text);
        if (!(root instanceof Map<?, ?> map)) {
            throw new YAMLException("expected a map of keys to values");
        }
        SequencedMap<String, String> values = new LinkedHashMap<>();
        map.forEach((key, value) -> values.put(String.valueOf(key), String.valueOf(value)));
        return values;
    }

    private static @NotNull Optional<Target> target(@NotNull Map<String, Object> configTree,
            @NotNull Map<String, Object> commandsTree, @NotNull String key) {
        String section = sectionOf(key);
        if (section.length() == key.length()) {
            return Optional.empty();
        }
        String leaf = key.substring(section.length() + 1);
        Map<String, Object> map;
        if (section.equals(COMMANDS_SECTION)) {
            map = commandsTree;
        } else if (CONFIG_SECTIONS.contains(section)) {
            map = section(configTree, section);
        } else {
            return Optional.empty();
        }
        return map.containsKey(leaf) ? Optional.of(new Target(map, leaf)) : Optional.empty();
    }

    @SuppressWarnings("unchecked")
    private static @NotNull Map<String, Object> section(@NotNull Map<String, Object> tree, @NotNull String name) {
        return tree.get(name) instanceof Map<?, ?> map ? (Map<String, Object>) map : new LinkedHashMap<>();
    }

    private static <T> @NotNull String write(@NotNull Class<T> type, @NotNull T value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new YamlConfigurationStore<>(type, properties()).write(value, out);
        return out.toString(StandardCharsets.UTF_8);
    }

    private static <T> @NotNull T read(@NotNull Class<T> type, @NotNull Map<String, Object> tree) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        byte[] text = dumper(options).dump(tree).getBytes(StandardCharsets.UTF_8);
        return new YamlConfigurationStore<>(type, properties()).read(new ByteArrayInputStream(text));
    }

    private static @NotNull YamlConfigurationProperties properties() {
        YamlConfigurationProperties.Builder<?> builder = YamlConfigurationProperties.newBuilder();
        HawkeyeConfigProvider.properties(builder, "");
        return builder.build();
    }

    @SuppressWarnings("unchecked")
    private static @NotNull Map<String, Object> tree(@NotNull String yaml) {
        Object root = loader().load(yaml);
        return root instanceof Map<?, ?> map ? (Map<String, Object>) map : new LinkedHashMap<>();
    }

    private static @Nullable Object parse(@NotNull String value) {
        return loader().load(value);
    }

    private static boolean texts(@NotNull List<?> list) {
        return list.stream().allMatch(String.class::isInstance);
    }

    private static @NotNull List<String> clean(@NotNull List<String> items) {
        return items.stream().map(String::strip).filter(item -> !item.isEmpty()).toList();
    }

    /** One line of YAML: flow style, never wrapped. */
    private static @NotNull String line(@Nullable Object value) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.FLOW);
        options.setSplitLines(false);
        options.setWidth(Integer.MAX_VALUE);
        return dumper(options).dump(value).strip();
    }

    /**
     * A dumper that quotes {@code ${NAME}} text: ConfigLib reads a plain {@code ${NAME}} as an environment variable
     * tag, which the files never use, so it must stay text.
     */
    private static @NotNull Yaml dumper(@NotNull DumperOptions options) {
        Yaml yaml = new Yaml(options);
        yaml.addImplicitResolver(EnvScalarConstructor.ENV_TAG, EnvScalarConstructor.ENV_FORMAT, "$");
        return yaml;
    }

    private static @NotNull Yaml loader() {
        return new Yaml(new SafeConstructor(new LoaderOptions()));
    }

    /** How a value is edited in game. */
    public enum Kind {
        /** A checkbox: {@code true} or {@code false}. */
        TOGGLE,
        /** Text, shown and typed as it reads. */
        TEXT,
        /** A number. */
        NUMBER,
        /** A list of text ({@link #items}). */
        LIST,
        /** Text keys to lists of text ({@link #groups(String)}). */
        MAP,
        /** Anything else, shown and typed as one line of YAML. */
        YAML
    }

    /** Where a key's value goes: the map of its section and the key inside it. */
    private record Target(@NotNull Map<String, Object> section, @NotNull String leaf) {
    }

    /** The outcome of {@link #apply}. */
    public sealed interface Decoded {

        /**
         * The values were read.
         *
         * @param config   the settings with the table's values
         * @param commands the aliases with the table's values
         */
        record Read(@NotNull HawkeyeConfig config, @NotNull CommandsConfig commands) implements Decoded {
        }

        /**
         * A value cannot be read.
         *
         * @param problems one message per value, naming its key
         */
        record Invalid(@NotNull List<String> problems) implements Decoded {

            /** Copies the list. */
            public Invalid {
                problems = List.copyOf(problems);
            }
        }
    }
}
