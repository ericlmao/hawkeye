package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.index.PlaceIndex;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A lookup past its timeout is cancelled by interrupting its query thread. The archive read used to ignore that
 * and read every remaining segment, holding the thread and a pooled connection for the whole scan.
 */
public class ArchiveInterruptTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;
    private static final int SEGMENTS = 6;
    private static final int SEGMENT = 200;

    @TempDir
    private Path folder;

    private SqliteHarness harness;

    @AfterEach
    public void tearDown() {
        Thread.interrupted();
        harness.close();
    }

    @Test
    public void aReadInterruptedWhileScanningStopsAtTheNextSegment() throws SQLException {
        harness = SqliteHarness.open(folder);
        InterruptingSegments segments = new InterruptingSegments();
        EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create(segments, PlaceIndex.BUSY_SEGMENTS));
        ServerNode node = harness.register("survival", "survival");
        Actor alex = Actor.player(new UUID(0, 1), "alex");
        for (int segment = 0; segment < SEGMENTS; segment++) {
            List<PendingEvent> events = new ArrayList<>();
            for (int i = 0; i < SEGMENT; i++) {
                int n = segment * SEGMENT + i;
                events.add(new PendingEvent(EventIds.stamp(T0 + n * 10L, 0), "world",
                        BlockPositions.pack(n % 64, 64, n / 64), alex, Action.BLOCK_PLACE, "minecraft:stone",
                        "minecraft:air", 0, null));
            }
            store.writeArchived(harness.shard(), node, "survival", events, Archive.CALLING_THREAD);
        }

        segments.armed = true;
        assertThrows(SQLException.class, () -> store.find(harness.shard(), LookupQuery.at(new Area.Everywhere()),
                new ShardScope.All(), 0, 1_000_000, true));
        Thread.interrupted();

        assertEquals(1, segments.read.size(), "segments read after the interrupt: " + (segments.read.size() - 1));

        // A count that reads no body has to stop too.
        segments.armed = false;
        segments.listingInterrupts = true;
        assertThrows(SQLException.class, () -> store.count(harness.shard(), LookupQuery.at(new Area.Everywhere()),
                new ShardScope.All()));
    }

    /** Interrupts the reading thread at the first body read once armed, like a lookup's timeout does. */
    private static final class InterruptingSegments extends SegmentRepository {

        private final Set<Long> read = new HashSet<>();
        private boolean armed;
        private boolean listingInterrupts;

        @Override
        public @NotNull List<SegmentRow> candidates(@NotNull Connection connection, @NotNull Sql sql,
                @NotNull EventFilter filter, long eventCursor, @Nullable SegmentRow after, int limit,
                boolean newestFirst) throws SQLException {
            List<SegmentRow> page = super.candidates(connection, sql, filter, eventCursor, after, limit, newestFirst);
            if (listingInterrupts) {
                Thread.currentThread().interrupt();
            }
            return page;
        }

        @Override
        public @NotNull List<byte[]> readRanges(@NotNull Connection connection, @NotNull Sql sql, long segment,
                @NotNull List<ByteRange> ranges) throws SQLException {
            if (armed) {
                read.add(segment);
                Thread.currentThread().interrupt();
            }
            return super.readRanges(connection, sql, segment, ranges);
        }
    }
}
