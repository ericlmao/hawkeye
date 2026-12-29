package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.index.SegmentIndexRepository;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.index.PlaceIndex;
import gg.moonrise.hawkeye.core.storage.index.SegmentIndex;
import gg.moonrise.hawkeye.core.storage.index.place.PlaceChunk;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Background archive work reads and decodes segments without holding SQLite's write lock: every time a segment
 * body is read, another connection with no busy timeout must be able to take the lock at once. A purge used to
 * rewrite all of a batch's segments in one transaction, and the index catch-up read and decoded each batch in
 * its transaction, so the event writer waited (past the 15 s busy timeout on large segments).
 */
public class ArchiveWriteLockTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;
    private static final Actor ALEX = Actor.player(new UUID(0, 1), "alex");
    private static final int SEGMENTS = 3;
    private static final int SEGMENT = 600;

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private Connection probe;
    private ProbingSegments segments;
    private SegmentIndex index;
    private EventStore store;

    @BeforeEach
    public void setUp() throws SQLException {
        harness = SqliteHarness.open(folder);
        segments = new ProbingSegments();
        SegmentCache cache = new SegmentCache();
        index = Archives.index(segments, cache, PlaceIndex.BUSY_SEGMENTS, PlaceChunk.EXACT_SEGMENTS);
        Archive archive = new Archive(new EventRepository(), segments, cache, index);
        store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), archive);
        ServerNode node = harness.register("survival", "survival");
        for (int segment = 0; segment < SEGMENTS; segment++) {
            List<PendingEvent> events = new ArrayList<>();
            for (int i = 0; i < SEGMENT; i++) {
                int n = segment * SEGMENT + i;
                events.add(new PendingEvent(EventIds.stamp(T0 + n * 10L, 0), n % 2 == 0 ? "world" : "world_nether",
                        BlockPositions.pack(n % 64, 64, n / 64 % 64), ALEX, Action.BLOCK_PLACE, "minecraft:stone",
                        "minecraft:air", 0, null));
            }
            store.writeArchived(harness.shard(), node, "survival", events, Archive.CALLING_THREAD);
        }
        probe = DriverManager.getConnection("jdbc:sqlite:" + folder.resolve("hawkeye.db"));
        try (Statement statement = probe.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 0");
        }
    }

    @AfterEach
    public void tearDown() throws SQLException {
        probe.close();
        harness.close();
    }

    @Test
    public void aWorldPurgeRewritesEverySegmentWithoutHoldingTheWriteLockWhileReading() throws SQLException {
        Map<Integer, String> worlds = store.worlds(harness.shard(), List.of()).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().name()));
        Set<Integer> nether = worlds.entrySet().stream().filter(entry -> entry.getValue().equals("world_nether"))
                .map(Map.Entry::getKey).collect(Collectors.toSet());

        segments.probing = true;
        int deleted = store.purgeBatch(harness.shard(), T0 + 86_400_000L, nether, 10_000);
        segments.probing = false;

        assertEquals(SEGMENTS * SEGMENT / 2, deleted);
        assertTrue(segments.reads >= SEGMENTS, "every segment was read: " + segments.reads);
        assertEquals(0, segments.blocked, segments.blocked + " of " + segments.reads + " reads held the write lock");
        assertEquals(SEGMENTS * SEGMENT / 2, store.count(harness.shard(), LookupQuery.at(new Area.Everywhere()),
                new ShardScope.All()));
    }

    @Test
    public void rollbackFlagsAreSetWithoutHoldingTheWriteLockWhileReading() throws SQLException {
        LookupQuery everything = LookupQuery.at(new Area.Everywhere());
        List<Long> flagged = store.find(harness.shard(), everything, new ShardScope.All(), 0, 10_000, true).stream()
                .map(StoredEvent::id).filter(id -> EventIds.epochMillis(id) % 70 == 0).toList();
        EventStore cold = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create(segments, PlaceIndex.BUSY_SEGMENTS));

        segments.probing = true;
        int changed = cold.setRolledBack(harness.shard(), flagged, true);
        segments.probing = false;

        assertTrue(flagged.size() > SEGMENTS, "flagged " + flagged.size());
        assertEquals(flagged.size(), changed);
        assertEquals(SEGMENTS, segments.reads, "every segment's ids were read once");
        assertEquals(0, segments.blocked, segments.blocked + " of " + segments.reads + " reads held the write lock");
        assertEquals(flagged, store.find(harness.shard(), everything.withRollbackState(RollbackState.ROLLED_BACK),
                new ShardScope.All(), 0, 10_000, true).stream().map(StoredEvent::id).toList());
    }

    @Test
    public void catchingUpTheIndexReadsSegmentsWithoutHoldingTheWriteLock() throws SQLException {
        Sql sql = harness.database().sql();
        harness.database().transaction(connection -> {
            new SegmentIndexRepository().reset(connection, sql);
            return null;
        });

        segments.probing = true;
        SegmentIndex.CatchUp caughtUp = index.catchUp(harness.shard(), Integer.MAX_VALUE);
        segments.probing = false;

        assertTrue(caughtUp.indexed() >= SEGMENTS, caughtUp.toString());
        assertTrue(segments.reads >= SEGMENTS, "every segment was read: " + segments.reads);
        assertEquals(0, segments.blocked, segments.blocked + " of " + segments.reads + " reads held the write lock");
    }

    /** Tries the write lock from the probe connection whenever a segment body is read. */
    private final class ProbingSegments extends SegmentRepository {

        private volatile boolean probing;
        private int reads;
        private int blocked;

        @Override
        public @NotNull List<byte[]> readRanges(@NotNull Connection connection, @NotNull Sql sql, long segment,
                @NotNull List<ByteRange> ranges) throws SQLException {
            if (probing) {
                reads++;
                try (Statement statement = probe.createStatement()) {
                    statement.execute("BEGIN IMMEDIATE");
                    statement.execute("ROLLBACK");
                } catch (SQLException e) {
                    blocked++;
                }
            }
            return super.readRanges(connection, sql, segment, ranges);
        }
    }
}
