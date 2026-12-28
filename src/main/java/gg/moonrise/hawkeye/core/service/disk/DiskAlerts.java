package gg.moonrise.hawkeye.core.service.disk;

import gg.moonrise.hawkeye.config.file.DiskMonitorSettings;
import gg.moonrise.hawkeye.entity.disk.DiskAlert;
import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import gg.moonrise.hawkeye.entity.disk.DiskTrend;
import java.time.Duration;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Decides when staff are told about the disk: when it gets too full, for every further {@link #STEP} percent, when it
 * is going to be full soon, again after {@code reminder-hours} while either lasts, and when there is space again. The
 * disk counts as too full until it is {@link #STEP} percent below the limit, so one that hovers around it is not told
 * about over and over. Used by one thread at a time; {@link #active()} may be read by any.
 */
final class DiskAlerts {

    /** Percent of the disk. */
    static final int STEP = 2;

    private volatile @Nullable DiskAlert active;
    /** When staff were last told that it is too full, 0 while it is not. */
    private long highToldMillis;
    private double highToldPercent;
    /** When staff were last told that it is going to be full, 0 for never. */
    private long fillingToldMillis;

    /**
     * Takes a new measurement.
     *
     * @param space    how full the disk is
     * @param trend    where it is heading, if known
     * @param settings the limits
     * @param now      the current time, Unix milliseconds
     * @return what staff should be told now, empty for nothing
     */
    @NotNull Optional<DiskAlert> judge(@NotNull DiskSpace space, @NotNull Optional<DiskTrend> trend,
            @NotNull DiskMonitorSettings settings, long now) {
        double percent = space.percentUsed();
        long reminder = Duration.ofHours(settings.reminderHours()).toMillis();
        boolean wasHigh = highToldMillis != 0;
        if (percent >= settings.warnPercent() - (wasHigh ? STEP : 0)) {
            DiskAlert high = new DiskAlert(DiskAlert.Kind.HIGH, space, trend.orElse(null));
            active = high;
            if (percent < highToldPercent + STEP && within(reminder, highToldMillis, now)) {
                return Optional.empty();
            }
            highToldMillis = now;
            highToldPercent = percent;
            return Optional.of(high);
        }
        boolean filling = trend.filter(DiskTrend::backed).flatMap(DiskTrend::untilFull)
                .filter(time -> time.compareTo(Duration.ofHours(settings.forecastHours())) <= 0).isPresent();
        DiskAlert alert = new DiskAlert(DiskAlert.Kind.FILLING, space, trend.orElse(null));
        active = filling ? alert : null;
        if (wasHigh) {
            highToldMillis = 0;
            if (filling) {
                // This message says so too.
                fillingToldMillis = now;
            }
            return Optional.of(new DiskAlert(DiskAlert.Kind.RECOVERED, space, trend.orElse(null)));
        }
        if (!filling || within(reminder, fillingToldMillis, now)) {
            return Optional.empty();
        }
        fillingToldMillis = now;
        return Optional.of(alert);
    }

    /** The disk is not known any more: staff who join later are told nothing, and what was told already still counts. */
    void unknown() {
        active = null;
    }

    /** Whether something was told less than a reminder ago; not when the clock was set back since. */
    private static boolean within(long reminder, long toldMillis, long now) {
        return toldMillis != 0 && now >= toldMillis && now - toldMillis < reminder;
    }

    /**
     * What is wrong with the disk now, for staff who join later.
     *
     * @return {@link DiskAlert.Kind#HIGH} or {@link DiskAlert.Kind#FILLING}, empty while nothing is or nobody knows
     */
    @NotNull Optional<DiskAlert> active() {
        return Optional.ofNullable(active);
    }
}
