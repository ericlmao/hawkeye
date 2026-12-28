package gg.moonrise.hawkeye.listener.disk;

import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.core.service.disk.DiskMonitor;
import gg.moonrise.hawkeye.ui.disk.DiskNotices;
import gg.moonrise.moss.spring.SpringComponent;
import lombok.RequiredArgsConstructor;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Tells a player with {@link Permissions#DISK} on join that the database's disk is too full or about to be, as whoever
 * was online when it happened was told.
 */
@SpringComponent
@RequiredArgsConstructor
public final class DiskNoticeListener implements Listener {

    private final @NotNull DiskMonitor monitor;
    private final @NotNull DiskNotices notices;

    /**
     * Sends the notice.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(@NotNull PlayerJoinEvent event) {
        monitor.active().ifPresent(alert -> notices.tell(event.getPlayer(), alert));
    }
}
