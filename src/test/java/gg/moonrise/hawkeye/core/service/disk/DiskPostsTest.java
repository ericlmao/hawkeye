package gg.moonrise.hawkeye.core.service.disk;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.config.file.DiskMonitorSettings;
import gg.moonrise.hawkeye.entity.disk.DiskAlert;
import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** What the server that does not hold the lease at first posts. */
public class DiskPostsTest {

    private static final DiskMonitorSettings SETTINGS = new DiskMonitorSettings();

    private final DiskPosts posts = new DiskPosts();
    private long now = 1_800_000_000_000L;
    private DiskPosts.Lease lease = lasts -> false;

    @Test
    public void theHolderPostsAndWhoeverTakesOverCatchesUpOnWhatItMayHaveMissed() {
        assertEquals("none", look(high(90), high(90)));
        assertEquals("none", look(null, high(91)));
        lease = lasts -> true;
        assertEquals("HIGH 92.0", look(null, high(92)), "as the disk is now");
        assertEquals("none", look(null, high(92)), "once");
        assertEquals("HIGH 94.0", look(high(94), high(94)));

        lease = lasts -> false;
        assertEquals("none", look(recovered(), null));
        lease = lasts -> true;
        assertEquals("RECOVERED 50.0", look(null, null));

        lease = lasts -> false;
        assertEquals("none", look(high(90), high(90)));
        assertEquals("none", look(null, null));
        lease = lasts -> true;
        assertEquals("none", look(null, null), "not known, or a forecast that is gone for a look");
        assertEquals("HIGH 91.0", look(null, high(91)));
    }

    @Test
    public void anAlertTheHolderHadAllTheTimeToPostIsNotPostedAgain() {
        assertEquals("none", look(high(90), high(90)));
        now += Duration.ofHours(13).toMillis();
        lease = lasts -> true;
        assertEquals("none", look(null, high(90)));
        assertEquals("none", look(null, high(90)));
    }

    @Test
    public void aLeaseThatCannotBeRenewedLeavesItAsItWas() {
        DiskPosts.Lease full = lasts -> {
            throw new SQLException("database or disk is full");
        };
        lease = full;
        assertEquals("HIGH 90.0", look(high(90), high(90)), "nobody ever said that another server posts");
        lease = lasts -> false;
        assertEquals("none", look(null, high(90)));
        lease = full;
        assertEquals("none", look(high(92), high(92)));
    }

    private @NotNull String look(@Nullable DiskAlert told, @Nullable DiskAlert active) {
        now += Duration.ofMinutes(5).toMillis();
        if (told != null) {
            posts.told(told, now);
        }
        return posts.due(Optional.ofNullable(active), SETTINGS, now, lease)
                .map(alert -> alert.kind() + " " + alert.space().percentText()).orElse("none");
    }

    private static @NotNull DiskAlert high(long percent) {
        return new DiskAlert(DiskAlert.Kind.HIGH, new DiskSpace("/data", 100, percent, 100 - percent), null);
    }

    private static @NotNull DiskAlert recovered() {
        return new DiskAlert(DiskAlert.Kind.RECOVERED, new DiskSpace("/data", 100, 50, 50), null);
    }
}
