package gg.moonrise.hawkeye.core.service.disk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.disk.DiskSample;
import gg.moonrise.hawkeye.entity.disk.DiskTrend;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.LongUnaryOperator;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Trends of free space sampled every five minutes, kept as {@link DiskHistory} keeps it. */
public class DiskTrendsTest {

    private static final long GB = 1L << 30;
    private static final long START = 1_800_000_000_000L;
    private static final long STEP = Duration.ofMinutes(5).toMillis();

    @Test
    public void steadyGrowthIsForecastAndTrustedThreeTimesAsFarAsItsHistory() {
        // 24 GB a day; 60 GB, 2.5 days, are left at the end.
        assertEquals(Optional.empty(), trend(Duration.ofMinutes(25), minute -> 60 * GB), "too little history");

        DiskTrend young = trend(Duration.ofHours(12), minute -> 72 * GB - minute * GB / 60).orElseThrow();
        assertEquals(24 * GB, young.bytesPerDay(), GB / 100.0);
        assertEquals(60, young.untilFull().orElseThrow().toHours(), 1);
        assertFalse(young.backed(), "12 hours of history say nothing certain about 60");

        DiskTrend old = trend(Duration.ofHours(24), minute -> 84 * GB - minute * GB / 60).orElseThrow();
        assertEquals(60, old.untilFull().orElseThrow().toHours(), 1);
        assertTrue(old.backed());
    }

    @Test
    public void aSuddenGrowthIsNoticedWithinTheHourThoughTheWeekWasQuiet() {
        long quiet = Duration.ofDays(6).toMinutes();
        DiskTrend trend = trend(Duration.ofDays(6).plusHours(1),
                minute -> 100 * GB - Math.max(0, minute - quiet) * GB).orElseThrow();
        assertTrue(trend.backed());
        assertEquals(40, trend.untilFull().orElseThrow().toMinutes(), 5);
    }

    @ParameterizedTest
    @CsvSource({"5,1", "5,10", "6,1", "10,1", "15,1", "60,1", "240,1", "360,1"})
    public void aNightlyBackupThatGivesItsSpaceBackDoesNotBendTheTrend(long interval, long writing) {
        // 1 GB a day, and 40 GB more, written in some minutes, during a part of every night that every interval sees.
        DiskHistory history = new DiskHistory(List.of());
        for (long minute = 0; minute <= Duration.ofDays(7).toMinutes(); minute += interval) {
            long written = minute % 1440 >= 1320 + interval ? 0 : Math.clamp(minute % 1440 - 1080, 0, writing);
            history.add(new DiskSample(START + minute * 60_000, 100 * GB - minute * GB / 1440
                    - written * 40 * GB / writing));
            Optional<DiskTrend> trend = DiskTrends.of(history.samples());
            assertFalse(trend.isPresent() && trend.get().backed(), "after " + minute + " minutes: " + trend);
        }
        assertEquals(GB, DiskTrends.of(history.samples()).orElseThrow().bytesPerDay(), GB / 2.0);
    }

    @Test
    public void spaceBeingFreedAndGrowthOverMoreThanAYearHaveNoEnd() {
        DiskTrend freed = trend(Duration.ofDays(2), minute -> 10 * GB + minute * GB / 1440).orElseThrow();
        assertTrue(freed.bytesPerDay() < 0, freed.toString());
        assertEquals(Optional.empty(), freed.untilFull());
        DiskTrend slow = trend(Duration.ofDays(2), minute -> 500 * GB - minute * GB / 1440).orElseThrow();
        assertEquals(GB, slow.bytesPerDay(), GB / 100.0);
        assertEquals(Optional.empty(), slow.untilFull());
    }

    private static @NotNull Optional<DiskTrend> trend(@NotNull Duration length, @NotNull LongUnaryOperator free) {
        DiskHistory history = new DiskHistory(List.of());
        for (long millis = 0; millis <= length.toMillis(); millis += STEP) {
            history.add(new DiskSample(START + millis, free.applyAsLong(millis / 60_000)));
        }
        assertTrue(history.samples().size() <= 24 + 4 * 24 * 7 + 2, "thinned: " + history.samples().size());
        return DiskTrends.of(history.samples());
    }
}
