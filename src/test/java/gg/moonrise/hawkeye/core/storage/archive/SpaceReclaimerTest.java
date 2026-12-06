package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.sql.SqliteFiles;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.sql.SqliteSpace;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.entity.storage.AutoVacuum;
import gg.moonrise.hawkeye.entity.storage.SqliteUsage;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The reclaim step on real SQLite files: a database of an older build (no auto-vacuum) is compacted once,
 * an incremental one releases down to its reserve, and the branches that must not compact do nothing.
 */
public class SpaceReclaimerTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;
    private static final long MIB = 1024L * 1024;
    private static final ArchiveSettings SETTINGS = new ArchiveSettings().withPacking(500, 60, 1);
    private static final ShardScope ALL = new ShardScope.All();

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private EventStore store;
    private Archive archive;
    private SpaceReclaimer reclaimer;

    @AfterEach
    public void tearDown() {
        if (harness != null) {
            harness.close();
        }
    }

    @Test
    public void anOlderDatabaseIsCompactedOnceAndReadsTheSame() throws Exception {
        open(true);
        List<String> before = everything();
        SqliteFiles.bloat(harness.database(), 6_000, 2_000);
        long fileBefore = SqliteFiles.fileBytes(folder);

        Reclaim result = reclaimer.reclaim(harness.database(), SETTINGS);

        Reclaim.Compacted compacted = assertInstanceOf(Reclaim.Compacted.class, result);
        assertEquals(fileBefore, compacted.fromBytes());
        assertTrue(SqliteFiles.fileBytes(folder) < fileBefore / 4, fileBefore + " -> " + SqliteFiles.fileBytes(folder));
        assertEquals(compacted.toBytes(), SqliteFiles.fileBytes(folder));
        assertEquals(2, SqliteFiles.pragma(folder, "auto_vacuum"));
        assertEquals(before, everything(), "every segment and hot row reads the same");
        assertTrue(archive.totals(harness.shard()).segments() > 0 && hotRows() > 0, "both tiers were covered");
        assertInstanceOf(Reclaim.Nothing.class, reclaimer.reclaim(harness.database(), SETTINGS),
                "incremental now, with nothing free above the reserve");
    }

    @Test
    public void anIncrementalDatabaseReleasesDownToTheReserveAndNotBelow() throws Exception {
        open(false);
        long reserve = 2 * MIB;
        reclaimer.tune(limits(reserve, 100, SpaceReclaimer.DEFAULT_LIMITS.maxLive()), path -> Long.MAX_VALUE);
        SqliteFiles.bloat(harness.database(), 6_000, 2_000);
        SqliteUsage bloated = usage();
        assertEquals(AutoVacuum.INCREMENTAL, bloated.autoVacuum());
        assertTrue(bloated.freeBytes() > 4 * reserve, "free: " + bloated.freeBytes());
        long fileBefore = SqliteFiles.fileBytes(folder);
        assertEquals(reserve, reclaimer.reserve(SETTINGS), "500 events x 0 bytes is below the minimum");

        Reclaim.Released released = assertInstanceOf(Reclaim.Released.class,
                reclaimer.reclaim(harness.database(), SETTINGS));

        SqliteUsage after = usage();
        assertTrue(after.freeBytes() >= reserve && after.freeBytes() < reserve + after.pageSize(),
                "free after: " + after.freeBytes());
        assertEquals(bloated.freeBytes() - after.freeBytes(), released.bytes());
        assertTrue(SqliteFiles.fileBytes(folder) <= fileBefore - released.bytes(), "the checkpoint shrank the file");
        assertInstanceOf(Reclaim.Nothing.class, reclaimer.reclaim(harness.database(), SETTINGS), "at the reserve");
    }

    @Test
    public void theReserveGrowsWithTheSegmentSize() throws SQLException {
        open(false);
        assertEquals(64 * MIB, reclaimer.reserve(new ArchiveSettings()));
        assertEquals(1_048_576L * 256, reclaimer.reserve(new ArchiveSettings().withPacking(1_048_576, 60, 24)));
    }

    @Test
    public void tooMuchLiveDataWaitsAndChangesNothing() throws Exception {
        open(true);
        reclaimer.tune(limits(MIB, 0, 1), path -> Long.MAX_VALUE);
        SqliteFiles.bloat(harness.database(), 3_000, 2_000);
        long fileBefore = SqliteFiles.fileBytes(folder);

        Reclaim.Waiting waiting = assertInstanceOf(Reclaim.Waiting.class, reclaimer.reclaim(harness.database(), SETTINGS));

        assertTrue(waiting.why().contains("live data"), waiting.why());
        assertEquals(0, SqliteFiles.pragma(folder, "auto_vacuum"));
        assertEquals(fileBefore, SqliteFiles.fileBytes(folder));
    }

    @Test
    public void tooLittleDiskSpaceWaitsAndChangesNothing() throws Exception {
        open(true);
        reclaimer.tune(SpaceReclaimer.DEFAULT_LIMITS, path -> 10 * MIB);
        SqliteFiles.bloat(harness.database(), 3_000, 2_000);
        long fileBefore = SqliteFiles.fileBytes(folder);

        Reclaim.Waiting waiting = assertInstanceOf(Reclaim.Waiting.class, reclaimer.reclaim(harness.database(), SETTINGS));

        assertTrue(waiting.why().contains("disk"), waiting.why());
        assertEquals(0, SqliteFiles.pragma(folder, "auto_vacuum"));
        assertEquals(fileBefore, SqliteFiles.fileBytes(folder));
    }

    @Test
    public void aCompactionThatIsNotWorthItIsNotRun() throws Exception {
        open(true);
        // Nothing cheap: only 1 GiB of free pages (a quarter of the file) would be worth it.
        reclaimer.tune(new SpaceReclaimer.Limits(MIB, 0, 8_192, Duration.ofSeconds(10), 1L << 30, 0, 4L << 30,
                Duration.ofSeconds(30), Duration.ofHours(6)), path -> Long.MAX_VALUE);
        SqliteFiles.bloat(harness.database(), 3_000, 2_000);

        assertInstanceOf(Reclaim.Nothing.class, reclaimer.reclaim(harness.database(), SETTINGS));
        assertEquals(0, SqliteFiles.pragma(folder, "auto_vacuum"));
    }

    @Test
    public void turnedOffOrStoppedDoesNothing() throws Exception {
        open(true);
        SqliteFiles.bloat(harness.database(), 3_000, 2_000);

        assertInstanceOf(Reclaim.Nothing.class, reclaimer.reclaim(harness.database(), SETTINGS.withReclaimSpace(false)));
        reclaimer.stop();
        assertInstanceOf(Reclaim.Nothing.class, reclaimer.reclaim(harness.database(), SETTINGS));
        assertEquals(0, SqliteFiles.pragma(folder, "auto_vacuum"));
    }

    @Test
    public void aBusyDatabaseIsCompactedOnALaterRun() throws Exception {
        open(true);
        reclaimer.tune(new SpaceReclaimer.Limits(MIB, 0, 8_192, Duration.ofSeconds(10), 1L << 30, 256 * MIB,
                4L << 30, Duration.ofMillis(200), Duration.ofHours(6)), path -> Long.MAX_VALUE);
        SqliteFiles.bloat(harness.database(), 3_000, 2_000);
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Void> reader = pool.submit(() -> harness.database().read(connection -> {
                inside.countDown();
                assertTrue(await(release));
                return null;
            }));
            assertTrue(inside.await(10, TimeUnit.SECONDS));
            assertInstanceOf(Reclaim.Nothing.class, reclaimer.reclaim(harness.database(), SETTINGS), "gate busy");
            release.countDown();
            reader.get(10, TimeUnit.SECONDS);
        }
        assertInstanceOf(Reclaim.Compacted.class, reclaimer.reclaim(harness.database(), SETTINGS),
                "a busy gate is no failure: no six-hour pause");
    }

    @Test
    public void writesDuringACompactionWaitAndThenSucceed() throws Exception {
        open(true);
        SqliteFiles.fill(harness.database(), 6_000, 2_000);
        SqliteFiles.bloat(harness.database(), 6_000, 2_000);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Reclaim> compaction = pool.submit(() -> reclaimer.reclaim(harness.database(), SETTINGS));
            Future<Integer> writer = pool.submit(() -> {
                int written = 0;
                while (!compaction.isDone() || written < 50) {
                    harness.database().transaction(connection -> {
                        try (var statement = connection.createStatement()) {
                            statement.executeUpdate("INSERT INTO " + SqliteFiles.FILLER + " (b) VALUES (x'01')");
                        }
                        return null;
                    });
                    written++;
                }
                return written;
            });
            assertInstanceOf(Reclaim.Compacted.class, compaction.get(60, TimeUnit.SECONDS));
            int written = writer.get(60, TimeUnit.SECONDS);
            assertEquals(6_000L + written, (long) harness.database().<Long>read(connection -> {
                try (var statement = connection.createStatement();
                        var rows = statement.executeQuery("SELECT COUNT(*) FROM " + SqliteFiles.FILLER)) {
                    rows.next();
                    return rows.getLong(1);
                }
            }), "no write failed or was lost");
        }
    }

    private void open(boolean legacy) throws SQLException {
        if (legacy) {
            SqliteFiles.legacy(folder);
        }
        harness = SqliteHarness.open(folder);
        archive = Archives.create();
        store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), archive);
        reclaimer = new SpaceReclaimer(Clock.systemUTC());
        ServerNode node = harness.register("survival", "survival");
        Random random = new Random(5);
        List<PendingEvent> events = new ArrayList<>();
        for (int i = 0; i < 1_500; i++) {
            Actor actor = Actor.player(new UUID(0, 1 + random.nextInt(4)), "player");
            long position = BlockPositions.pack(random.nextInt(64), 64, random.nextInt(64));
            events.add(new PendingEvent(EventIds.stamp(T0 + i * 7_000L, 0), "world", position, actor,
                    Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0,
                    i % 10 == 0 ? new byte[] {2, (byte) i, 7} : null));
        }
        store.write(harness.shard(), node, "survival", events);
        // Two full segments; the youngest 500 stay hot.
        while (archive.compact(harness.shard(), SETTINGS, T0 + 1_000 * 7_000L + 60_000) > 0) {
            // Pack what is old enough.
        }
    }

    private List<String> everything() throws SQLException {
        List<StoredEvent> found = store.find(harness.shard(), LookupQuery.at(new Area.Everywhere()), ALL, 0, 10_000,
                true);
        return found.stream().map(event -> event.id() + " " + event.world() + " " + event.position() + " "
                + event.actor() + " " + event.action() + " " + event.subject() + " " + Arrays.toString(event.data()))
                .toList();
    }

    private long hotRows() throws SQLException {
        return harness.database().read(connection -> {
            try (var statement = connection.createStatement();
                    var rows = statement.executeQuery("SELECT COUNT(*) FROM " + harness.database().tables().event())) {
                rows.next();
                return rows.getLong(1);
            }
        });
    }

    private SqliteUsage usage() throws SQLException {
        return harness.database().read(SqliteSpace::usage);
    }

    private static SpaceReclaimer.Limits limits(long reserve, int stepPages, long maxLive) {
        return new SpaceReclaimer.Limits(reserve, 0, stepPages, Duration.ofSeconds(10), 1L << 30, 256 * MIB, maxLive,
                Duration.ofSeconds(30), Duration.ofHours(6));
    }

    /** Waits for a latch inside SQL work, which may throw only {@link SQLException}. */
    private static boolean await(CountDownLatch latch) throws SQLException {
        try {
            return latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException(e);
        }
    }
}
