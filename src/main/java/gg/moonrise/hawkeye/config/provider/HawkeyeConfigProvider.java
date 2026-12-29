package gg.moonrise.hawkeye.config.provider;

import de.exlll.configlib.NameFormatters;
import de.exlll.configlib.YamlConfigurationProperties;
import gg.moonrise.engine.config.Configuration;
import gg.moonrise.engine.state.Reloadable;
import gg.moonrise.hawkeye.config.env.Environment;
import gg.moonrise.hawkeye.config.file.CommandsConfig;
import gg.moonrise.hawkeye.config.file.HawkeyeConfig;
import gg.moonrise.hawkeye.config.message.MessagesConfig;
import gg.moonrise.moss.spring.SpringComponent;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Owns the {@code config.yml}, {@code messages.yml} and {@code commands.yml} snapshot. The files are
 * read through the plugin-engine {@link Configuration} (ConfigLib), which writes every default on first
 * start and adds keys missing from an older file. A reload publishes every file or none: a file that
 * fails to load or validate keeps the previous snapshot. Validation checks that every environment variable the
 * credentials reference is set; a failure's reason never contains a credential ({@link ConfigFailures}).
 *
 * <p>With global settings active ({@link HawkeyeConfig#globalSettingsActive()}) the shared sections come from the
 * database instead ({@link GlobalSettingsCodec}): {@code core.service.settings.GlobalSettingsService} hands the
 * table's values to {@link #applyGlobal}, and the active snapshot is the files with those values in place. The last
 * values applied are kept in {@value #GLOBAL_CACHE_FILE} and used from startup until the database answers, so the
 * command aliases registered at startup are the shared ones too.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class HawkeyeConfigProvider implements Reloadable {

    /** The settings file inside the plugin folder. */
    public static final String CONFIG_FILE = "config.yml";

    /** The messages file inside the plugin folder. */
    public static final String MESSAGES_FILE = "messages.yml";

    /** The command aliases file inside the plugin folder. */
    public static final String COMMANDS_FILE = "commands.yml";

    /** The last global settings read from the database, used at startup until it answers. */
    public static final String GLOBAL_CACHE_FILE = "global-settings-cache.yml";

    /** Why a reload that the end of the plugin overtook failed. */
    public static final String STOPPING = "the plugin is shutting down";

    private static final String GLOBAL_CACHE_HEADER = """
            # Written by Hawkeye: the global settings last read from the database (config.yml global-settings),
            # used at startup until the database answers. Edit them with /hawkeye settings, not here.
            """;

    private static final String CONFIG_HEADER = """
            Hawkeye configuration. /hawkeye reload applies the logging, lookup, rollback, purge, archive,
            error-reports, disk-monitor, experimental, dev-mode and global-settings sections and the auto-update
            keys; server, storage, writer and network changes need a restart.
            Database and Redis credentials are best read from environment variables: ${NAME} in a value.
            """;

    private static final String MESSAGES_HEADER = """
            Hawkeye messages in MiniMessage format: https://docs.advntr.dev/minimessage/format
            /hawkeye reload applies changes.
            """;

    private static final String COMMANDS_HEADER = """
            Hawkeye command aliases. Commands are registered at startup: changes here need a restart.
            Permissions do not change: an alias needs the same permission as the command it names.
            """;

    private final @NotNull JavaPlugin plugin;
    private final @NotNull Environment environment;
    private final AtomicReference<Snapshot> current = new AtomicReference<>();
    /**
     * Held for a whole {@link #reloadConfig()}, so two of them neither write the same file at once nor publish older
     * values last. Taken before {@link #lock}, which so is never held while a file of the operator is read.
     */
    private final Object reloading = new Object();
    /** Guards every change of {@link #files}, {@link #global} and {@link #current}; reads take no lock. */
    private final Object lock = new Object();
    /** The files as last read successfully. */
    private volatile @Nullable Snapshot files;
    /** The global settings last applied, or null when none are. */
    private volatile @Nullable SequencedMap<String, String> global;

    /**
     * Reads the files at startup, then the global settings cache when global settings are active; broken files
     * leave the defaults active until a reload succeeds.
     */
    @PostConstruct
    public void load() {
        boolean read = true;
        if (reloadConfig() instanceof ReloadResult.Failed failed) {
            read = false;
            log.error("Using the default configuration: {}", failed.reason());
            synchronized (lock) {
                Snapshot defaults = new Snapshot(new HawkeyeConfig(), new MessagesConfig(), new CommandsConfig());
                files = defaults;
                current.compareAndSet(null, defaults);
            }
        }
        if (read) {
            // With the defaults, global settings read as off: the cache is kept for a start with valid files.
            loadGlobalCache();
        }
    }

    /**
     * The active settings.
     *
     * @return the settings last read successfully, or the defaults
     */
    public @NotNull HawkeyeConfig get() {
        return snapshot().config();
    }

    /**
     * The active messages.
     *
     * @return the messages last read successfully, or the defaults
     */
    public @NotNull MessagesConfig messages() {
        return snapshot().messages();
    }

    /**
     * The active command aliases. The command registry reads them once at startup.
     *
     * @return the aliases last read successfully, or the defaults
     */
    public @NotNull CommandsConfig commands() {
        return snapshot().commands();
    }

    /** Run by {@code PaperPlugin.reload()} for every {@link Reloadable} bean. */
    @Override
    public void reload() {
        if (reloadConfig() instanceof ReloadResult.Failed failed) {
            log.error("Keeping the previous configuration: {}", failed.reason());
        }
    }

    /**
     * Reads every file and, when all are valid, makes them the active snapshot. This reads and writes files on the
     * calling thread: on a running server ask {@code core.service.settings.ConfigReloadService} instead.
     *
     * @return whether the files were read, and which restart-only settings changed
     */
    public @NotNull ReloadResult reloadConfig() {
        return reloadConfig(() -> false);
    }

    /**
     * As {@link #reloadConfig()}, for a reload that may take longer than the plugin runs.
     *
     * @param stopped whether the plugin has stopped; asked last, so that nothing is published after it has
     * @return whether the files were read, and which restart-only settings changed
     */
    public @NotNull ReloadResult reloadConfig(@NotNull BooleanSupplier stopped) {
        synchronized (reloading) {
            return readAndPublish(stopped);
        }
    }

    private @NotNull ReloadResult readAndPublish(@NotNull BooleanSupplier stopped) {
        Path folder = plugin.getDataPath();
        try {
            HawkeyeConfig config = readConfig(folder);
            Configuration<MessagesConfig> messagesFile = Configuration.config(folder.resolve(MESSAGES_FILE).toFile(),
                    MessagesConfig.class, builder -> properties(builder, MESSAGES_HEADER));
            MessagesConfig messages = messagesFile.get();
            if (messages.replaceRetiredDefaults()) {
                messagesFile.save();
            }
            CommandsConfig commands = Configuration.config(folder.resolve(COMMANDS_FILE).toFile(),
                    CommandsConfig.class, builder -> properties(builder, COMMANDS_HEADER)).get();
            List<String> problems = config.problems(environment);
            if (!problems.isEmpty()) {
                return new ReloadResult.Failed(CONFIG_FILE + ": " + String.join("; ", problems));
            }
            List<String> commandProblems = commands.problems();
            if (!commandProblems.isEmpty()) {
                return new ReloadResult.Failed(COMMANDS_FILE + ": " + String.join("; ", commandProblems));
            }
            Snapshot read = new Snapshot(config, messages, commands);
            synchronized (lock) {
                if (stopped.getAsBoolean()) {
                    return new ReloadResult.Failed(STOPPING);
                }
                Snapshot previous = current.get();
                Snapshot next = withGlobal(read, global);
                List<String> restart = previous == null ? List.of() : restartOnly(previous, next);
                if (previous != null) {
                    // On the files too: a later global change composes the next snapshot from them.
                    config.retainTopology(previous.config());
                    next.config().retainTopology(previous.config());
                }
                files = read;
                current.set(next);
                if (!config.globalSettingsActive()) {
                    // Also when turned off after a start that could not read the files, which kept the cache.
                    deleteGlobalCache();
                }
                announceDevMode(previous, next);
                return new ReloadResult.Reloaded(restart);
            }
        } catch (IOException | RuntimeException e) {
            return new ReloadResult.Failed(ConfigFailures.reason(e));
        }
    }

    /**
     * Makes the database's global settings active in place of the shared sections of the files, when global
     * settings are active. Values that cannot be read or fail validation are refused as a whole and the previous
     * settings stay. Accepted values are written to {@value #GLOBAL_CACHE_FILE}.
     *
     * @param values the {@code setting} table: key to one line of YAML
     * @return what changed, or why the values were refused
     */
    public @NotNull GlobalResult applyGlobal(@NotNull Map<String, String> values) {
        synchronized (lock) {
            Snapshot base = filesSnapshot();
            if (!base.config().globalSettingsActive()) {
                return new GlobalResult.Rejected(List.of("global settings are off (config.yml global-settings)"));
            }
            if (values.equals(global)) {
                if (!Files.exists(plugin.getDataPath().resolve(GLOBAL_CACHE_FILE))) {
                    // Deleted by a reload that turned global settings off before a poll cleared them, then on.
                    writeGlobalCache(global);
                }
                return new GlobalResult.Unchanged();
            }
            return switch (decode(base, values)) {
                case GlobalSettingsCodec.Decoded.Invalid invalid -> new GlobalResult.Rejected(invalid.problems());
                case GlobalSettingsCodec.Decoded.Read read -> {
                    global = new LinkedHashMap<>(values);
                    writeGlobalCache(global);
                    yield publish(new Snapshot(read.config(), base.messages(), read.commands()));
                }
            };
        }
    }

    /**
     * Stops using the database's global settings: the files' values of the shared sections are active again, and
     * {@value #GLOBAL_CACHE_FILE} is deleted.
     *
     * @return what changed; {@link GlobalResult.Unchanged} when no global settings were active
     */
    public @NotNull GlobalResult clearGlobal() {
        synchronized (lock) {
            if (global == null) {
                return new GlobalResult.Unchanged();
            }
            global = null;
            deleteGlobalCache();
            return publish(filesSnapshot());
        }
    }

    /**
     * Checks edits of the global settings before they are written to the database: the table as it will be after
     * the write must be usable, except a key the edits leave alone that cannot be used now. That key is checked at
     * its active value, which takes its place while it is broken, so each section of a table with several broken
     * keys (in other sections, or hidden behind a first refusal) can still be saved and repaired on its own.
     *
     * @param table the table as last read: key to one line of YAML (a key it lacks keeps its active value)
     * @param edits key to one line of YAML, written over the table
     * @return one message per problem, empty when the edited table is valid
     */
    public @NotNull List<String> checkGlobal(@NotNull Map<String, String> table, @NotNull Map<String, String> edits) {
        Snapshot base = filesSnapshot();
        Snapshot active = snapshot();
        Map<String, String> activeValues = active.globalValues();
        Map<String, String> values = new LinkedHashMap<>(activeValues);
        values.putAll(table);
        values.putAll(edits);
        while (decode(base, values) instanceof GlobalSettingsCodec.Decoded.Invalid invalid) {
            // Each pass puts at least one key back to its active value, which it never leaves: this ends.
            List<String> untouched = values.keySet().stream()
                    .filter(key -> !edits.containsKey(key) && activeValues.containsKey(key)
                            && !values.get(key).equals(activeValues.get(key))
                            && invalid.problems().stream().anyMatch(problem -> GlobalSettingsCodec.names(problem, key)))
                    .toList();
            if (untouched.isEmpty()) {
                return invalid.problems();
            }
            untouched.forEach(key -> values.put(key, activeValues.get(key)));
        }
        return List.of();
    }

    /**
     * The shared keys as the files hold them: what a server writes into an empty {@code setting} table.
     *
     * @return key to one line of YAML, unmodifiable
     */
    public @NotNull SequencedMap<String, String> fileGlobalValues() {
        return filesSnapshot().globalValues();
    }

    /**
     * The shared keys as they are active now: the database's values while global settings are applied, else the
     * files'.
     *
     * @return key to one line of YAML, unmodifiable
     */
    public @NotNull SequencedMap<String, String> activeGlobalValues() {
        return snapshot().globalValues();
    }

    /**
     * Whether the database's global settings are what is active now.
     *
     * @return {@code true} once values from the table (or its cache) were applied, until they are cleared
     */
    public boolean globalApplied() {
        return global != null && filesSnapshot().config().globalSettingsActive();
    }

    /** The files with the global settings in place, or the files alone when none apply or they are not valid. */
    private @NotNull Snapshot withGlobal(@NotNull Snapshot read, @Nullable Map<String, String> values) {
        if (values == null || !read.config().globalSettingsActive()) {
            return read;
        }
        return switch (decode(read, values)) {
            case GlobalSettingsCodec.Decoded.Read decoded ->
                    new Snapshot(decoded.config(), read.messages(), decoded.commands());
            case GlobalSettingsCodec.Decoded.Invalid invalid -> {
                log.error("Not using the global settings with these files: {}", String.join("; ",
                        invalid.problems()));
                yield read;
            }
        };
    }

    /** Reads the values over the files and validates the result as a reload would. */
    private @NotNull GlobalSettingsCodec.Decoded decode(@NotNull Snapshot base, @NotNull Map<String, String> values) {
        GlobalSettingsCodec.Decoded decoded = GlobalSettingsCodec.apply(base.config(), base.commands(), values);
        if (decoded instanceof GlobalSettingsCodec.Decoded.Read read) {
            List<String> problems = new ArrayList<>(read.config().problems(environment));
            // Named as the table names the keys (commands.root-aliases), so the editor can tell which key is broken.
            read.commands().problems().forEach(problem -> problems.add(GlobalSettingsCodec.COMMANDS_SECTION + "."
                    + problem));
            if (!problems.isEmpty()) {
                return new GlobalSettingsCodec.Decoded.Invalid(problems);
            }
        }
        return decoded;
    }

    /** Makes a snapshot active and says which shared keys changed. Call holding {@link #lock}. */
    private @NotNull GlobalResult publish(@NotNull Snapshot next) {
        Snapshot previous = current.getAndSet(next);
        announceDevMode(previous, next);
        if (previous == null) {
            return new GlobalResult.Applied(List.of(), List.of());
        }
        Map<String, String> before = previous.globalValues();
        List<String> changed = new ArrayList<>();
        next.globalValues().forEach((key, value) -> {
            if (!value.equals(before.get(key))) {
                changed.add(key);
            }
        });
        List<String> restart = previous.commands().equals(next.commands()) ? List.of() : List.of(COMMANDS_FILE);
        return new GlobalResult.Applied(changed, restart);
    }

    private static void announceDevMode(@Nullable Snapshot previous, @NotNull Snapshot next) {
        if (next.config().devMode().enabled() && (previous == null || !previous.config().devMode().enabled())) {
            // INFO, never WARN: the error log files every WARN as a problem waiting for review.
            log.info("Dev mode is on (dev-mode.enabled): /hawkeye dev can write fake history into "
                    + "this database. It is for developing Hawkeye, never for a real server.");
        }
    }

    private void loadGlobalCache() {
        Path cache = plugin.getDataPath().resolve(GLOBAL_CACHE_FILE);
        if (!get().globalSettingsActive()) {
            // Turned off while the server was stopped: values cached before are stale by the time it is turned on.
            deleteGlobalCache();
            return;
        }
        if (!Files.isRegularFile(cache)) {
            return;
        }
        try {
            switch (applyGlobal(GlobalSettingsCodec.values(Files.readString(cache, StandardCharsets.UTF_8)))) {
                case GlobalResult.Applied applied ->
                        log.info("Using the global settings cached from the database until it answers");
                case GlobalResult.Unchanged unchanged -> {
                    // Nothing to apply.
                }
                case GlobalResult.Rejected rejected -> log.warn("Not using {}: {}", GLOBAL_CACHE_FILE,
                        String.join("; ", rejected.problems()));
            }
        } catch (IOException | YAMLException e) {
            log.warn("Could not read {}: {}", GLOBAL_CACHE_FILE, ConfigFailures.reason(e));
        }
    }

    private void writeGlobalCache(@NotNull Map<String, String> values) {
        try {
            Path folder = plugin.getDataPath();
            Files.createDirectories(folder);
            Path temporary = folder.resolve(GLOBAL_CACHE_FILE + ".tmp");
            Files.writeString(temporary, GLOBAL_CACHE_HEADER + GlobalSettingsCodec.document(values),
                    StandardCharsets.UTF_8);
            Files.move(temporary, folder.resolve(GLOBAL_CACHE_FILE), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.warn("Could not write {}: {}", GLOBAL_CACHE_FILE, e.getMessage());
        }
    }

    private void deleteGlobalCache() {
        try {
            Files.deleteIfExists(plugin.getDataPath().resolve(GLOBAL_CACHE_FILE));
        } catch (IOException e) {
            log.warn("Could not delete {}: {}", GLOBAL_CACHE_FILE, e.getMessage());
        }
    }

    private @NotNull Snapshot filesSnapshot() {
        return Objects.requireNonNull(files, "the configuration is read in @PostConstruct");
    }

    private @NotNull Snapshot snapshot() {
        return Objects.requireNonNull(current.get(), "the configuration is read in @PostConstruct");
    }

    /**
     * Reads {@code config.yml} as {@link #reloadConfig()} does (writing defaults and missing keys back), without
     * validating it. The error log reads its webhook this way before the Spring context exists, so a context that
     * fails to start still reaches the webhook.
     *
     * @param folder the plugin folder
     * @return the settings in the file
     * @throws IOException      when the folder cannot be created
     * @throws RuntimeException when the file is not valid YAML or holds a wrong type (ConfigLib's exceptions;
     *                          their messages may quote the file, so give them to {@link ConfigFailures})
     */
    public static @NotNull HawkeyeConfig readConfig(@NotNull Path folder) throws IOException {
        Files.createDirectories(folder);
        return Configuration.config(folder.resolve(CONFIG_FILE).toFile(), HawkeyeConfig.class,
                builder -> properties(builder, CONFIG_HEADER)).get();
    }

    private static @NotNull List<String> restartOnly(@NotNull Snapshot previous, @NotNull Snapshot next) {
        HawkeyeConfig before = previous.config();
        HawkeyeConfig after = next.config();
        List<String> changed = new ArrayList<>();
        if (!before.server().equals(after.server())) {
            changed.add("server");
        }
        if (!before.storage().equals(after.storage())) {
            changed.add("storage");
        }
        if (!before.writer().equals(after.writer())) {
            changed.add("writer");
        }
        if (!before.network().equals(after.network())) {
            changed.add("network");
        }
        if (!previous.commands().equals(next.commands())) {
            changed.add(COMMANDS_FILE);
        }
        return changed;
    }

    static @NotNull YamlConfigurationProperties.Builder<?> properties(
            @NotNull YamlConfigurationProperties.Builder<?> builder, @NotNull String header) {
        builder.setNameFormatter(NameFormatters.LOWER_KEBAB_CASE);
        builder.inputNulls(true);
        builder.outputNulls(false);
        builder.header(header);
        return builder;
    }

    /** One published state of the files. Nothing changes its shared sections once it is made. */
    @RequiredArgsConstructor
    @Getter
    @Accessors(fluent = true)
    private static final class Snapshot {

        private final @NotNull HawkeyeConfig config;
        private final @NotNull MessagesConfig messages;
        private final @NotNull CommandsConfig commands;
        /** Written when first asked for, which a server without global settings never does. */
        @Getter(AccessLevel.NONE)
        private volatile @Nullable SequencedMap<String, String> globalValues;

        /** The shared keys as {@link GlobalSettingsCodec#export} writes them, which takes some milliseconds. */
        private @NotNull SequencedMap<String, String> globalValues() {
            SequencedMap<String, String> values = globalValues;
            if (values == null) {
                values = Collections.unmodifiableSequencedMap(GlobalSettingsCodec.export(config, commands));
                globalValues = values;
            }
            return values;
        }
    }
}
