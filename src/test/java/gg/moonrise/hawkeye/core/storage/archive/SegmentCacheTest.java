package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.segment.SegmentHeader;
import gg.moonrise.hawkeye.core.storage.segment.Segments;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class SegmentCacheTest {

    @TempDir
    private Path folder;

    /** Sessions have no chunk, which was all that counted, but an actor and a region each. */
    @Test
    public void headersOfUnplacedEventsStayWithinTheBoundOfTheCacheToo() throws Exception {
        List<EventRow> sessions = IntStream.range(0, Segments.UNIT_ROWS).mapToObj(i -> new EventRow(
                EventIds.fromSlot(1_000, 1, i), 1, BlockPositions.pack((i % 128) << 9, 64, (i / 128) << 9), 1 + i,
                Action.JOIN.code(), 0, 0, 0, 0, new byte[0])).toList();
        byte[] bytes = Segments.encode(sessions, List.of(1)).header();
        SegmentHeader header = SegmentHeader.parse(bytes);
        long arrays = Integer.BYTES * (header.actorIds().length + header.unitInfo(0).actors().length
                + 3L * header.unplacedRegions().size());
        assertTrue(arrays > 300_000, "bytes of actors and regions: " + arrays);
        long most = SegmentCache.HEADER_BYTES / arrays;
        SegmentCache cache = new SegmentCache();
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            List<SegmentHeader> read = IntStream.range(0, (int) most * 2)
                    .mapToObj(segment -> cache.header(harness.database(), segment, bytes)).toList();

            // The cache lets go of headers on a thread of its own.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            long kept;
            do {
                Thread.sleep(10);
                kept = IntStream.range(0, read.size()).filter(segment -> cache.header(harness.database(), segment,
                        bytes) == read.get(segment)).count();
            } while (kept > most && System.nanoTime() < deadline);
            assertTrue(kept <= most, kept + " headers of " + arrays + " bytes are kept");
        }
    }
}
