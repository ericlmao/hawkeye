package gg.moonrise.hawkeye.core.storage.segment;

import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.assertRows;
import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.canonical;
import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.expected;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.Draft;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;

@Slf4j
public class SegmentSizeTest {

    private static final int[] AMOUNTS = {1, 16, 32, 64};

    @Test
    public void repetitiveEventsPackUnderTwoBytesEach(TestReporter reporter) {
        Random random = new Random(21);
        List<Draft> drafts = new ArrayList<>(200_000);
        long capture = 0;
        for (int p = 0; p < 500; p++) {
            long position = BlockPositions.pack(random.nextInt(2000) - 1000, random.nextInt(100), random.nextInt(2000)
                    - 1000);
            int[] subjects = {1 + random.nextInt(100), 101 + random.nextInt(100), 201 + random.nextInt(100)};
            int actor = 1 + random.nextInt(20);
            long slot = 10_000 + random.nextInt(100);
            for (int i = 0; i < 400; i++) {
                slot += random.nextInt(3);
                drafts.add(new Draft(slot, 1, capture++, 3, position, actor, 21, subjects[random.nextInt(3)], 0,
                        AMOUNTS[random.nextInt(4)], 0, null));
            }
        }
        List<EventRow> rows = canonical(drafts, List.of(3));
        long start = System.nanoTime();
        PackedSegment packed;
        // the encoder gives the same bytes on any executor (SegmentsTest), so its units compress side by side
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            packed = Segments.encode(rows, List.of(3), executor);
        } finally {
            executor.shutdown();
        }
        long encodeMillis = (System.nanoTime() - start) / 1_000_000;
        SegmentHeader header = SegmentHeader.parse(packed.header());
        assertEquals(0, header.frameLength(SharedFrame.RANK));
        start = System.nanoTime();
        List<EventRow> decoded = Segments.decode(header, packed.body(), packed.rolledBack());
        long decodeMillis = (System.nanoTime() - start) / 1_000_000;
        assertRows(expected(rows), decoded);
        double perEvent = (packed.header().length + packed.body().length) / (double) rows.size();
        String report = String.format("%.3f B/event (%d header + %d body bytes), encode %d ms, decode %d ms",
                perEvent, packed.header().length, packed.body().length, encodeMillis, decodeMillis);
        log.info("repetitive data: {}", report);
        reporter.publishEntry("repetitive", report);
        assertTrue(perEvent < 2.0, "packed size " + perEvent + " B/event");
    }
}
