package gg.moonrise.hawkeye.entity.disk;

import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Something staff should know about the disk of the home database.
 *
 * @param kind    what happened
 * @param space   how full the disk is
 * @param heading where it is heading, or {@code null} while there is too little history
 */
public record DiskAlert(@NotNull Kind kind, @NotNull DiskSpace space, @Nullable DiskTrend heading) {

    /**
     * Where the disk is heading.
     *
     * @return the trend, empty while there is too little history
     */
    public @NotNull Optional<DiskTrend> trend() {
        return Optional.ofNullable(heading);
    }

    /** What a {@link DiskAlert} is about. */
    public enum Kind {
        /** The disk is as full as {@code disk-monitor.warn-percent} or fuller. */
        HIGH,
        /** The disk is not that full yet, but will be full within {@code disk-monitor.forecast-hours}. */
        FILLING,
        /** The disk was {@link #HIGH} and has space again. */
        RECOVERED
    }
}
