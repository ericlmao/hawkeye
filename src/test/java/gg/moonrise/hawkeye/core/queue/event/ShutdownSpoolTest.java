package gg.moonrise.hawkeye.core.queue.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.spool.EventSpool;
import gg.moonrise.hawkeye.core.queue.spool.SpoolBacklog;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.DatabaseFactory;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.QueuedEdit;
import gg.moonrise.hawkeye.entity.event.QueuedEvent;
import gg.moonrise.hawkeye.entity.event.QueuedPair;
import gg.moonrise.hawkeye.entity.storage.WriterStats;
import gg.moonrise.hawkeye.core.diagnostic.ConsoleLines;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * A server that stops while more waits than the database takes in time. An edit of four million blocks used to become
 * events all at once then, and none of them was on disk when the server had stopped waiting.
 */
public class ShutdownSpoolTest {

    private static final int PART = 4_096;
    private static final Actor EDITOR = Actor.source("worldedit");

    private TestHawkeyePlugin plugin;
    private HawkeyeConfigProvider config;
    private EventQueue queue;

    @BeforeEach
    public void setUp() throws IOException {
        MockBukkit.mock();
        plugin = TestPlugins.load();
        TestPlugins.awaitStorage();
        TestPlugins.flush();
        configure(1);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void anEditGoesToDiskPartByPartAndWhatTheTimeIsTooShortForCostsNothingElse() throws Exception {
        EventWriter writer = writer(neverReady());
        int fast = 70;
        long[] most = new long[1];
        Edit edit = new Edit(1_000, 1_000 * PART, part -> {
            most[0] = Math.max(most[0], (long) part * PART - writer.stats().spooled());
            if (part >= fast) {
                pause(200);
            }
        });
        queue.offer(edit, true);
        int single = 300;
        for (int i = 0; i < single; i++) {
            queue.offer(new Item(stamp(), i));
        }

        try (ConsoleLines console = ConsoleLines.attach()) {
            writer.onEnable();
            writer.onDisable();
            WriterStats stats = writer.stats();
            assertTrue(edit.taken > fast && edit.left() > 0, "parts: " + edit.taken);
            assertEquals(edit.taken * PART + single, stats.spooled());
            assertEquals(edit.left(), stats.dropped());
            assertEquals(0, stats.queued());
            assertEquals(1, said(console, edit.left() + " changed block(s) are not logged"));
            assertEquals(0, said(console, "did not stop in time"));
        }
        assertTrue(most[0] < 55 * PART, "events in memory at once: " + most[0]);

        Set<Long> stamps = new HashSet<>();
        long[] edited = new long[single];
        EventSpool spool = TestPlugins.bean(EventSpool.class);
        for (Path file : spool.files()) {
            for (PendingEvent event : spool.read(file)) {
                assertTrue(stamps.add(event.stamp()), "a stamp twice");
                int x = BlockPositions.x(event.position());
                if (!event.actor().equals(EDITOR)) {
                    assertNotNull(event.data());
                    assertTrue(edited[x] > 0 && event.stamp() > edited[x], "a player's event after the edit's there");
                } else if (x < single && BlockPositions.z(event.position()) == 0) {
                    edited[x] = event.stamp();
                }
            }
        }
        assertEquals(edit.taken * PART + single, stamps.size());
    }

    /** What five seconds cannot spool is begun sooner, instead of being written slowly until too little is left. */
    @Test
    public void theDatabaseGetsNoMoreOnceTheSpoolNeedsTheTimeAndAnEditGoingOnIsStillRecorded() throws Exception {
        configure(5);
        StorageManager storage = TestPlugins.bean(StorageManager.class);
        slowInserts(TestPlugins.awaitStorage());
        EventWriter writer = writer(storage);
        Edit later = new Edit(1, PART, part -> {
        });
        // Few events, but as far as anyone can tell before they are made there are ten million.
        queue.offer(new Edit(20, 10_000_000, part -> {
            if (part == 19) {
                queue.offer(later, true);
            }
        }), true);
        writer.onEnable();
        long start = System.nanoTime();
        writer.onDisable();
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertTrue(waited < 4_000, "stopped after " + waited + " ms");
        WriterStats stats = writer.stats();
        assertEquals(21 * PART, stats.written() + stats.spooled(), stats.toString());
        assertEquals(0, stats.dropped());
    }

    @Test
    public void whatCannotBeSpooledIsCountedToTheLastBlock() throws Exception {
        // A file in the place of the folder.
        Files.writeString(plugin.getDataPath().resolve(EventSpool.FOLDER), "");
        EventWriter writer = writer(neverReady());
        queue.offer(new Item(stamp(), 1));
        queue.offer(new Edit(40, 40 * PART, part -> {
        }), true);
        queue.offer(new Item(stamp(), 2));

        try (ConsoleLines console = ConsoleLines.attach()) {
            writer.onEnable();
            writer.onDisable();
            assertEquals(1, said(console, "Could not spool " + (40 * PART + 2) + " unwritten event(s)"));
        }
        assertEquals(0, writer.stats().spooled());
        assertEquals(0, writer.stats().queued());
    }

    @Test
    public void whatHoppersMoveIsAddedUpAcrossFiles() {
        queue.offer(placed(stamp(), 9));
        for (int i = 0; i < 2; i++) {
            queue.offer(new QueuedPair(moved(Action.CONTAINER_WITHDRAW, 1), moved(Action.CONTAINER_DEPOSIT, 2)));
        }
        EventIntake intake = new EventIntake();
        long far = System.nanoTime() + TimeUnit.MINUTES.toNanos(1);
        while (intake.takeLast(queue, TestPlugins.bean(EventClock.class).millis(), 2, 5, far, far).more()) {
            assertTrue(intake.head(9).size() <= 1, "held back while more may come");
        }
        intake.stop();
        assertEquals(List.of("BLOCK_PLACE 0", "CONTAINER_DEPOSIT 2", "CONTAINER_WITHDRAW 2"), intake.head(9).stream()
                .map(event -> event.action() + " " + event.amount()).sorted().toList());
    }

    private void configure(int timeoutSeconds) throws IOException {
        JavaPlugin other = MockBukkit.createMockPlugin("Settings" + timeoutSeconds);
        Files.createDirectories(other.getDataPath());
        Files.writeString(other.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE),
                "writer:\n  batch-size: 500\n  shutdown-timeout-seconds: " + timeoutSeconds + "\n");
        config = new HawkeyeConfigProvider(other, name -> Optional.empty());
        config.load();
        queue = new EventQueue(config);
    }

    private @NotNull EventWriter writer(@NotNull StorageManager storage) {
        return new EventWriter(queue, storage, TestPlugins.bean(EventStore.class),
                new SpoolBacklog(TestPlugins.bean(EventSpool.class)), TestPlugins.bean(EventClock.class), config);
    }

    /** A database that is still connecting. */
    private @NotNull StorageManager neverReady() {
        return new StorageManager(plugin, config, TestPlugins.bean(DatabaseFactory.class),
                TestPlugins.bean(DictionaryRepository.class), TestPlugins.bean(ActorRepository.class),
                TestPlugins.bean(ServerRepository.class), TestPlugins.bean(HawkeyeExecutors.class),
                TestPlugins.bean(Clock.class));
    }

    private static long said(@NotNull ConsoleLines console, @NotNull String text) {
        return console.events().stream()
                .filter(event -> event.getMessage().getFormattedMessage().contains(text)).count();
    }

    private static void slowInserts(@NotNull StorageState.Ready ready) throws SQLException {
        Database database = ready.home().database();
        database.transaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                return statement.execute("CREATE TRIGGER slow_stop BEFORE INSERT ON " + database.sql().tables().event()
                        + " BEGIN SELECT count(*) FROM (WITH RECURSIVE slow(x) AS (SELECT 1 UNION ALL SELECT x + 1"
                        + " FROM slow WHERE x < 3000) SELECT x FROM slow); END");
            }
        });
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static long stamp() {
        return TestPlugins.bean(EventClock.class).next();
    }

    private static @NotNull PendingEvent placed(long stamp, int x) {
        return new PendingEvent(stamp, "world", BlockPositions.pack(x, 0, 0), Actors.NATURE, Action.BLOCK_PLACE,
                "minecraft:stone", "minecraft:air", 0, null);
    }

    private static @NotNull PendingEvent moved(@NotNull Action action, int x) {
        return new PendingEvent(stamp(), "world", BlockPositions.pack(x, 0, 0), Actors.HOPPER, action,
                "minecraft:diamond", "minecraft:chest", 1, null);
    }

    /** An edit with one event for each block, some thousands a part. */
    private static final class Edit implements QueuedEdit {

        private final int parts;
        private final int blocks;
        private final IntConsumer onPart;
        private final long stamp = stamp();
        private int taken;

        private Edit(int parts, int blocks, @NotNull IntConsumer onPart) {
            this.parts = parts;
            this.blocks = blocks;
            this.onPart = onPart;
        }

        @Override
        public int blocks() {
            return blocks;
        }

        @Override
        public int left() {
            return (parts - taken) * PART;
        }

        @Override
        public boolean take(@NotNull List<PendingEvent> events) {
            onPart.accept(taken);
            for (int i = 0; i < PART; i++) {
                events.add(new PendingEvent(stamp, "world", BlockPositions.pack(i, 0, taken), EDITOR,
                        Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, null));
            }
            return ++taken < parts;
        }
    }

    /**
     * An event whose payload is encoded when it is taken.
     *
     * @param stamp when it was captured
     * @param x     where
     */
    private record Item(long stamp, int x) implements QueuedEvent {

        @Override
        public @NotNull PendingEvent resolve() {
            return event(new byte[] {1});
        }

        @Override
        public int prepare() {
            return 1;
        }

        @Override
        public boolean encoded() {
            return false;
        }

        @Override
        public @NotNull PendingEvent resolveWithoutItems() {
            return event(null);
        }

        private @NotNull PendingEvent event(byte[] data) {
            return new PendingEvent(stamp, "world", BlockPositions.pack(x, 0, 0), Actors.NATURE,
                    Action.CONTAINER_DEPOSIT, "minecraft:diamond_sword", null, 1, data);
        }
    }
}
