package gg.moonrise.hawkeye.entity.disk;

import java.time.Duration;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Where the disk is heading.
 *
 * @param bytesPerDay how much fuller it gets a day; negative when space is being freed
 * @param full        how long until it is full at that rate, or {@code null} when it is not filling up or that is
 *                    more than a year away
 * @param backed      whether the measured history is long enough to warn about {@code full}
 */
public record DiskTrend(long bytesPerDay, @Nullable Duration full, boolean backed) {

    /**
     * How long until the disk is full at this rate.
     *
     * @return the time, empty when it is not filling up or that is more than a year away
     */
    public @NotNull Optional<Duration> untilFull() {
        return Optional.ofNullable(full);
    }
}
