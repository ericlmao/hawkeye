package gg.moonrise.hawkeye.config.file;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import gg.moonrise.hawkeye.config.env.Environment;
import gg.moonrise.hawkeye.entity.update.UpdateType;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.NotNull;

/**
 * The {@code config.yml} model. ConfigLib derives every key from the component name in lower kebab
 * case ({@code flushIntervalMillis} is {@code flush-interval-millis}), so renaming or reordering a
 * component changes the operator's file: treat it as a data migration. Player-facing text lives in
 * {@code messages.yml} ({@code config.message.MessagesConfig}).
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode
@ToString
@Configuration
public final class HawkeyeConfig {

    @Comment("This server's identity. Every server that shares a database needs its own name.")
    private ServerSettings server = new ServerSettings();

    @Comment({"The home database: this server writes here. SQLITE needs no setup; MYSQL, MARIADB and",
            "POSTGRESQL let several servers share one database."})
    private StorageSettings storage = new StorageSettings();

    @Comment("The write queue between the game threads and the database.")
    private WriterSettings writer = new WriterSettings();

    @Comment("What is recorded. Every switch takes effect on /hawkeye reload.")
    private LoggingSettings logging = new LoggingSettings();

    @Comment("Lookups (/hawkeye lookup) and the inspector (/hawkeye inspect).")
    private LookupSettings lookup = new LookupSettings();

    @Comment("Rollback, restore and preview.")
    private RollbackSettings rollback = new RollbackSettings();

    @Comment("Deleting old data, by hand (/hawkeye purge) and automatically.")
    private PurgeSettings purge = new PurgeSettings();

    @Comment("Multi-server: other shards to read and the bus for network jobs.")
    private NetworkSettings network = new NetworkSettings();

    @Comment("The packed archive for old events.")
    private ArchiveSettings archive = new ArchiveSettings();

    @Comment({"Error and crash files (plugins/Hawkeye/errors and crash): a Discord webhook and the notice staff get",
            "on join. Every key takes effect on /hawkeye reload."})
    private ErrorReportSettings errorReports = new ErrorReportSettings();

    @Comment({"The disk the home database is on: tells staff, and a Discord webhook if set, before it is full. Every",
            "key takes effect on /hawkeye reload."})
    private DiskMonitorSettings diskMonitor = new DiskMonitorSettings();

    @Comment({"Features still being tried out: off by default, and they may change or go away in any release.",
            "Every switch takes effect on /hawkeye reload."})
    private ExperimentalSettings experimental = new ExperimentalSettings();

    @Comment({"Dev mode is made for developing Hawkeye itself: experimenting with storage, baking fake data to try",
            "lookups, rollbacks and the archive at scale, and other experiments. It is not meant to be used on any",
            "real server, for any purpose. Leave it off. Takes effect on /hawkeye reload."})
    private DevModeSettings devMode = new DevModeSettings();

    @Comment({"Global settings: share the logging, lookup, rollback, purge, archive, error-reports, disk-monitor,",
            "experimental and dev-mode sections and commands.yml between every server of a MYSQL, MARIADB or POSTGRESQL database."})
    private GlobalSettings globalSettings = new GlobalSettings();

    @Comment({"Keep Hawkeye up to date: at startup and every 30 minutes the newest build is compared with the running",
            "one. A newer jar goes to plugins/update and the server installs it at its next restart. The same or an",
            "older one is never downloaded. Takes effect on /hawkeye reload."})
    private boolean autoUpdate = false;

    @Comment({"What auto-update takes: release (the latest GitHub release, no pre-releases) or dev (the latest build",
            "of the main branch on ci.moonrise.gg that passed its tests). Use dev on test servers only."})
    @Getter(AccessLevel.NONE)
    private String autoUpdateType = "release";

    /** Keep the running registration, bus and ownership rules together until the next start. */
    public void retainTopology(@NotNull HawkeyeConfig active) {
        server = active.server();
        network = active.network();
    }

    /**
     * Problems that make this configuration unusable, an unset environment variable among them.
     *
     * @param environment where {@code ${NAME}} references are looked up
     * @return one message per problem; empty when the configuration is valid
     */
    public @NotNull List<String> problems(@NotNull Environment environment) {
        List<String> problems = new ArrayList<>();
        problems.addAll(server.problems());
        problems.addAll(storage.problems("storage", environment));
        problems.addAll(writer.problems());
        problems.addAll(logging.problems());
        problems.addAll(lookup.problems());
        problems.addAll(rollback.problems());
        problems.addAll(purge.problems());
        problems.addAll(network.problems(environment));
        for (ZoneSettings zone : network.zones()) {
            if (zone.server().equals(server.name()) && !zone.scope().equals(server.effectiveWorldScope())) {
                problems.add("network.zones assigns this server outside its world scope");
            }
        }
        problems.addAll(archive.problems());
        problems.addAll(errorReports.problems(environment));
        problems.addAll(diskMonitor.problems(environment));
        problems.addAll(globalSettings.problems());
        if (UpdateType.parse(autoUpdateType).isEmpty()) {
            problems.add("auto-update-type must be release or dev");
        }
        return problems;
    }

    /**
     * Which builds {@code auto-update} takes. Validation ({@link #problems}) makes sure it names a type.
     *
     * @return the type, {@link UpdateType#RELEASE} when the setting names none
     */
    public @NotNull UpdateType autoUpdateType() {
        return UpdateType.parse(autoUpdateType).orElse(UpdateType.RELEASE);
    }

    /**
     * Whether the shared sections come from the database: global settings are on and the home storage is a database
     * server. On SQLite the switch is ignored, since no other server can share the file.
     *
     * @return {@code true} when {@code global-settings.enabled} is on with a MYSQL, MARIADB or POSTGRESQL storage
     */
    public boolean globalSettingsActive() {
        return globalSettings.enabled() && storage.type() != StorageType.SQLITE;
    }
}
