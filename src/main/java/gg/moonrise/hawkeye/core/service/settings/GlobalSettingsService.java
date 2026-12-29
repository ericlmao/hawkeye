package gg.moonrise.hawkeye.core.service.settings;

import gg.moonrise.hawkeye.config.file.HawkeyeConfig;
import gg.moonrise.hawkeye.config.provider.GlobalResult;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.repository.settings.SettingRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.moss.spring.Disableable;
import gg.moonrise.moss.spring.Enableable;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Keeps this server's shared settings in step with the database's {@code setting} table while global settings are
 * active (config.yml {@code global-settings}). Every {@code global-settings.poll-seconds}, on the maintenance thread,
 * it reads the table, adds the keys it lacks from this server's files (so the first server fills an empty table, and a
 * key added by an update joins with the file's value), and hands the rows to {@link HawkeyeConfigProvider#applyGlobal}.
 * Values that cannot be used are logged once and the previous settings stay. When global settings are turned off it
 * makes the files active again. Edits from {@code /hawkeye settings} go through {@link #save}.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class GlobalSettingsService implements Enableable, Disableable {

    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull StorageManager storage;
    private final @NotNull SettingRepository settings;
    private final @NotNull HawkeyeExecutors executors;
    private final @NotNull Clock clock;

    private volatile ScheduledFuture<?> next;
    private volatile boolean stopped;
    private volatile boolean warnedSqlite;
    private volatile List<String> problems = List.of();
    private volatile Map<String, String> table = Map.of();
    private volatile String pollFailure = "";

    @Override
    public void onEnable() {
        schedule(0);
    }

    @Override
    public void onDisable() {
        stopped = true;
        ScheduledFuture<?> scheduled = next;
        if (scheduled != null) {
            scheduled.cancel(false);
        }
    }

    /**
     * Where the shared settings come from now.
     *
     * @return the status
     */
    public @NotNull GlobalSettingsStatus status() {
        HawkeyeConfig config = configProvider.get();
        if (!config.globalSettings().enabled()) {
            return GlobalSettingsStatus.OFF;
        }
        if (!config.globalSettingsActive()) {
            return GlobalSettingsStatus.NEEDS_DATABASE_SERVER;
        }
        return configProvider.globalApplied() && storage.readyNow().isPresent() ? GlobalSettingsStatus.ACTIVE
                : GlobalSettingsStatus.CONNECTING;
    }

    /**
     * Why the table's values were last refused, while they are.
     *
     * @return one message per problem; empty when the table's values are in use
     */
    public @NotNull List<String> problems() {
        return problems;
    }

    /**
     * Writes edited values to the table and applies them here, on the maintenance thread. The edits are checked over
     * the table as last read first; nothing is written when the table would then not be usable.
     *
     * @param edits  key to one line of YAML ({@code config.provider.GlobalSettingsCodec})
     * @param editor who edits (a player's name), stored with each row
     * @return the outcome; never completes exceptionally
     */
    public @NotNull CompletableFuture<SettingsSaveOutcome> save(@NotNull Map<String, String> edits,
            @NotNull String editor) {
        Map<String, String> copy = Collections.unmodifiableMap(new LinkedHashMap<>(edits));
        CompletableFuture<SettingsSaveOutcome> outcome = new CompletableFuture<>();
        try {
            executors.maintenance().execute(() -> {
                try {
                    outcome.complete(saveNow(copy, editor));
                } catch (RuntimeException e) {
                    log.warn("Could not save the global settings", e);
                    outcome.complete(new SettingsSaveOutcome.Failed(reason(e)));
                }
            });
        } catch (RejectedExecutionException e) {
            outcome.complete(new SettingsSaveOutcome.Failed("the plugin is shutting down"));
        }
        return outcome;
    }

    /**
     * Reads the table once and applies it. Runs on the maintenance thread.
     *
     * @return what changed; {@link GlobalResult.Unchanged} when global settings are not active or the database is
     *         not connected
     * @throws SQLException when the table cannot be read or filled
     */
    @NotNull GlobalResult sync() throws SQLException {
        HawkeyeConfig config = configProvider.get();
        if (!config.globalSettingsActive()) {
            if (config.globalSettings().enabled() && !warnedSqlite) {
                warnedSqlite = true;
                log.warn("global-settings.enabled is on, but the storage is SQLite: global settings need a MYSQL, "
                        + "MARIADB or POSTGRESQL storage, so config.yml and commands.yml are used");
            }
            problems = List.of();
            table = Map.of();
            GlobalResult cleared = configProvider.clearGlobal();
            if (cleared instanceof GlobalResult.Applied) {
                log.info("Global settings are off: using config.yml and commands.yml");
            }
            return cleared;
        }
        Optional<StorageState.Ready> ready = storage.readyNow();
        if (ready.isEmpty()) {
            return new GlobalResult.Unchanged();
        }
        Database database = ready.get().home().database().housekeeping();
        String server = config.server().name();
        SequencedMap<String, String> rows = database.read(connection -> settings.all(connection, database.sql()));
        Map<String, String> missing = new LinkedHashMap<>();
        configProvider.fileGlobalValues().forEach((key, value) -> {
            if (!rows.containsKey(key)) {
                missing.put(key, value);
            }
        });
        if (!missing.isEmpty()) {
            database.transaction(connection -> {
                settings.addMissing(connection, database.sql(), missing, clock.millis(), server);
                return null;
            });
            log.info("Added {} key(s) from this server's files to the global settings table", missing.size());
            rows.clear();
            rows.putAll(database.read(connection -> settings.all(connection, database.sql())));
        }
        table = Collections.unmodifiableMap(new LinkedHashMap<>(rows));
        GlobalResult result = configProvider.applyGlobal(rows);
        report(result);
        return result;
    }

    private @NotNull SettingsSaveOutcome saveNow(@NotNull Map<String, String> edits, @NotNull String editor) {
        GlobalSettingsStatus status = status();
        Optional<StorageState.Ready> ready = storage.readyNow();
        if (status == GlobalSettingsStatus.OFF || status == GlobalSettingsStatus.NEEDS_DATABASE_SERVER
                || ready.isEmpty()) {
            return new SettingsSaveOutcome.Unavailable(status == GlobalSettingsStatus.ACTIVE
                    ? GlobalSettingsStatus.CONNECTING : status);
        }
        List<String> refused = configProvider.checkGlobal(table, edits);
        if (!refused.isEmpty()) {
            return new SettingsSaveOutcome.Rejected(refused);
        }
        Database database = ready.get().home().database().housekeeping();
        try {
            database.transaction(connection -> {
                settings.save(connection, database.sql(), edits, clock.millis(), editor);
                return null;
            });
        } catch (SQLException e) {
            log.warn("Could not save the global settings: {}", reason(e));
            return new SettingsSaveOutcome.Failed(reason(e));
        }
        log.info("{} changed the global settings: {}", editor, String.join(", ", edits.keySet()));
        List<String> written = List.copyOf(edits.keySet());
        try {
            return switch (sync()) {
                case GlobalResult.Applied applied -> new SettingsSaveOutcome.Saved(written, applied.restartRequired());
                case GlobalResult.Unchanged unchanged -> new SettingsSaveOutcome.Saved(written, List.of());
                // Written: another key of the table is still broken (checkGlobal let the save past it), or another
                // server broke one since the last read. The editor shows the table's problems with every screen.
                case GlobalResult.Rejected rejected -> new SettingsSaveOutcome.Saved(written, List.of());
            };
        } catch (SQLException | RuntimeException e) {
            // Written; the next poll applies it.
            log.debug("Could not read the global settings back after a save", e);
            return new SettingsSaveOutcome.Saved(written, List.of());
        }
    }

    private void report(@NotNull GlobalResult result) {
        switch (result) {
            case GlobalResult.Applied applied -> {
                problems = List.of();
                if (!applied.changed().isEmpty()) {
                    log.info("Global settings applied from the database: {}", String.join(", ", applied.changed()));
                }
                if (!applied.restartRequired().isEmpty()) {
                    log.info("Global settings of {} changed: they apply after a restart",
                            String.join(", ", applied.restartRequired()));
                }
            }
            case GlobalResult.Unchanged unchanged -> problems = List.of();
            case GlobalResult.Rejected rejected -> {
                if (!rejected.problems().equals(problems)) {
                    log.warn("The global settings in the database cannot be used, keeping the previous settings: {}",
                            String.join("; ", rejected.problems()));
                }
                problems = rejected.problems();
            }
        }
    }

    private void poll() {
        try {
            sync();
            pollFailure = "";
        } catch (SQLException | RuntimeException e) {
            String reason = reason(e);
            if (!reason.equals(pollFailure)) {
                log.warn("Could not read the global settings table: {}", reason);
            }
            pollFailure = reason;
        } finally {
            schedule(configProvider.get().globalSettings().pollSeconds());
        }
    }

    private void schedule(long delaySeconds) {
        if (stopped) {
            return;
        }
        try {
            next = executors.maintenance().schedule(this::poll, delaySeconds, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            log.debug("Not polling the global settings: the plugin is shutting down");
        }
    }

    private static @NotNull String reason(@NotNull Exception e) {
        return Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
    }
}
