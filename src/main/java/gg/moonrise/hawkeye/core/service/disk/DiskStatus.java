package gg.moonrise.hawkeye.core.service.disk;

import gg.moonrise.hawkeye.entity.disk.DiskReading;
import gg.moonrise.hawkeye.entity.disk.DiskTrend;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The last look at the disk of the home database.
 *
 * @param reading how full it is, or why that is not known
 * @param heading where it is heading, or {@code null} while there is too little history
 */
public record DiskStatus(@NotNull DiskReading reading, @Nullable DiskTrend heading) {

    /**
     * Where the disk is heading.
     *
     * @return the trend, empty while there is too little history
     */
    public @NotNull Optional<DiskTrend> trend() {
        return Optional.ofNullable(heading);
    }
}
