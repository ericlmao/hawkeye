package gg.moonrise.hawkeye.core.service.disk;

import gg.moonrise.hawkeye.entity.disk.DiskAlert;
import org.jetbrains.annotations.NotNull;

/** Tells the staff on this server what the {@link DiskMonitor} found. */
public interface DiskAlertListener {

    /**
     * Something about the disk changed or lasts. Called on a query thread.
     *
     * @param alert what happened
     */
    void onAlert(@NotNull DiskAlert alert);
}
