package gg.moonrise.hawkeye.core.queue.spool;

import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.codec.SpoolCodec;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

/**
 * Files of events that wait for the database ({@code plugins/Hawkeye/spool/}): it cannot be reached, or the server
 * stopped before they were written. The writer stores and deletes them once the database takes them
 * ({@link SpoolBacklog}). A file is written to a temporary name, synced to the disk and moved into place, so neither
 * a crash nor a power cut leaves a half file to replay.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class EventSpool {

    /** The spool folder inside the plugin folder. */
    public static final String FOLDER = "spool";

    private static final String SUFFIX = ".spool";
    private static final String TEMPORARY = ".tmp";

    /** What an outage leaves free on the disk: the server needs it to save its worlds. */
    private static final long RESERVED_BYTES = 512L * 1024 * 1024;

    private final @NotNull JavaPlugin plugin;
    private final @NotNull Clock clock;
    /** No two files get the same name, however coarse the timer is: the second would replace the first. */
    private final AtomicLong lastName = new AtomicLong(Long.MIN_VALUE);

    /**
     * Writes events to a new spool file.
     *
     * @param events the events
     * @return the file
     * @throws IOException when the file cannot be written
     */
    public @NotNull Path write(@NotNull List<PendingEvent> events) throws IOException {
        Path file = next();
        write(file, events);
        return file;
    }

    /**
     * Names a new spool file, which sorts after the earlier ones.
     *
     * @return the file, not written yet
     */
    public @NotNull Path next() {
        long name = lastName.updateAndGet(last -> Math.max(last + 1, System.nanoTime()));
        return folder().resolve("events-" + clock.millis() + "-" + name + SUFFIX);
    }

    /**
     * Writes a spool file, in place of what it held before. Once this returns, the events are on the disk.
     *
     * @param file   the file, from {@link #next()}
     * @param events all its events
     * @return the size of the file
     * @throws IOException when it cannot be written; what it held before is still there
     */
    public int write(@NotNull Path file, @NotNull List<PendingEvent> events) throws IOException {
        Path folder = folder();
        Files.createDirectories(folder);
        Path temporary = folder.resolve(file.getFileName() + TEMPORARY);
        byte[] content = SpoolCodec.encode(events);
        try {
            // Not a FileChannel: one closes when its thread is interrupted, as at the end of a shutdown.
            try (FileOutputStream out = new FileOutputStream(temporary.toFile())) {
                out.write(content);
                out.getFD().sync();
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            deleteQuietly(temporary, e);
            throw e;
        }
        syncFolder(folder);
        return content.length;
    }

    /**
     * Makes sure that an outage does not fill the disk.
     *
     * @throws IOException when little space is left
     */
    public void requireFreeSpace() throws IOException {
        Path folder = folder();
        Files.createDirectories(folder);
        if (Files.getFileStore(folder).getUsableSpace() < RESERVED_BYTES) {
            throw new IOException("the disk has less than " + RESERVED_BYTES / (1024 * 1024) + " MB left");
        }
    }

    /**
     * The size of a spool file.
     *
     * @param file the file
     * @return its bytes
     * @throws IOException when it cannot be read
     */
    public int size(@NotNull Path file) throws IOException {
        return Math.toIntExact(Files.size(file));
    }

    /**
     * The spool files waiting to be replayed, oldest first.
     *
     * @return the files
     * @throws IOException when the folder cannot be listed
     */
    public @NotNull List<Path> files() throws IOException {
        return list(SUFFIX);
    }

    /**
     * Deletes what a crash left of a file that was being written; its events were not in the spool yet.
     *
     * @throws IOException when the folder cannot be listed or such a file cannot be deleted
     */
    public void deleteUnfinished() throws IOException {
        for (Path file : list(SUFFIX + TEMPORARY)) {
            Files.deleteIfExists(file);
        }
    }

    /**
     * Reads a spool file.
     *
     * @param file the file
     * @return its events
     * @throws IOException when the file cannot be read
     */
    public @NotNull List<PendingEvent> read(@NotNull Path file) throws IOException {
        return SpoolCodec.decode(Files.readAllBytes(file));
    }

    /**
     * Deletes a replayed spool file.
     *
     * @param file the file
     * @throws IOException when it cannot be deleted
     */
    public void delete(@NotNull Path file) throws IOException {
        Files.deleteIfExists(file);
    }

    /**
     * Moves an unreadable spool file aside so it is not retried forever.
     *
     * @param file the file
     * @throws IOException when it cannot be moved
     */
    public void quarantine(@NotNull Path file) throws IOException {
        Files.move(file, file.resolveSibling(file.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
    }

    private @NotNull List<Path> list(@NotNull String suffix) throws IOException {
        Path folder = folder();
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(file -> file.getFileName().toString().endsWith(suffix)).sorted().toList();
        }
    }

    /** Makes the new name of a file last through a power cut. Windows opens no folder, and does so by itself. */
    private static void syncFolder(@NotNull Path folder) {
        try (FileChannel channel = FileChannel.open(folder, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException e) {
            log.debug("Could not sync the spool folder", e);
        }
    }

    private static void deleteQuietly(@NotNull Path file, @NotNull IOException cause) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            cause.addSuppressed(e);
        }
    }

    private @NotNull Path folder() {
        return plugin.getDataPath().resolve(FOLDER);
    }
}
