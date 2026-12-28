package gg.moonrise.hawkeye.ui.disk;

import gg.moonrise.engine.message.Message;
import gg.moonrise.hawkeye.config.message.DiskMessages;
import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.service.disk.DiskAlertListener;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.entity.disk.DiskAlert;
import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import gg.moonrise.hawkeye.entity.disk.DiskTrend;
import gg.moonrise.hawkeye.util.text.ByteSizes;
import gg.moonrise.hawkeye.util.text.Durations;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

/**
 * Tells players with {@link Permissions#DISK} about the disk of the home database, each on their own thread, from the
 * active {@code messages.yml} ({@code disk} section).
 */
@SpringComponent
@RequiredArgsConstructor
public final class DiskNotices implements DiskAlertListener {

    private final @NotNull JavaPlugin plugin;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull ServerThreads threads;

    @Override
    public void onAlert(@NotNull DiskAlert alert) {
        threads.runGlobal(() -> {
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                threads.runFor(player, () -> tell(player, alert));
            }
        });
    }

    /**
     * Tells a player about the disk if they may know. Call on the player's thread.
     *
     * @param player the player
     * @param alert  what is wrong with it
     */
    public void tell(@NotNull Player player, @NotNull DiskAlert alert) {
        if (!player.hasPermission(Permissions.DISK)) {
            return;
        }
        DiskMessages messages = configProvider.messages().getDisk();
        String text = switch (alert.kind()) {
            case HIGH -> messages.getHigh();
            case FILLING -> messages.getFilling();
            case RECOVERED -> messages.getRecovered();
        };
        send(player, text, alert.space(), alert.trend());
    }

    /**
     * Sends a message about the disk.
     *
     * @param receiver who gets it
     * @param text     the MiniMessage text, with the placeholders of the {@code disk} notices
     * @param space    how full the disk is
     * @param trend    where it is heading, empty while that is not known
     */
    public void send(@NotNull CommandSender receiver, @NotNull String text, @NotNull DiskSpace space,
            @NotNull Optional<DiskTrend> trend) {
        TagResolver.Single rate = Placeholder.unparsed("rate",
                ByteSizes.format(trend.map(DiskTrend::bytesPerDay).map(bytes -> Math.max(0, bytes)).orElse(0L)));
        TagResolver.Single until = Placeholder.unparsed("until", trend.flatMap(DiskTrend::untilFull).map(Durations::format)
                .orElse("?"));
        Message.of(text).send(receiver,
                Placeholder.unparsed("percent", space.percentText()),
                Placeholder.unparsed("free", ByteSizes.format(space.freeBytes())),
                Placeholder.unparsed("total", ByteSizes.format(space.totalBytes())),
                Placeholder.unparsed("disk", space.place()),
                rate, until,
                Placeholder.component("trend", Message.of(trendText(trend)).asComponent(rate, until)));
    }

    private @NotNull String trendText(@NotNull Optional<DiskTrend> trend) {
        DiskMessages messages = configProvider.messages().getDisk();
        if (trend.isEmpty()) {
            return messages.getTrendUnknown();
        }
        if (trend.get().untilFull().isPresent()) {
            return messages.getTrendFull();
        }
        return trend.get().bytesPerDay() > 0 ? messages.getTrendSlow() : messages.getTrendSteady();
    }
}
