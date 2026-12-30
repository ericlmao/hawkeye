package gg.moonrise.hawkeye.core.queue.spool;

import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The events that wait in spool files for the database: those of this run's outage and those an earlier run left
 * behind. They carry their final stamps, so they are stored as they are and never renumbered.
 *
 * <p>Events are added to the newest file until it is full or the database is tried with it: the file is written anew
 * with all its events and moved into place, so it is whole at any moment, and not every second of an outage leaves a
 * file of its own. A file added to this way holds at most {@link #FILE_EVENTS}, which are stored in one transaction.
 *
 * <p>Used by the writer thread only; {@link #waiting()} may be read from any thread.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class SpoolBacklog {

    /** The most events in a file that events are added to. */
    public static final int FILE_EVENTS = 2_000;

    /** No more events are added to a file of this size: every addition writes all of it again. */
    private static final int FILE_BYTES = 1024 * 1024;

    private final @NotNull EventSpool spool;
    /** The files not stored yet, oldest first. */
    private final NavigableMap<Path, SpoolFile> files = new TreeMap<>();
    /** The newest file and its events while it has room for more. */
    private @Nullable OpenFile open;
    private boolean scanned;
    private long newestSlot = -1;
    private long bytes;
    /** How many of the files are refused. */
    private int refused;
    private volatile int waiting;

    /**
     * Reads the files in the folder that are not known yet, for {@link #newestSlot()} and {@link #waiting()}. A
     * damaged one is moved aside.
     *
     * @param goOn asked before every file, since many can take a while; once it says no, the rest stays unknown and
     *             {@link #scanned()} is {@code false}
     * @throws IOException when the folder or a file cannot be read, so what is left is unknown; the files stay, and
     *                     those that could be read are known from now on
     */
    public void scan(@NotNull BooleanSupplier goOn) throws IOException {
        IOException failed = null;
        try {
            spool.deleteUnfinished();
            for (Path file : spool.files()) {
                if (!goOn.getAsBoolean()) {
                    return;
                }
                if (files.containsKey(file)) {
                    continue;
                }
                try {
                    List<PendingEvent> events = spool.read(file);
                    events.forEach(event -> newestSlot = Math.max(newestSlot, EventIds.stampSlot(event.stamp())));
                    put(new SpoolFile(file, events.size(), spool.size(file)));
                } catch (RuntimeException e) {
                    quarantine(file, e);
                } catch (IOException e) {
                    failed = e;
                }
            }
        } catch (IOException e) {
            failed = e;
        }
        scanned = failed == null;
        if (failed != null) {
            throw unreadable(failed);
        }
    }

    /**
     * Whether every file an earlier run left behind has been read, so that {@link #waiting()} is complete.
     *
     * @return {@code false} before the first complete {@link #scan()}
     */
    public boolean scanned() {
        return scanned;
    }

    /**
     * Whether nothing waits in the spool, and that is known.
     *
     * @return {@code true} once every file is stored
     */
    public boolean done() {
        return scanned && files.isEmpty();
    }

    /**
     * Whether a file cannot be stored or read although the database works ({@link #postpone}).
     *
     * @return {@code true} while such a file waits
     */
    public boolean stuck() {
        return refused > 0;
    }

    /**
     * How many events wait in the known files. May be read from any thread.
     *
     * @return the count
     */
    public int waiting() {
        return waiting;
    }

    /**
     * The newest slot among the events of an earlier run read so far.
     *
     * @return the slot, or -1 when none was read
     */
    public long newestSlot() {
        return newestSlot;
    }

    /**
     * Makes sure that more events may be kept on disk.
     *
     * @param maxBytes how large the spool may become
     * @throws IOException when it is that large, or the disk is nearly full; the message says which
     */
    public void requireRoom(long maxBytes) throws IOException {
        if (bytes >= maxBytes) {
            throw new IOException("the spool has reached writer.max-spool-megabytes");
        }
        spool.requireFreeSpace();
    }

    /**
     * How many events {@link #add} takes at once.
     *
     * @return the count, at least 1
     */
    public int room() {
        return FILE_EVENTS - (open == null ? 0 : open.events().size());
    }

    /**
     * How many bytes of payloads {@link #add} is to take at once: a file is encoded in memory, and every addition
     * writes all of it again.
     *
     * @return the bytes, at least 1; the last event may go past them, however large it is
     */
    public long roomBytes() {
        return Math.max(1, FILE_BYTES - (open == null ? 0 : open.bytes()));
    }

    /**
     * Keeps events on disk, in the newest file. When this returns they survive a crash of the server.
     *
     * @param events the events, at most {@link #room()}
     * @throws IOException when they cannot be written; none of them is kept then, and what was kept before stays
     */
    public void add(@NotNull List<PendingEvent> events) throws IOException {
        OpenFile file = open == null ? new OpenFile(spool.next(), List.of(), 0) : open;
        List<PendingEvent> all = new ArrayList<>(file.events());
        all.addAll(events);
        int size = spool.write(file.path(), all);
        put(new SpoolFile(file.path(), all.size(), size));
        open = all.size() >= FILE_EVENTS || size >= FILE_BYTES ? null
                : new OpenFile(file.path(), all, size);
    }

    /**
     * Keeps events on disk in a file of their own, to which nothing is added.
     *
     * @param events the events, any number
     * @return the file
     * @throws IOException when it cannot be written; none of the events is kept then
     */
    public @NotNull Path addFile(@NotNull List<PendingEvent> events) throws IOException {
        Addition file = begin(events);
        added(file, file.write());
        return file.path;
    }

    /**
     * Begins a file of its own that another thread writes, at shutdown: {@link Addition#write()} there, then
     * {@link #added} here.
     *
     * @param events the events, any number
     * @return the file, named after all that were begun before
     */
    public @NotNull Addition begin(@NotNull List<PendingEvent> events) {
        return new Addition(spool, spool.next(), events);
    }

    /**
     * Counts a file that was written.
     *
     * @param file the file
     * @param size its bytes, from {@link Addition#write()}
     */
    public void added(@NotNull Addition file, int size) {
        put(new SpoolFile(file.path, file.events.size(), size));
    }

    /**
     * The file to store next.
     *
     * @param nowMillis the time
     * @param outage    whether the database takes no writes as far as is known: then the file that was tried least,
     *                  since one that is refused for what is in it would keep the others from showing that the
     *                  database works again. Otherwise the oldest that is not to wait ({@link #postpone})
     * @return the file; empty when none is to be tried now
     */
    public @NotNull Optional<Path> next(long nowMillis, boolean outage) {
        return (outage ? files.values().stream().min(Comparator.comparingInt(file -> file.attempts))
                : files.values().stream().filter(file -> file.retryAtMillis <= nowMillis).findFirst())
                .map(file -> file.path);
    }

    /**
     * Reads a file to store it. From now on nothing is added to it.
     *
     * @param file the file
     * @return its events; empty when it is damaged or gone, so that it is no longer waited for
     * @throws IOException when it cannot be read; it stays
     */
    public @NotNull Optional<List<PendingEvent>> read(@NotNull Path file) throws IOException {
        if (open != null && open.path().equals(file)) {
            open = null;
        }
        try {
            return Optional.of(spool.read(file));
        } catch (NoSuchFileException e) {
            log.error("Spool file {} is gone; its events are lost", file.getFileName());
        } catch (IOException e) {
            attempted(file);
            throw unreadable(e);
        } catch (RuntimeException e) {
            quarantine(file, e);
        }
        forget(file);
        return Optional.empty();
    }

    /**
     * Notes that a file is being stored.
     *
     * @param file the file
     */
    public void attempted(@NotNull Path file) {
        SpoolFile known = files.get(file);
        if (known != null) {
            known.attempts++;
        }
    }

    /**
     * How many of a file's events are stored, from the first. The next attempt goes on after them.
     *
     * @param file the file
     * @return the count, 0 before the first of its transactions
     */
    public int storedPart(@NotNull Path file) {
        SpoolFile known = files.get(file);
        return known == null ? 0 : known.stored;
    }

    /**
     * Notes how many of a file's events are stored. This is known until the server stops.
     *
     * @param file  the file
     * @param count how many, from the first
     */
    public void storedPart(@NotNull Path file, int count) {
        SpoolFile known = files.get(file);
        if (known != null) {
            waiting -= count - known.stored;
            known.stored = count;
        }
    }

    /**
     * Leaves a file alone for a while: the database works, but not for this one. It counts as {@link #stuck()} until it
     * is {@link #stored}.
     *
     * @param file        the file
     * @param untilMillis when it may be tried again
     */
    public void postpone(@NotNull Path file, long untilMillis) {
        SpoolFile known = files.get(file);
        if (known != null) {
            known.retryAtMillis = untilMillis;
            refused += known.refused ? 0 : 1;
            known.refused = true;
        }
    }

    /**
     * Deletes a file whose events are stored.
     *
     * @param file the file
     */
    public void stored(@NotNull Path file) {
        forget(file);
        try {
            spool.delete(file);
        } catch (IOException e) {
            log.warn("Could not delete replayed spool file {}", file.getFileName(), e);
        }
    }

    private void put(@NotNull SpoolFile file) {
        SpoolFile before = files.put(file.path, file);
        bytes += file.bytes - (before == null ? 0 : before.bytes);
        waiting += file.events - (before == null ? 0 : before.events);
    }

    private void forget(@NotNull Path file) {
        SpoolFile known = files.remove(file);
        if (known != null) {
            bytes -= known.bytes;
            waiting -= known.events - known.stored;
            refused -= known.refused ? 1 : 0;
        }
    }

    private static @NotNull IOException unreadable(@NotNull IOException cause) {
        return new IOException("the spool cannot be read (" + cause + ")", cause);
    }

    private void quarantine(@NotNull Path file, @NotNull RuntimeException damage) {
        log.error("Spool file {} is damaged; moving it aside", file.getFileName(), damage);
        try {
            spool.quarantine(file);
        } catch (IOException e) {
            log.error("Could not move spool file {} aside", file.getFileName(), e);
        }
    }

    /** A file that is about to be written. */
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Addition {

        private final @NotNull EventSpool spool;
        private final @NotNull Path path;
        private final @NotNull List<PendingEvent> events;

        /**
         * Writes the file. May be called from any thread. When it returns the events survive a crash of the server.
         *
         * @return the size of the file
         * @throws IOException when it cannot be written; none of the events is kept then
         */
        public int write() throws IOException {
            return spool.write(path, events);
        }

        /**
         * What the file holds.
         *
         * @return the events
         */
        public @NotNull List<PendingEvent> events() {
            return events;
        }
    }

    /**
     * The newest file while it has room.
     *
     * @param path   the file
     * @param events what it holds
     * @param bytes  its size
     */
    private record OpenFile(@NotNull Path path, @NotNull List<PendingEvent> events, int bytes) {
    }

    /** A file that waits for the database. */
    @RequiredArgsConstructor
    private static final class SpoolFile {

        private final @NotNull Path path;
        private final int events;
        private final int bytes;
        /** How many of its events are stored, from the first. */
        private int stored;
        /** How often it was tried. */
        private int attempts;
        /** Whether it could not be stored or read although the database works. */
        private boolean refused;
        /** Not to be tried before, Unix milliseconds. */
        private long retryAtMillis;
    }
}
