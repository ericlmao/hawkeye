package gg.moonrise.hawkeye.core.service.disk;

import gg.moonrise.hawkeye.entity.disk.DiskSample;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * The free space of one disk over the last week: every sample of the last two hours, one per quarter of an hour before
 * that. Used by one thread at a time.
 */
final class DiskHistory {

    private static final long EVERY_MILLIS = Duration.ofHours(2).toMillis();
    private static final long SPARSE_MILLIS = Duration.ofMinutes(15).toMillis();
    private static final long KEPT_MILLIS = DiskTrends.LONGEST.toMillis();

    private final List<DiskSample> samples;

    /**
     * A history that goes on from earlier samples.
     *
     * @param earlier the samples, in any order
     */
    DiskHistory(@NotNull List<DiskSample> earlier) {
        samples = new ArrayList<>(earlier);
        samples.sort((a, b) -> Long.compare(a.millis(), b.millis()));
    }

    /**
     * Adds a sample and drops what is too old or too close together.
     *
     * @param sample the newest sample; those that claim to be as new or newer (the clock was set back) go
     */
    void add(@NotNull DiskSample sample) {
        samples.removeIf(earlier -> earlier.millis() >= sample.millis()
                || sample.millis() - earlier.millis() > KEPT_MILLIS);
        long quarter = -1;
        List<DiskSample> kept = new ArrayList<>(samples.size() + 1);
        for (DiskSample earlier : samples) {
            long current = earlier.millis() / SPARSE_MILLIS;
            if (current != quarter || sample.millis() - earlier.millis() <= EVERY_MILLIS) {
                kept.add(earlier);
            }
            quarter = current;
        }
        kept.add(sample);
        samples.clear();
        samples.addAll(kept);
    }

    /**
     * The samples kept.
     *
     * @return a copy, oldest first
     */
    @NotNull List<DiskSample> samples() {
        return List.copyOf(samples);
    }
}
