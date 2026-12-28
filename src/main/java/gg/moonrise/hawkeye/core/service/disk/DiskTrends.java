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
 * rates between every two of its points (Theil-Sen), so a backup that takes space for a while and gives it back does
 * not bend it, as it would bend an average.
 *
 * <p>The last hour, six hours, day and week are looked at in that order. A forecast is trusted only as far ahead as
 * {@link #REACH} times the history behind it: an hour of fast growth warns about the next three hours, a day about the
 * next three days. The newer half of the stretch alone has to forecast the same, and so have its newest step and the
 * stretch without its largest one, or a backup that is on the disk already would look like growth. While a long one is
 * still being written it is growth: nobody can tell yet that the space will be given back.
 *
 * <p>The first stretch whose own forecast is that near wins, so a disk that suddenly fills up is noticed soon; else the
 * longest one is shown, without a warning.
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
     * @return the trend; empty until there are four samples and half an hour of history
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
        double rate = medianRate(points);
        long perDay = Math.round(-rate * DAY_MILLIS);
        double full = untilFull(last, rate);
        if (full > FAR_DAYS * DAY_MILLIS) {
            return Optional.of(new DiskTrend(perDay, null, false));
        }
        List<DiskSample> newer = points.stream().filter(point -> last.millis() - point.millis() <= history / 2)
                .toList();
        boolean backed = full <= history * REACH && newer.size() > 1
                && untilFull(last, medianRate(newer)) <= history * REACH
                && untilFull(last, medianRate(points.subList(points.size() - 2, points.size()))) <= history * REACH
                && untilFull(last, rateWithoutLargestStep(points)) <= history * REACH;
        return Optional.of(new DiskTrend(perDay, Duration.ofMillis(Math.round(full)), backed));
    }

    /** Milliseconds until nothing is free at a rate of change; infinite when space is not getting less. */
    private static double untilFull(@NotNull DiskSample last, double rate) {
        return rate >= 0 ? Double.POSITIVE_INFINITY : last.freeBytes() / -rate;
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

    /** The change per millisecond from the first to the last point, but for the one step that took the most space. */
    private static double rateWithoutLargestStep(@NotNull List<DiskSample> points) {
        long largest = 0;
        for (int i = 1; i < points.size(); i++) {
            largest = Math.max(largest, points.get(i - 1).freeBytes() - points.get(i).freeBytes());
        }
        DiskSample first = points.getFirst();
        DiskSample last = points.getLast();
        return (double) (last.freeBytes() - first.freeBytes() + largest) / (last.millis() - first.millis());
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
