package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.config.file.WriterSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.core.queue.spool.EventSpool;
import gg.moonrise.hawkeye.core.queue.spool.SpoolReplay;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.storage.SaveFailure;
import gg.moonrise.hawkeye.entity.storage.SaveResult;
import gg.moonrise.hawkeye.entity.storage.WriterStats;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.log.LogMarkers;
import gg.moonrise.hawkeye.util.serialize.StackSizes;
import gg.moonrise.moss.spring.Disableable;
import gg.moonrise.moss.spring.Enableable;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The single writer thread. It sleeps until a batch is full, the flush interval passes or someone
 * asks for a flush, then writes what is ready in batches of {@code writer.batch-size}.
 *
 * <p>Captured events pass through an {@link IdAssigner} first, which gives every event of a second
 * that second and its rank in the fixed order the archive reproduces (docs/architecture.md, "Event
 * id"). A second is written once it has closed; a flush request and shutdown take every second at
 * once, so nothing captured before them is held back. A failed batch already carries its final stamps
 * and is retried unchanged with back-off (the queue keeps accepting events up to its capacity), so a
 * database restart loses nothing and a retry writes the same ids. On disable it drains the queue for
 * up to {@code writer.shutdown-timeout-seconds} and spools the rest, numbered, to disk; the next start
 * writes the spool as it is ({@link SpoolReplay}).
 *
 * <p>What hoppers and droppers move is held back for up to {@code logging.hopper-merge-seconds} and added up
 * ({@link MoveMerger}); a flush request and shutdown end that too.
 *
 * <p>Before the first event is numbered, the assigner's floor is set past the newest slot already in
 * the home database or the spool, so a restart or a clock that stepped back never reuses a rank, and
 * new events never share a second with spooled ones. That is why captured events do not wait for the
 * spool: a file that cannot be written yet is tried again later while logging goes on.
 *
 * <p>{@link #flush()} gives read-your-writes: lookups call it first, so they see every event captured
 * before the command. {@link #save()} does the same for what must not miss an event (rollbacks) and says whether
 * everything is stored.
 *
 * <p>While the database is not ready the writer sleeps a flush interval at a time, and after a failed batch
 * it backs off; neither sleep is cut short by a backed-up queue (only by a flush request, the database
 * becoming ready or shutdown), so an outage costs no CPU and the retries really slow down. A flush request
 * is answered as soon as its attempt is over: when that failed, a lookup reads what is already stored and a
 * rollback does not run.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class EventWriter implements Enableable, Disableable {

    private static final long MIN_RETRY_MILLIS = 250;

    /** The fewest events the assigner may hold before the writer stops draining the queue into it. */
    private static final int MIN_HELD = 32_768;

    /**
     * The most events in one transaction on SQLite while more than a batch waits. Every commit writes the index pages
     * it touched again, so a writer that is behind catches up faster with fewer of them.
     */
    private static final int SQLITE_BACKLOG_BATCH = 10_000;

    /** How long such a transaction may take, by the speed of the last one: others wait for the lock, and a shutdown. */
    private static final long SQLITE_BACKLOG_MILLIS = 300;
    private static final long SPOOL_RETRY_MILLIS = 30_000;

    /** A database that has not answered the writer for this long counts as not saving: a locked one fails only later. */
    public static final long UNANSWERED_MILLIS = 5_000;

    /**
     * How long {@link #save()} waits for such an answer. SQLite gives up by itself about as fast; a table locked on
     * MySQL or MariaDB may hold the writer up for hours.
     */
    private static final long PATIENCE_MILLIS = 15_000;

    /** Why nothing is saved while no attempt has failed yet. */
    private static final String NOT_READY = "the database is not ready";
    private static final String STOPPING = "the server is stopping";
    private static final String UNANSWERED = "the database does not answer";

    /**
     * How long past the shutdown deadline the queued items may still be serialized; the rest of the five seconds
     * onDisable waits beyond it is left for numbering and writing the spool.
     */
    private static final long ENCODE_GRACE_NANOS = TimeUnit.SECONDS.toNanos(2);

    private final @NotNull EventQueue queue;
    private final @NotNull StorageManager storage;
    private final @NotNull EventStore store;
    private final @NotNull EventSpool spool;
    private final @NotNull SpoolReplay spoolReplay;
    private final @NotNull EventClock clock;
    private final @NotNull HawkeyeConfigProvider configProvider;

    private final ExecutorService thread = Executors.newSingleThreadExecutor(HawkeyeExecutors.threads("Hawkeye-Writer"));
    private final ConcurrentLinkedQueue<FlushRequest> flushRequests = new ConcurrentLinkedQueue<>();
    /** Requests taken up but not answered yet; used by the writer thread only. */
    private final List<FlushRequest> waiting = new ArrayList<>();
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong batches = new AtomicLong();
    private final AtomicLong spooled = new AtomicLong();
    private final AtomicLong failures = new AtomicLong();
    private final AtomicLong lastFlushMillis = new AtomicLong();
    /** Why events cannot be saved now; {@code null} while everything that was tried is stored. */
    private final AtomicReference<SaveFailure> failure = new AtomicReference<>();
    /** When the statement the writer waits for now began, Unix milliseconds; 0 between them. */
    private volatile long askedSinceMillis;
    private final CompletableFuture<Void> stopped = new CompletableFuture<>();
    /** What hoppers moved lately, waiting to be added up. */
    private final MoveMerger merger = new MoveMerger(event -> StackSizes.of(event.subject(), event.data()));
    /** Encodes what the writer takes next while it writes. */
    private final AheadEncoder ahead = new AheadEncoder();
    private final IdAssigner assigner = new IdAssigner();
    /** Events with final stamps, waiting to be written; the head is the batch being retried. */
    private final ArrayDeque<PendingEvent> numbered = new ArrayDeque<>();
    private volatile boolean running;
    /** When {@link #onDisable} wants the writing to end, in {@link System#nanoTime()}; set before it stops the loop. */
    private volatile long stopAtNanos;
    private volatile int numberedCount;
    /** How many events SQLite would write in {@link #SQLITE_BACKLOG_MILLIS}; 0 before the first batch. */
    private int backlogBatch;
    private int consecutiveFailures;
    private @Nullable Failure lastFailure;
    private boolean spoolReplayed;
    private boolean spoolScanned;
    /** When this run began, Unix milliseconds; what is in the spool then is older. */
    private long startedMillis;
    private long spoolRetryAtMillis;
    private boolean floorSet;
    /**
     * Set once events may be gone that were taken from the queue and not numbered yet, or once the writer has ended:
     * nothing counts as saved from then on, or a rollback would miss them. {@code null} normally.
     */
    private @Nullable SaveFailure damage;
    private volatile long patienceMillis = PATIENCE_MILLIS;
    private volatile long spoolRetryMillis = SPOOL_RETRY_MILLIS;

    /**
     * Shortens the long waits for tests.
     *
     * @param patience   how long {@link #save()} waits for a database without an answer, in milliseconds
     * @param spoolRetry how long after a failed attempt the spool is tried again, in milliseconds
     */
    void tune(long patience, long spoolRetry) {
        patienceMillis = patience;
        spoolRetryMillis = spoolRetry;
    }

    @Override
    public void onEnable() {
        startedMillis = clock.millis();
        running = true;
        storage.ready().thenRun(queue::wake);
        thread.execute(this::run);
    }

    @Override
    public void onDisable() {
        int timeout = configProvider.get().writer().shutdownTimeoutSeconds();
        stopAtNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout);
        running = false;
        queue.wake();
        try {
            stopped.get(timeout + 5L, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.error("The writer did not stop in time; queued events may be lost", e);
            ahead.stop();
        }
        thread.shutdownNow();
    }

    /**
     * Writes everything queued so far, including events of the current second.
     *
     * @return completes when every event queued before the call is written, or the attempt failed
     *         (the events then stay queued and the caller reads what is already stored)
     */
    public @NotNull CompletableFuture<Void> flush() {
        return request(false).thenApply(result -> null);
    }

    /**
     * Writes everything queued so far like {@link #flush()} and tells whether the database now holds every event
     * captured before the call, those an earlier run left in the spool included. With nothing to write it makes a
     * small test write, so a database that takes no writes is noticed too. It waits as long as events are being
     * stored, but not for a single statement the database leaves without an answer.
     *
     * @return the result; never fails exceptionally
     */
    public @NotNull CompletableFuture<SaveResult> save() {
        CompletableFuture<SaveResult> saved = request(true);
        giveUp(saved, patienceMillis);
        return saved;
    }

    /** Looks after the delay, then every second at most, whether the database has stopped answering. */
    private void giveUp(@NotNull CompletableFuture<SaveResult> saved, long delayMillis) {
        // Not on the writer's thread, which hangs in that statement, nor on one that writes to the same database.
        CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS).execute(() -> {
            long since = askedSinceMillis;
            if (saved.isDone()) {
                return;
            }
            if (since > 0 && clock.millis() - since >= patienceMillis) {
                saved.complete(new SaveResult.Unsaved(UNANSWERED, unsavedEvents()));
            } else {
                giveUp(saved, Math.min(patienceMillis, 1_000));
            }
        });
    }

    private @NotNull CompletableFuture<SaveResult> request(boolean tested) {
        FlushRequest request = new FlushRequest(new CompletableFuture<>(), queue.accepted(), tested);
        flushRequests.add(request);
        if (!running) {
            // The loop has ended, or ends right now, and may have released its last requests.
            request.done().complete(unsaved());
        }
        queue.wake();
        return request.done();
    }

    /**
     * The writer's counters.
     *
     * @return a snapshot
     */
    public @NotNull WriterStats stats() {
        return new WriterStats(queued(), unsavedEvents(), written.get(), batches.get(), queue.dropped(),
                spooled.get(), failures.get(), lastFlushMillis.get(), notSaving());
    }

    private @Nullable SaveFailure notSaving() {
        SaveFailure failed = failure.get();
        long since = askedSinceMillis;
        return failed == null && since > 0 && clock.millis() - since >= UNANSWERED_MILLIS
                ? new SaveFailure(UNANSWERED, since) : failed;
    }

    private int queued() {
        return queue.size() + merger.held() + assigner.pending() + numberedCount;
    }

    /**
     * Whether events are on their way into the database, so that one which takes no writes shows by itself. Events
     * still in the queue are not: what hoppers moved may be held back for a minute ({@link MoveMerger}).
     *
     * @return whether such events wait
     */
    public boolean storing() {
        return assigner.pending() + numberedCount > 0;
    }

    /** Events not stored yet: in memory, and in the spool files of an earlier run. */
    private int unsavedEvents() {
        return queued() + spoolReplay.waiting();
    }

    /** The answer to a request whose events are not all stored. */
    private @NotNull SaveResult unsaved() {
        SaveFailure failed = failure.get();
        String reason = failed != null ? failed.reason() : running ? NOT_READY : STOPPING;
        return new SaveResult.Unsaved(reason, unsavedEvents());
    }

    private void run() {
        try {
            while (running) {
                queue.awaitWork(settings().flushIntervalMillis());
                if (!running) {
                    break;
                }
                writeOnce();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | Error e) {
            log.error(LogMarkers.CRASH, "The writer loop failed and stopped", e);
            damage = new SaveFailure("the writer stopped (" + reason(e) + "), restart the server",
                    System.currentTimeMillis());
            failure.set(damage);
        } finally {
            // A loop that ended by itself has the whole timeout left.
            long deadline = running
                    ? System.nanoTime() + TimeUnit.SECONDS.toNanos(settings().shutdownTimeoutSeconds()) : stopAtNanos;
            // From here on flush() answers at once: nothing would complete a request queued later.
            running = false;
            try {
                shutdownDrain(deadline);
            } finally {
                ahead.stop();
                takeRequests();
                release(unsaved());
                stopped.complete(null);
            }
        }
    }

    /**
     * One pass of the loop. An unexpected failure, a server short of memory included, is counted and backed off like
     * a failed batch, so it never ends the writer while events are still captured and flushes still wait for it.
     */
    private void writeOnce() throws InterruptedException {
        Pass pass;
        try {
            pass = writeAvailable();
        } catch (RuntimeException | Error e) {
            if (countFailure(Failure.LOOP, e)) {
                log.error("The writer loop failed (attempt {}), retrying", consecutiveFailures, e);
            }
            pass = Pass.FAILED;
        }
        // Answered before any sleep: a failed attempt's callers read what is stored, not wait out the outage.
        switch (pass) {
            case DONE -> release(stored());
            case NOT_READY -> {
                release(unsaved());
                idle(settings().flushIntervalMillis());
            }
            case FAILED -> {
                release(unsaved());
                backOff();
            }
            case STOPPED -> {
                // The end of the loop answers, once it is known what could still be written.
            }
        }
    }

    /**
     * The answer to a request whose events are written: saved, unless events of an earlier run still wait in the
     * spool or some may be gone. A rollback would miss them just the same.
     */
    private @NotNull SaveResult stored() {
        return spoolReplayed && damage == null ? new SaveResult.Saved() : unsaved();
    }

    /**
     * Writes the spool, then every numbered event, until nothing is ready or a batch fails. Open seconds are
     * numbered too while someone waits for a flush. A flush is answered as soon as the events queued before it are
     * stored: under a steady load (a large edit) the pass itself may go on for minutes. When there was nothing to
     * write, the heartbeat tests that the database takes writes if anything depends on it ({@link #testDue}).
     *
     * @return how the pass ended
     */
    private @NotNull Pass writeAvailable() {
        takeRequests();
        Optional<StorageState.Ready> ready = storage.readyNow();
        if (ready.isEmpty()) {
            return Pass.NOT_READY;
        }
        if (!floorSet && !establishFloor(ready.get())) {
            return Pass.FAILED;
        }
        replaySpool(ready.get());
        boolean wrote = false;
        while (running) {
            takeRequests();
            if (numbered.isEmpty()) {
                takeEvents(clock.millis(), !waiting.isEmpty());
            }
            if (numbered.isEmpty()) {
                if (!wrote && testDue() && !takesWrites(ready.get())) {
                    return Pass.FAILED;
                }
                recovered();
                return Pass.DONE;
            }
            if (!writeNumbered(ready.get(), () -> running)) {
                return Pass.FAILED;
            }
            wrote = true;
            if (numbered.isEmpty() && assigner.pending() == 0 && merger.held() == 0) {
                release(stored(), request -> request.events() <= queue.taken());
            }
        }
        return Pass.STOPPED;
    }

    /** Whether a test write is needed: someone asks, or only it can show that an earlier failure is over. */
    private boolean testDue() {
        return waiting.stream().anyMatch(FlushRequest::tested) || spoolReplayed && failure.get() != damage;
    }

    private boolean takesWrites(@NotNull StorageState.Ready ready) {
        askedSinceMillis = clock.millis();
        try {
            storage.writeHeartbeat(ready);
            consecutiveFailures = 0;
            return true;
        } catch (SQLException | RuntimeException e) {
            if (countFailure(Failure.TEST, e)) {
                log.warn("The database takes no writes (attempt {}): {}", consecutiveFailures, reason(e));
            }
            return false;
        } finally {
            askedSinceMillis = 0;
        }
    }

    /** Forgets the failure once writing works again and nothing an earlier run left is waiting. */
    private void recovered() {
        if (spoolReplayed) {
            failure.set(damage);
        }
    }

    /**
     * Moves events from the queue to the numbered ones. When that fails (the server is out of memory), nobody can
     * tell which of the events on their way are gone.
     *
     * @param now the time
     * @param all whether open seconds are numbered too, and nothing waits in the {@link MoveMerger}
     */
    private void takeEvents(long now, boolean all) {
        try {
            boolean full = fill(now, all);
            number(assigner.take(now, full || all));
        } catch (RuntimeException | Error e) {
            damage = new SaveFailure("some events may be lost (" + reason(e) + "), restart the server", now);
            throw e;
        }
    }

    /**
     * Drains the queue into the assigner while it holds fewer than its limit. What hoppers move waits in the
     * {@link MoveMerger} on the way.
     *
     * @param now the time
     * @param all {@code true} to let nothing wait there (a flush request, shutdown)
     * @return {@code true} when the assigner is full, so open seconds must be taken to make room
     */
    private boolean fill(long now, boolean all) {
        int limit = Math.max(16 * settings().batchSize(), MIN_HELD);
        int room = limit - assigner.pending();
        int seconds = configProvider.get().logging().hopperMergeSeconds();
        if (room > 0) {
            // What this takes now and what it will take next, which is encoded while this is written.
            ahead.start(queue, room + limit);
            assigner.add(merger.add(take(queue, room), seconds));
        }
        assigner.add(all ? merger.all() : merger.due(now, seconds));
        return assigner.pending() >= limit;
    }

    /**
     * Takes events from the queue: as many as there is room for, and one more when the last one is a mover's
     * withdrawal, which its deposit follows. The two ends of a transfer are added up as one only when they are
     * taken together, and a queue longer than the room would cut every other batch between them.
     *
     * @param queue the queue
     * @param room  how many are enough
     * @return the events
     */
    static @NotNull List<PendingEvent> take(@NotNull EventQueue queue, int room) {
        List<PendingEvent> taken = queue.drain(room);
        if (!taken.isEmpty() && MoveMerger.leaves(taken.getLast())) {
            taken.addAll(queue.drain(1));
        }
        return taken;
    }

    private void number(@NotNull List<PendingEvent> events) {
        numbered.addAll(events);
        numberedCount = numbered.size();
    }

    /**
     * Sets the assigner's floor past the newest slot already used: in the home database or the spool.
     *
     * @return {@code false} when the database could not be read
     */
    private boolean establishFloor(@NotNull StorageState.Ready ready) {
        if (!spoolScanned) {
            // Spool files not replayed yet hold ranks too, whether or not they can be written now.
            spoolScanned = spoolReplay.scan();
        }
        long newestId;
        askedSinceMillis = clock.millis();
        try {
            newestId = store.newestId(ready.home());
        } catch (SQLException | RuntimeException e) {
            if (countFailure(Failure.NEWEST_ID, e)) {
                log.warn("Could not read the newest stored id, keeping captured events queued (attempt {}): {}",
                        consecutiveFailures, reason(e));
            }
            return false;
        } finally {
            askedSinceMillis = 0;
        }
        long newestSlot = newestId == 0 ? -1 : EventIds.slot(newestId);
        assigner.floor(Math.max(newestSlot, newestSpooledSlot()) + 1);
        floorSet = true;
        return true;
    }

    /** The newest slot of the spool's events. A file that cannot be read yet was written before this run began. */
    private long newestSpooledSlot() {
        return spoolScanned ? spoolReplay.newestSlot()
                : Math.max(spoolReplay.newestSlot(), EventIds.slot(EventIds.floor(startedMillis)));
    }

    /**
     * Writes the spool files of an earlier run. Captured events do not wait for them: the floor already
     * lies past every spooled slot, so the two never share an id, and a file that cannot be written
     * (it is tried again every {@link #SPOOL_RETRY_MILLIS}) must not stop the logging of new events.
     */
    private void replaySpool(@NotNull StorageState.Ready ready) {
        if (spoolReplayed || clock.millis() < spoolRetryAtMillis) {
            return;
        }
        if (!spoolScanned) {
            // It could not be read when the floor was set. Now it may be.
            spoolScanned = spoolReplay.scan();
        }
        try {
            spoolReplayed = spoolReplay.replay(batch -> running && write(ready, batch), settings().batchSize());
        } catch (IOException e) {
            // Nobody knows which events wait there, so nothing may count as saved until they can be read.
            if (countFailure(Failure.SPOOL, e)) {
                log.warn("Could not read the events of an earlier run (attempt {}): {}", consecutiveFailures,
                        reason(e));
            }
        }
        assigner.floor(spoolReplay.newestSlot() + 1);
        if (!spoolReplayed) {
            spoolRetryAtMillis = clock.millis() + spoolRetryMillis;
        }
    }

    /**
     * Writes the numbered events in batches; a failed batch stays at the head to be retried unchanged. Many batches
     * can be numbered at once, so a slow database would otherwise hold a shutdown up long past its timeout.
     *
     * @param ready the database
     * @param goOn  asked before every batch; the rest stays numbered once it says no
     * @return {@code false} when a batch failed
     */
    private boolean writeNumbered(@NotNull StorageState.Ready ready, @NotNull BooleanSupplier goOn) {
        while (!numbered.isEmpty() && goOn.getAsBoolean()) {
            int batchSize = settings().batchSize();
            boolean sqlite = ready.home().database().dialect() == Dialect.SQLITE;
            int size = Math.min(sqlite ? Math.max(batchSize, backlogBatch) : batchSize, numbered.size());
            List<PendingEvent> batch = new ArrayList<>(size);
            Iterator<PendingEvent> events = numbered.iterator();
            while (batch.size() < size) {
                batch.add(events.next());
            }
            long start = System.nanoTime();
            if (!write(ready, batch)) {
                return false;
            }
            long millis = Math.max(1, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            backlogBatch = (int) Math.min(SQLITE_BACKLOG_BATCH, size * SQLITE_BACKLOG_MILLIS / millis);
            for (int i = 0; i < size; i++) {
                numbered.removeFirst();
            }
            numberedCount = numbered.size();
        }
        return true;
    }

    private boolean write(@NotNull StorageState.Ready ready, @NotNull List<PendingEvent> batch) {
        long start = System.nanoTime();
        askedSinceMillis = clock.millis();
        try {
            store.write(ready.home(), ready.node(), storage.worldScope(), batch);
            queue.progressed();
            written.addAndGet(batch.size());
            batches.incrementAndGet();
            lastFlushMillis.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            consecutiveFailures = 0;
            recovered();
            return true;
        } catch (SQLException | RuntimeException e) {
            if (countFailure(Failure.WRITE, e)) {
                log.warn("Could not write {} event(s), keeping them queued (attempt {}): {}", batch.size(),
                        consecutiveFailures, reason(e));
            }
            return false;
        } finally {
            askedSinceMillis = 0;
        }
    }

    private static @NotNull String reason(@NotNull Throwable e) {
        return Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
    }

    /**
     * Counts a failure for the stats and the back-off. Each caller logs with a format string of its own:
     * the error log tells problems apart by it.
     *
     * @param where where it failed
     * @param e     what it threw
     * @return {@code true} when this attempt is to be logged: the first, one that failed elsewhere than the
     *         attempt before (so a second kind of failure is shown at once), then every 20th
     */
    private boolean countFailure(@NotNull Failure where, @NotNull Throwable e) {
        failures.incrementAndGet();
        consecutiveFailures++;
        SaveFailure earlier = failure.get();
        failure.set(new SaveFailure(reason(e), earlier == null ? clock.millis() : earlier.sinceMillis()));
        boolean changed = where != lastFailure;
        lastFailure = where;
        return changed || consecutiveFailures == 1 || consecutiveFailures % 20 == 0;
    }

    /**
     * Sleeps before the next attempt. Flush requests that arrived during the failed attempt are answered and
     * their wakes forgotten (the wake is cleared before they are taken, so none is lost); a later request,
     * the database becoming ready or shutdown ends the sleep for one attempt at once.
     */
    private void backOff() throws InterruptedException {
        long max = TimeUnit.SECONDS.toMillis(settings().maxRetryDelaySeconds());
        long delay = Math.min(max, MIN_RETRY_MILLIS << Math.min(consecutiveFailures, 10));
        queue.clearWake();
        takeRequests();
        release(unsaved());
        if (!running) {
            // onDisable cleared running before its wake, which the line above may have forgotten.
            return;
        }
        idle(delay);
    }

    /**
     * Waits like {@link EventQueue#pause} while the events cannot be written, encoding queued payloads meanwhile
     * ({@link EventQueue#prepare}), so an outage holds bytes rather than item copies; a wake ends both.
     */
    private void idle(long delayMillis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delayMillis);
        try {
            queue.prepare(deadline);
        } catch (RuntimeException | Error e) {
            // Only work done ahead: the event stays queued and is encoded when it is taken.
            log.warn("Could not encode the events that wait for the database", e);
        }
        long left = deadline - System.nanoTime();
        if (left > 0) {
            queue.pause(TimeUnit.NANOSECONDS.toMillis(left));
        }
    }

    /**
     * Writes what is left until the deadline and spools the rest.
     *
     * @param deadline when to stop writing, in {@link System#nanoTime()}
     */
    private void shutdownDrain(long deadline) {
        Optional<StorageState.Ready> ready = storage.readyNow();
        boolean healthy = ready.isPresent();
        if (!floorSet) {
            // The spool files not replayed yet hold ranks too; what this run spools must come after them,
            // also when the database (and with it the stored newest id) was never reached.
            healthy = healthy && establishFloor(ready.get());
            spoolScanned = spoolReplay.scan();
            assigner.floor(newestSpooledSlot() + 1);
        }
        while (healthy && System.nanoTime() - deadline < 0) {
            if (numbered.isEmpty()) {
                takeEvents(clock.millis(), true);
            }
            if (numbered.isEmpty()) {
                break;
            }
            healthy = writeNumbered(ready.get(), () -> System.nanoTime() - deadline < 0);
        }
        // Encoding the rest gets a short grace past the deadline; onDisable waits five seconds more, for the spool.
        ahead.stop();
        queue.close();
        EventQueue.Remaining rest = queue.drainAll(deadline + ENCODE_GRACE_NANOS);
        if (rest.withoutItems() > 0) {
            log.warn("Shutdown ran out of time to serialize items; {} event(s) are kept without them",
                    rest.withoutItems());
        }
        if (rest.editedLeft() > 0) {
            log.error("Shutdown ran out of time to record a large edit; {} changed block(s) are not logged",
                    rest.editedLeft());
        }
        assigner.add(merger.add(rest.events(), configProvider.get().logging().hopperMergeSeconds()));
        assigner.add(merger.all());
        number(assigner.take(clock.millis(), true));
        List<PendingEvent> left = new ArrayList<>(numbered);
        numbered.clear();
        numberedCount = 0;
        if (left.isEmpty()) {
            return;
        }
        try {
            Path file = spool.write(left);
            spooled.addAndGet(left.size());
            log.warn("Spooled {} unwritten event(s) to {}; they are written on the next start", left.size(),
                    file.getFileName());
        } catch (IOException e) {
            log.error("Could not spool {} unwritten event(s); they are lost", left.size(), e);
        }
    }

    /**
     * Completes flush requests. A caller's dependent stage runs here, on the writer thread, and may throw
     * (an executor that rejects its task); that must never stop the writer.
     */
    private void release(@NotNull SaveResult result, @NotNull Predicate<FlushRequest> answered) {
        for (Iterator<FlushRequest> requests = waiting.iterator(); requests.hasNext();) {
            FlushRequest request = requests.next();
            if (!answered.test(request)) {
                continue;
            }
            requests.remove();
            try {
                request.done().complete(result);
            } catch (RuntimeException e) {
                log.warn("A flush waiter failed on the writer thread", e);
            }
        }
    }

    private void release(@NotNull SaveResult result) {
        release(result, request -> true);
    }

    private void takeRequests() {
        for (FlushRequest request = flushRequests.poll(); request != null; request = flushRequests.poll()) {
            waiting.add(request);
        }
    }

    /**
     * Someone who waits for the events queued so far.
     *
     * @param done   completed once they are stored, or could not be
     * @param events how many events the queue had accepted by then
     * @param tested whether a database that takes no writes is to be noticed even when there is nothing to write
     */
    private record FlushRequest(@NotNull CompletableFuture<SaveResult> done, long events, boolean tested) {
    }

    private @NotNull WriterSettings settings() {
        return configProvider.get().writer();
    }

    /** How one pass of the loop ended. */
    private enum Pass {
        /** Everything ready was written. */
        DONE,
        /** The home database is not ready yet (connecting, failed, incompatible). */
        NOT_READY,
        /** Reading the floor or writing failed; back off. */
        FAILED,
        /** The writer is being stopped. */
        STOPPED
    }

    /** Where an attempt failed; each logs with its own format string. */
    private enum Failure {
        LOOP,
        NEWEST_ID,
        SPOOL,
        WRITE,
        TEST
    }
}
