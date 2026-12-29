package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.core.diagnostic.ConsoleLines;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

public class DropNoticeTest {

    @Test
    public void aFullQueueIsReportedOnceAndCountedOnceNothingWasDroppedForAWhile() {
        long quiet = DropNotice.QUIET_NANOS;
        // System.nanoTime() starts anywhere and may overflow.
        long start = Long.MAX_VALUE - quiet;
        DropNotice notice = new DropNotice();
        try (ConsoleLines console = ConsoleLines.attach()) {
            notice.look(0, start);
            assertEquals(List.of(), shown(console));

            notice.look(3, start + 1);
            notice.look(3, start + quiet);
            notice.look(10, start + quiet);
            notice.look(10, start + 2 * quiet - 1);
            assertEquals(1, shown(console).size(), "the queue is still at its limit: " + shown(console));

            notice.look(10, start + 2 * quiet);
            notice.look(10, start + 9 * quiet);
            assertEquals("10 event(s) were not logged because the write queue was full", shown(console).getLast());
            assertEquals(2, shown(console).size(), shown(console).toString());

            notice.look(12, start + 10 * quiet);
            notice.over();
            notice.over();
            assertEquals(4, shown(console).size(), shown(console).toString());
            assertEquals("2 event(s) were not logged because the write queue was full", shown(console).getLast());
        }
    }

    private static @NotNull List<String> shown(@NotNull ConsoleLines console) {
        return console.of(DropNotice.class.getName()).stream()
                .map(event -> event.getMessage().getFormattedMessage()).toList();
    }
}
