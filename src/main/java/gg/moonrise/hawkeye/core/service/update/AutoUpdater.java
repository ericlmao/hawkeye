package gg.moonrise.hawkeye.core.service.update;

import gg.moonrise.hawkeye.config.file.HawkeyeConfig;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.update.PluginJars;
import gg.moonrise.hawkeye.core.update.UpdateFeed;
import gg.moonrise.hawkeye.entity.update.BuildInfo;
import gg.moonrise.hawkeye.entity.update.PublishedBuild;
import gg.moonrise.hawkeye.entity.update.UpdateType;
import gg.moonrise.hawkeye.util.log.LogMarkers;
import gg.moonrise.moss.spring.Disableable;
import gg.moonrise.moss.spring.Enableable;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.IOException;
import java.lang.module.ModuleDescriptor;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * {@code auto-update}: at startup and then every {@link #INTERVAL} it compares the newest build of
 * {@code auto-update-type} with the running one and puts a newer jar into the server's update folder, which the
 * server installs at its next start. The running plugin is never touched. All of it happens on one thread of its
 * own, because a slow download must not hold up the heartbeats on the maintenance thread. That thread looks at the
 * settings every minute, so {@code /hawkeye reload} takes effect without waiting for the next check. It also takes a
 * jar it put there back out when updates are turned off or another type is chosen, because the server would install
 * it all the same.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class AutoUpdater implements Enableable, Disableable {

    /** The time between two checks. */
    public static final Duration INTERVAL = Duration.ofMinutes(30);

    private final @NotNull JavaPlugin plugin;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull UpdateFeed feed;
    private final @NotNull PluginJars jars;
    private final @NotNull Clock clock;
    private final ScheduledExecutorService thread =
            Executors.newSingleThreadScheduledExecutor(HawkeyeExecutors.threads("Hawkeye-Update"));

    // Only the update thread uses these, and onDisable once it has ended.
    /** The type last checked, null while updates are off. */
    private @Nullable UpdateType checked;
    private long checkedAt;
    /** The jar this updater put into the update folder. The next start installs it, so this run is all that counts. */
    private @Nullable Path waiting;
    /** The last thing said about updates that did not happen, so it is not repeated every half hour. */
    private @Nullable String said;

    @Override
    public void onEnable() {
        thread.scheduleWithFixedDelay(this::tick, 0, 1, TimeUnit.MINUTES);
    }

    @Override
    public void onDisable() {
        thread.shutdownNow();
        try {
            // The download stops at once; its file must be gone before the plugin's classes are.
            if (thread.awaitTermination(2, TimeUnit.SECONDS)) {
                // The settings may have changed since the last look, and the next start installs what is there.
                withdrawUnwanted(configProvider.get());
            } else {
                log.debug("The update check is still stopping");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Checks when a check is due: updates were just turned on, the type changed or {@link #INTERVAL} has passed.
     *
     * @return what the check did, empty when none was due
     */
    @NotNull Optional<UpdateResult> tick() {
        HawkeyeConfig config = configProvider.get();
        withdrawUnwanted(config);
        if (!config.autoUpdate()) {
            checked = null;
            return Optional.empty();
        }
        UpdateType type = config.autoUpdateType();
        long now = clock.millis();
        if (type == checked && Math.abs(now - checkedAt) < INTERVAL.toMillis()) {
            return Optional.empty();
        }
        checked = type;
        checkedAt = now;
        try {
            UpdateResult result = check(type);
            report(type, result);
            return Optional.of(result);
        } catch (InterruptedException e) {
            // The plugin is being disabled.
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private @NotNull UpdateResult check(@NotNull UpdateType type) throws InterruptedException {
        try {
            Optional<Path> folder = jars.updateFolder();
            if (folder.isEmpty()) {
                return new UpdateResult.Failed("settings.update-folder in bukkit.yml names no folder of its own");
            }
            Optional<BuildInfo> running = jars.running();
            if (running.isEmpty()) {
                return new UpdateResult.Failed("the running jar does not say which build it is");
            }
            Optional<PublishedBuild> latest = feed.latest(type);
            if (latest.isEmpty()) {
                return new UpdateResult.NothingPublished();
            }
            return update(type, folder.get(), running.get(), latest.get());
        } catch (IOException | RuntimeException e) {
            log.debug("The update check failed", e);
            // The message of a file system's exception is only the path.
            return new UpdateResult.Failed(e.getMessage() == null || e instanceof FileSystemException ? e.toString()
                    : e.getMessage());
        }
    }

    private @NotNull UpdateResult update(@NotNull UpdateType type, @NotNull Path folder, @NotNull BuildInfo running,
            @NotNull PublishedBuild latest) throws IOException, InterruptedException {
        BuildInfo build = latest.build();
        if (!build.isNewerThan(running)) {
            return new UpdateResult.UpToDate(build.version());
        }
        if (jars.holds(folder, build)) {
            return new UpdateResult.AlreadyWaiting(build.version());
        }
        String minecraft = plugin.getServer().getMinecraftVersion();
        if (ModuleDescriptor.Version.parse(build.minecraft())
                .compareTo(ModuleDescriptor.Version.parse(minecraft)) > 0) {
            return new UpdateResult.Unsupported(build.version(), "Minecraft " + build.minecraft());
        }
        if (build.java() > Runtime.version().feature()) {
            return new UpdateResult.Unsupported(build.version(), "Java " + build.java());
        }
        Path download = jars.downloadFile(folder);
        try {
            feed.download(type, build, download);
            waiting = jars.install(download, latest, folder);
            return new UpdateResult.Downloaded(build.version(), waiting);
        } finally {
            Files.deleteIfExists(download);
        }
    }

    /** Takes the jar this updater downloaded back out, unless updates are still on for the type it came from. */
    private void withdrawUnwanted(@NotNull HawkeyeConfig config) {
        Path jar = waiting;
        if (jar == null || config.autoUpdate() && config.autoUpdateType() == checked) {
            return;
        }
        waiting = null;
        try {
            if (Files.deleteIfExists(jar)) {
                log.info("Removed {}: auto-update is off or takes other builds now", jar);
            }
        } catch (IOException e) {
            log.warn(LogMarkers.REPORTED, "Could not remove {}, so the server installs it at its next restart: {}", jar,
                    e.toString());
        }
    }

    private void report(@NotNull UpdateType type, @NotNull UpdateResult result) {
        String name = type.name().toLowerCase(Locale.ROOT);
        switch (result) {
            case UpdateResult.UpToDate upToDate -> {
                said = null;
                log.debug("Hawkeye is up to date: the newest {} build is {}", name, upToDate.version());
            }
            case UpdateResult.AlreadyWaiting waiting -> {
                said = null;
                log.debug("Hawkeye {} already waits for a restart", waiting.version());
            }
            case UpdateResult.Downloaded downloaded -> {
                said = null;
                log.info("Downloaded Hawkeye {} to {}: the server installs it at its next restart",
                        downloaded.version(), downloaded.jar());
            }
            case UpdateResult.Unsupported unsupported -> {
                if (isNew(unsupported.version() + unsupported.needs())) {
                    log.info("Not updating to Hawkeye {}: it needs {} or newer", unsupported.version(),
                            unsupported.needs());
                }
            }
            case UpdateResult.NothingPublished nothing -> {
                if (isNew(name)) {
                    log.info("No {} build of Hawkeye is published for updates yet", name);
                }
            }
            case UpdateResult.Failed failed -> {
                // Marked, so an unreachable site is no error file and no webhook message.
                if (isNew(failed.reason())) {
                    log.warn(LogMarkers.REPORTED, "Could not update Hawkeye: {}. The next check is in {} minutes",
                            failed.reason(), INTERVAL.toMinutes());
                }
            }
        }
    }

    private boolean isNew(@NotNull String message) {
        boolean repeated = message.equals(said);
        said = message;
        return !repeated;
    }
}
