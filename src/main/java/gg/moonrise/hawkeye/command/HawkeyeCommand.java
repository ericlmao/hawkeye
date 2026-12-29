package gg.moonrise.hawkeye.command;

import gg.moonrise.engine.message.Message;
import gg.moonrise.engine.paper.command.PaperCommand;
import gg.moonrise.hawkeye.config.message.GeneralMessages;
import gg.moonrise.hawkeye.config.message.StatusMessages;
import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.config.provider.ReloadResult;
import gg.moonrise.hawkeye.core.service.disk.DiskStatus;
import gg.moonrise.hawkeye.core.service.settings.ConfigReloadService;
import gg.moonrise.hawkeye.core.service.status.StatusService;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.entity.disk.DiskReading;
import gg.moonrise.hawkeye.entity.storage.ArchiverStatus;
import gg.moonrise.hawkeye.entity.storage.SaveFailure;
import gg.moonrise.hawkeye.ui.disk.DiskNotices;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.text.ByteSizes;
import gg.moonrise.hawkeye.util.text.Durations;
import gg.moonrise.moss.spring.SpringComponent;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.incendo.cloud.annotations.Command;
import org.incendo.cloud.annotations.CommandDescription;
import org.incendo.cloud.annotations.Permission;
import org.jetbrains.annotations.NotNull;

/**
 * {@code /hawkeye}, {@code help}, {@code reload} and {@code status}. The help reply ends with the dev mode
 * commands only while dev mode is on and the sender may use them.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class HawkeyeCommand implements PaperCommand {

    private final @NotNull JavaPlugin plugin;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull ConfigReloadService reloadService;
    private final @NotNull StatusService statusService;
    private final @NotNull ServerThreads threads;
    private final @NotNull DiskNotices diskNotices;

    @Command(Permissions.ROOT)
    @CommandDescription("Shows the Hawkeye version")
    @Permission(Permissions.HELP)
    public void info(@NotNull CommandSourceStack source) {
        Message.of(general().getInfo()).send(source.getSender(),
                Placeholder.unparsed("name", plugin.getName()),
                Placeholder.unparsed("version", plugin.getPluginMeta().getVersion()));
    }

    @Command(Permissions.ROOT + " help")
    @CommandDescription("Lists the Hawkeye commands and parameters")
    @Permission(Permissions.HELP)
    public void help(@NotNull CommandSourceStack source) {
        CommandSender sender = source.getSender();
        general().getHelp().forEach(line -> Message.of(line).send(sender));
        if (configProvider.get().devMode().enabled() && sender.hasPermission(Permissions.DEV)) {
            configProvider.messages().getDev().getHelp().forEach(line -> Message.of(line).send(sender));
        }
    }

    @Command(Permissions.ROOT + " reload")
    @CommandDescription("Reloads config.yml and messages.yml")
    @Permission(Permissions.ADMIN)
    public void reload(@NotNull CommandSourceStack source) {
        CommandSender sender = source.getSender();
        String name = sender.getName();
        boolean remote = sender instanceof RemoteConsoleCommandSender;
        CompletableFuture<ReloadResult> request = reloadService.reload();
        if (remote) {
            // RCON is sent what it was told when the command returns; a later reply would be lost, or be taken for
            // the answer to its next command.
            if (request.isDone()) {
                tellReload(sender, request.join());
            } else {
                Message.of(general().getReloadStarted()).send(sender);
            }
        }
        request.thenAccept(result -> {
            logReload(name, remote, result);
            if (!remote && plugin.isEnabled()) {
                threads.runFor(sender, () -> tellReload(sender, result));
            }
        }).exceptionally(error -> {
            // A plugin that has just stopped cannot schedule anything any more.
            if (plugin.isEnabled()) {
                log.warn("Could not answer the reload requested by {}", name, error);
            }
            return null;
        });
    }

    private static void logReload(@NotNull String name, boolean remote, @NotNull ReloadResult result) {
        switch (result) {
            case ReloadResult.Failed failed when failed.reason().equals(HawkeyeConfigProvider.STOPPING) ->
                    log.info("Reload requested by {} not done: {}", name, failed.reason());
            case ReloadResult.Failed failed -> log.warn("Reload requested by {} failed: {}", name, failed.reason());
            case ReloadResult.Reloaded reloaded when remote -> log.info("Reload requested by {} done{}", name,
                    reloaded.restartRequired().isEmpty() ? ""
                            : "; restart the server to apply: " + String.join(", ", reloaded.restartRequired()));
            case ReloadResult.Reloaded reloaded -> {
            }
        }
    }

    private void tellReload(@NotNull CommandSender sender, @NotNull ReloadResult result) {
        switch (result) {
            case ReloadResult.Reloaded reloaded -> {
                Message.of(general().getReloaded()).send(sender);
                if (!reloaded.restartRequired().isEmpty()) {
                    Message.of(general().getReloadRestartRequired()).send(sender,
                            Placeholder.unparsed("settings", String.join(", ", reloaded.restartRequired())));
                }
            }
            case ReloadResult.Failed failed -> Message.of(general().getReloadFailed()).send(sender,
                    Placeholder.unparsed("reason", failed.reason()));
        }
    }

    @Command(Permissions.ROOT + " status")
    @CommandDescription("Shows the queue, storage and writer health")
    @Permission(Permissions.ADMIN)
    public void status(@NotNull CommandSourceStack source) {
        CommandSender sender = source.getSender();
        statusService.full().thenAccept(full -> threads.runFor(sender, () -> tellStatus(sender, full)));
    }

    private void tellStatus(@NotNull CommandSender sender, @NotNull StatusService.Full full) {
        StatusService.Status status = full.status();
        StatusMessages messages = configProvider.messages().getStatus();
        StatusService.Counters writer = status.counters();
        int node = status.health() instanceof StatusService.Health.Ready ready ? ready.node() : 0;
        Optional<SaveFailure> failure = writer.failure().filter(failed -> node != 0);
        Component state = switch (status.health()) {
            case StatusService.Health.Ready ready -> failure.map(failed -> Message.of(messages.getStateNotSaving())
                            .asComponent(Placeholder.unparsed("reason", failed.reason())))
                    .orElseGet(() -> Message.of(messages.getStateReady()).asComponent());
            case StatusService.Health.Connecting connecting -> Message.of(messages.getStateConnecting()).asComponent();
            case StatusService.Health.Failed failed -> Message.of(messages.getStateFailed())
                    .asComponent(Placeholder.unparsed("reason", failed.reason()));
            case StatusService.Health.Incompatible incompatible -> Message.of(messages.getStateFailed())
                    .asComponent(Placeholder.unparsed("reason", "schema version " + incompatible.version()));
        };
        messages.getStatus().forEach(line -> Message.of(line).send(sender,
                Placeholder.unparsed("version", plugin.getPluginMeta().getVersion()),
                Placeholder.unparsed("server", status.server()),
                Placeholder.unparsed("node", Integer.toString(node)),
                Placeholder.unparsed("storage", status.storage()),
                Placeholder.component("state", state),
                Placeholder.unparsed("queued", Integer.toString(writer.queued())),
                Placeholder.unparsed("written", Long.toString(writer.written())),
                Placeholder.unparsed("dropped", Long.toString(writer.dropped())),
                Placeholder.unparsed("batches", Long.toString(writer.batches())),
                Placeholder.unparsed("last-flush-ms", Long.toString(writer.lastFlushMillis())),
                Placeholder.unparsed("spooled", Long.toString(writer.spooled())),
                Placeholder.unparsed("archived", known(full.archive().events())),
                Placeholder.unparsed("segments", known(full.archive().segments())),
                Placeholder.unparsed("archive-size", full.archive().bytes() < 0 ? known(-1)
                        : ByteSizes.format(full.archive().bytes())),
                Placeholder.unparsed("jobs-running", Integer.toString(full.jobs().running())),
                Placeholder.unparsed("jobs-waiting", Integer.toString(full.jobs().waiting()))));
        failure.ifPresent(failed -> Message.of(messages.getStatusNotSaving()).send(sender,
                Placeholder.unparsed("events", Integer.toString(writer.unsaved())),
                Placeholder.parsed("since", ago(messages, System.currentTimeMillis() - failed.sinceMillis())),
                Placeholder.unparsed("on-disk", Integer.toString(writer.onDisk())),
                Placeholder.unparsed("reason", failed.reason())));
        if (failure.isEmpty() && writer.onDisk() > 0) {
            Message.of(messages.getStatusOnDisk()).send(sender,
                    Placeholder.unparsed("events", Integer.toString(writer.onDisk())));
        }
        tellBacklog(sender, messages, full.backlog());
        full.disk().ifPresent(disk -> tellDisk(sender, messages, disk));
    }

    private void tellDisk(@NotNull CommandSender sender, @NotNull StatusMessages messages, @NotNull DiskStatus disk) {
        switch (disk.reading()) {
            case DiskReading.Measured measured ->
                    diskNotices.send(sender, messages.getStatusDisk(), measured.space(), disk.trend());
            case DiskReading.Unavailable unavailable -> Message.of(messages.getStatusDiskUnknown()).send(sender,
                    Placeholder.unparsed("reason", unavailable.reason()));
            case DiskReading.Failed failed -> Message.of(messages.getStatusDiskUnknown()).send(sender,
                    Placeholder.unparsed("reason", failed.reason()));
        }
    }

    private void tellBacklog(@NotNull CommandSender sender, @NotNull StatusMessages messages,
            @NotNull StatusService.Backlog backlog) {
        if (backlog.fileBytes() >= 0) {
            Message.of(messages.getStatusDatabase()).send(sender,
                    Placeholder.unparsed("file-size", ByteSizes.format(backlog.fileBytes())),
                    Placeholder.unparsed("free-size", ByteSizes.format(Math.max(0, backlog.freeBytes()))));
        }
        long now = System.currentTimeMillis();
        String oldest = backlog.oldestHotId() < 0 ? known(-1) : backlog.oldestHotId() == 0
                ? messages.getStatusNothingWaiting() : ago(messages, now - EventIds.epochMillis(backlog.oldestHotId()));
        ArchiverStatus runs = backlog.archiver();
        String lastSuccess = runs.lastSuccessMillis() == 0 ? messages.getStatusNever()
                : ago(messages, now - runs.lastSuccessMillis());
        Message.of(messages.getStatusArchiving()).send(sender, Placeholder.parsed("oldest", oldest),
                Placeholder.parsed("last-success", lastSuccess));
        if (runs.failedRuns() > 0) {
            Message.of(messages.getStatusArchivingFailed()).send(sender,
                    Placeholder.unparsed("failed-runs", Integer.toString(runs.failedRuns())),
                    Placeholder.unparsed("error", runs.failure().orElse("")));
        }
    }

    private static @NotNull String ago(@NotNull StatusMessages messages, long millis) {
        return messages.getStatusAgo().replace("<age>", Durations.format(Duration.ofMillis(Math.max(0, millis))));
    }

    private @NotNull String known(long value) {
        return value < 0 ? configProvider.messages().getLookup().getUnknownTotal() : Long.toString(value);
    }

    private @NotNull GeneralMessages general() {
        return configProvider.messages().getGeneral();
    }
}
