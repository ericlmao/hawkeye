package gg.moonrise.hawkeye.core.service.disk;

import gg.moonrise.hawkeye.entity.disk.DiskSample;
import gg.moonrise.hawkeye.entity.disk.DiskTrend;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * Works out where a disk is heading from its free space over time. The rate over a stretch of time is the median of the
 * rates between every two of its points (Theil-Sen), so a backup that takes space for an hour and gives it back does
 * not bend it, as it would bend an average.
 *
 * <p>The last hour, six hours, day and week are looked at in that order. A forecast is trusted only as far ahead as
 * {@link #REACH} times the history behind it: an hour of fast growth warns about the next three hours, a day about the
 * next three days. The first stretch whose own forecast is that near wins, so a disk that suddenly fills up is noticed
 * at once; else the longest one is shown, without a warning.
 */
final class DiskTrends {

    /** How many times its own history a forecast may look ahead. */
    static final int REACH = 3;

    /** The longest stretch; older samples are of no use. */
    static final Duration LONGEST = Duration.ofDays(7);

    private static final List<Duration> STRETCHES = List.of(Duration.ofHours(1), Duration.ofHours(6),
            Duration.ofDays(1), LONGEST);

    /** A stretch is cut into this many parts with one point each: every part of it counts the same. */
    private static final int PARTS = 24;

    private static final int MIN_POINTS = 4;
    private static final double DAY_MILLIS = Duration.ofDays(1).toMillis();
    private static final double FAR_DAYS = 365;

    private DiskTrends() {
    }

    /**
     * The trend at the last sample.
     *
     * @param samples the history, oldest first
     * @return the trend; empty until there is half an hour of history
     */
    static @NotNull Optional<DiskTrend> of(@NotNull List<DiskSample> samples) {
        Optional<DiskTrend> longest = Optional.empty();
        for (Duration stretch : STRETCHES) {
            Optional<DiskTrend> trend = over(samples, stretch.toMillis());
            if (trend.isPresent()) {
                longest = trend;
                if (trend.get().backed()) {
                    return trend;
                }
            }
        }
        return longest;
    }

    private static @NotNull Optional<DiskTrend> over(@NotNull List<DiskSample> samples, long stretch) {
        List<DiskSample> points = points(samples, stretch);
        if (points.size() < MIN_POINTS) {
            return Optional.empty();
        }
        DiskSample last = points.getLast();
        long history = last.millis() - points.getFirst().millis();
        if (history < stretch / 2) {
            return Optional.empty();
        }
        double perDay = -medianRate(points) * DAY_MILLIS;
        double days = perDay <= 0 ? Double.POSITIVE_INFINITY : last.freeBytes() / perDay;
        if (days > FAR_DAYS) {
            return Optional.of(new DiskTrend(Math.round(perDay), null, false));
        }
        long full = Math.round(days * DAY_MILLIS);
        return Optional.of(new DiskTrend(Math.round(perDay), Duration.ofMillis(full), full <= history * REACH));
    }

    /** The last sample of every part of the stretch that ends with the last sample. */
    private static @NotNull List<DiskSample> points(@NotNull List<DiskSample> samples, long stretch) {
        List<DiskSample> points = new ArrayList<>(PARTS + 1);
        if (samples.isEmpty()) {
            return points;
        }
        long end = samples.getLast().millis();
        long part = -1;
        for (DiskSample sample : samples) {
            long age = end - sample.millis();
            if (age > stretch) {
                continue;
            }
            long current = age * PARTS / stretch;
            if (current == part) {
                points.removeLast();
            }
            points.add(sample);
            part = current;
        }
        return points;
    }

    /** The median change of the free bytes per millisecond. */
    private static double medianRate(@NotNull List<DiskSample> points) {
        double[] rates = new double[points.size() * (points.size() - 1) / 2];
        int count = 0;
        for (int i = 0; i < points.size(); i++) {
            for (int j = i + 1; j < points.size(); j++) {
                DiskSample from = points.get(i);
                DiskSample to = points.get(j);
                rates[count++] = (double) (to.freeBytes() - from.freeBytes()) / (to.millis() - from.millis());
            }
        }
        Arrays.sort(rates);
        return (rates[(count - 1) / 2] + rates[count / 2]) / 2;
    }
}
