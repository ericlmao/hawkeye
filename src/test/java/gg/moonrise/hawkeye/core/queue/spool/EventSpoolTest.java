package gg.moonrise.hawkeye.core.queue.spool;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

/** The files and their backlog alone, without a writer or a database. */
public class EventSpoolTest {

    private static final long NOW = EventIds.EPOCH_MILLIS + 86_400_000L * 400;

    @TempDir
    private Path folder;

    private EventSpool spool;

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        spool = new EventSpool(MockBukkit.createMockPlugin("Hawkeye"),
                Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    /**
     * Two files of one name would be one: the second would replace the events of the first. Each write also asks for
     * its folder to be synced, where the system can do that; the JDK records each such request that succeeded. Windows
     * opens no folder, and the write works without.
     */
    @Test
    public void filesOfTheSameMillisecondAreAllKeptInOrderAndTheirFolderIsSyncedEachTime() throws Exception {
        assertEquals(List.of(), spool.files(), "no folder yet");
        Path recorded = folder.resolve("forced.jfr");
        Path first;
        Path second;
        try (Recording recording = new Recording()) {
            recording.enable("jdk.FileForce").withoutThreshold();
            recording.start();
            first = spool.write(List.of(placed(1), placed(2)));
            second = spool.write(List.of(placed(3)));
            recording.stop();
            recording.dump(recorded);
        }
        Files.writeString(first.resolveSibling("notes.txt"), "not of the spool");

        assertEquals(List.of(first, second), spool.files());
        assertEquals(List.of(placed(1), placed(2)), spool.read(first));
        assertEquals(List.of(placed(3)), spool.read(second));
        String written = first.getParent().toString();
        assertEquals(canSync(first.getParent()) ? 2 : 0, RecordingFile.readAllEvents(recorded).stream()
                .filter(event -> written.equals(event.getString("path")) && event.getBoolean("metaData")).count());
    }

    /** An outage from its first event to its last stored file: which file is next, and what still waits and fits. */
    @Test
    public void theBacklogOffersEachFileInItsTurnAndCountsWhatWaitsUntilAllIsStored() throws Exception {
        SpoolBacklog backlog = new SpoolBacklog(spool);
        backlog.scan(() -> true);
        assertTrue(backlog.done());
        long emptyBytes = backlog.roomBytes();

        byte[] payload = PayloadCodec.encode(new Payload.Text("a line of chat"));
        backlog.add(List.of(placed(1, payload)));
        backlog.add(List.of(placed(2)));
        Path shared = spool.files().getFirst();
        assertEquals(List.of(shared), spool.files(), "both are in one file");
        assertEquals(SpoolBacklog.FILE_EVENTS - 2, backlog.room());
        assertEquals(emptyBytes - Files.size(shared), backlog.roomBytes());

        Path own = backlog.addFile(List.of(placed(3), placed(4), placed(5), placed(6)));
        assertEquals(6, backlog.waiting());
        SpoolBacklog.Addition begun = backlog.begin(List.of(placed(7), placed(8)));
        int size = begun.write();
        assertEquals(6, backlog.waiting(), "not counted before it is known to be written");
        backlog.added(begun, size);
        assertEquals(8, backlog.waiting());
        Path last = spool.files().getLast();
        assertEquals(List.of(shared, own, last), spool.files());
        assertFull(backlog, Files.size(shared) + Files.size(own) + Files.size(last));

        assertEquals(Optional.of(shared), backlog.next(NOW, false), "the oldest");
        backlog.postpone(shared, NOW + 1);
        assertTrue(backlog.stuck());
        assertEquals(Optional.of(own), backlog.next(NOW, false), "a refused file does not hold up the others");
        assertEquals(Optional.of(shared), backlog.next(NOW + 1, false), "its turn again");
        backlog.attempted(shared);
        backlog.attempted(own);
        assertEquals(Optional.of(last), backlog.next(NOW, true), "in an outage the one tried least");

        backlog.storedPart(own, 1);
        assertEquals(7, backlog.waiting());
        backlog.storedPart(own, 3);
        assertEquals(3, backlog.storedPart(own));
        assertEquals(5, backlog.waiting());
        backlog.stored(own);
        assertEquals(4, backlog.waiting(), "only its fourth event was left");

        List<PendingEvent> kept = backlog.read(shared).orElseThrow();
        assertArrayEquals(payload, kept.getFirst().data());
        assertEquals(placed(2), kept.getLast());
        backlog.stored(shared);
        assertFalse(backlog.stuck());
        assertEquals(List.of(last), spool.files());
        assertEquals(2, backlog.waiting());
        assertFull(backlog, Files.size(last));
        assertFalse(backlog.done());

        backlog.stored(last);
        assertEquals(List.of(), spool.files());
        assertEquals(0, backlog.waiting());
        assertTrue(backlog.done());
    }

    /** Whether this system syncs a folder at all, found out without the spool. */
    private static boolean canSync(@NotNull Path directory) {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** The files take exactly these bytes: a limit of as many is reached, and one of a byte more is not. */
    private static void assertFull(@NotNull SpoolBacklog backlog, long bytes) {
        assertThrows(IOException.class, () -> backlog.requireRoom(bytes));
        assertDoesNotThrow(() -> backlog.requireRoom(bytes + 1));
    }

    private static @NotNull PendingEvent placed(int x) {
        return placed(x, null);
    }

    private static @NotNull PendingEvent placed(int x, byte @Nullable [] payload) {
        return new PendingEvent(EventIds.stamp(NOW, x), "world", BlockPositions.pack(x, 64, 0), Actor.source("tnt"),
                Action.BLOCK_PLACE, "minecraft:stone", "minecraft:air", 0, payload);
    }
}
