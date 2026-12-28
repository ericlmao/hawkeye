package gg.moonrise.hawkeye.core.service.disk;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.config.file.DiskMonitorSettings;
import gg.moonrise.hawkeye.entity.disk.DiskAlert;
import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import gg.moonrise.hawkeye.entity.disk.DiskTrend;
import java.time.Duration;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** With the default limits: 90 percent, 72 hours ahead, again after 12 hours. */
public class DiskAlertsTest {

    private static final DiskMonitorSettings SETTINGS = new DiskMonitorSettings();

    private final DiskAlerts alerts = new DiskAlerts();
    private long now = 1_800_000_000_000L;

    @Test
    public void aFullDiskIsToldAtTheLimitAtEveryFurtherStepAfterTheReminderAndWhenItIsOver() {
        assertEquals("none/none", judge(89.9, null));
        assertEquals("HIGH/HIGH", judge(90, null));
        assertEquals("none/HIGH", judge(91.9, null));
        assertEquals("HIGH/HIGH", judge(92, null));
        assertEquals("none/HIGH", judge(90, null));
        now += Duration.ofHours(12).toMillis();
        assertEquals("HIGH/HIGH", judge(90, null));
        // Hovering around the limit is not over yet.
        assertEquals("none/HIGH", judge(89, null));
        assertEquals("none/HIGH", judge(90, null));
        assertEquals("RECOVERED/none", judge(87.9, null));
        assertEquals("none/none", judge(89.9, null));
        assertEquals("HIGH/HIGH", judge(90, null));
    }

    @Test
    public void aDiskThatWillBeFullSoonIsToldOnceAReminderHoweverOftenTheForecastComesAndGoes() {
        assertEquals("none/none", judge(50, trend(73, true)));
        assertEquals("none/none", judge(50, trend(10, false)), "a forecast its history does not back");
        assertEquals("FILLING/FILLING", judge(50, trend(72, true)));
        assertEquals("none/none", judge(50, trend(80, true)));
        assertEquals("none/FILLING", judge(50, trend(70, true)));
        now += Duration.ofHours(12).toMillis();
        assertEquals("FILLING/FILLING", judge(50, trend(60, true)));
        assertEquals("HIGH/HIGH", judge(90, trend(5, true)), "too full counts more");
        assertEquals("RECOVERED/FILLING", judge(80, trend(5, true)));
        assertEquals("none/FILLING", judge(80, trend(5, true)));
    }

    @Test
    public void aDiskThatWasUnknownForAWhileAndAClockThatWasSetBackNeitherRepeatNorSwallowWhatIsTold() {
        assertEquals("HIGH/HIGH", judge(90, null));
        alerts.unknown();
        assertEquals("none", name(alerts.active()));
        assertEquals("none/HIGH", judge(90, null));
        alerts.unknown();
        assertEquals("RECOVERED/none", judge(50, null));
        assertEquals("FILLING/FILLING", judge(50, trend(5, true)));
        now -= Duration.ofDays(30).toMillis();
        assertEquals("FILLING/FILLING", judge(50, trend(5, true)));
        assertEquals("HIGH/HIGH", judge(90, null));
        now -= Duration.ofDays(30).toMillis();
        assertEquals("HIGH/HIGH", judge(90, null));
    }

    /** What is told now, and what staff who join afterwards are told. */
    private @NotNull String judge(double percent, @Nullable DiskTrend trend) {
        long used = Math.round(percent * 10);
        Optional<DiskAlert> told = alerts.judge(new DiskSpace("/data", 1000, used, 1000 - used),
                Optional.ofNullable(trend), SETTINGS, now);
        return name(told) + "/" + name(alerts.active());
    }

    private static @NotNull String name(@NotNull Optional<DiskAlert> alert) {
        return alert.map(DiskAlert::kind).map(Enum::name).orElse("none");
    }

    private static @NotNull DiskTrend trend(long hours, boolean backed) {
        return new DiskTrend(1, Duration.ofHours(hours), backed);
    }
}
