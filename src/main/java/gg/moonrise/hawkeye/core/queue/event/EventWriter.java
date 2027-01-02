package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.config.file.WriterSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.event.WriterFailures.Where;
import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.core.queue.spool.EventSpool;
import gg.moonrise.hawkeye.core.queue.spool.SpoolBacklog;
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
import gg.moonrise.moss.spring.Disableable;
import gg.moonrise.moss.spring.Enableable;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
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
 * and is stored unchanged later, so a database restart loses nothing and a retry writes the same ids.
 *
 * <p>While the database takes no writes (it cannot be reached, refuses them or does not answer), events do not wait
 * in memory: about once a second they are numbered and kept in spool files ({@link SpoolBacklog}), so a crash
 * of the server during an outage costs the newest few only and a long outage does not fill the queue. The files are
 * stored once the database works again. When the disk takes no more either, or
 * {@code writer.max-spool-megabytes} is reached, events stay in memory up to the queue's capacity. On disable the
 * writer drains the queue for up to {@code writer.shutdown-timeout-seconds} and spools the rest file by file
 * ({@link ShutdownSpool}), sooner when so much waits that the few seconds after that would not do; the next start
 * stores it.
 *
 * <p>The database is asked on a thread of its own ({@link DatabaseCalls}): a statement without an answer holds up
 * neither the events nor a shutdown. A batch in such a statement gets a spool file of its own, which is deleted
 * should the statement succeed after all.
 *
 * <p>Events that were sent before, by a statement that failed or by the run that left them in the spool, may be in the
 * database although nobody was told, and in the archive by now. {@link EventStore#writeAgain} looks for those there
 * too.
 *
 * <p>What hoppers and droppers move is held back for up to {@code logging.hopper-merge-seconds} and added up
 * ({@link MoveMerger}); a flush request and shutdown end that too.
 *
 * <p>Before the first event is numbered, the assigner's floor is set past the newest slot already in
 * the home database or the spool, so a restart or a clock that stepped back never reuses a rank, and
 * new events never share a second with those an earlier run spooled. That is why captured events do not wait for
 * the spool: files are stored in turns with them, and one that cannot be stored is tried again later.
 *
 * <p>{@link #flush()} gives read-your-writes: lookups call it first, so they see every event captured
 * before the command. {@link #save()} does the same for what must not miss an event (rollbacks) and says whether
 * everything is stored.
 *
 * <p>While the database is not ready the writer tries again every flush interval, and after a failed batch
 * it backs off; neither wait is cut short by a backed-up queue (only by a flush request, the database
 * becoming ready or shutdown), so an outage costs no CPU and the retries really slow down. A flush request
 * is answered as soon as its attempt is over: when that failed, a lookup reads what is already stored and a
 * rollback does not run.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class EventWriter implements Enableable, Disableable {

    private static final long MIN_RETRY_MILLIS = 250;

    /**
     * The most events in one transaction on SQLite while more than a batch waits. Every commit writes the index pages
     * it touched again, so a writer that is behind catches up faster with fewer of them.
     */
    private static final int SQLITE_BACKLOG_BATCH = 10_000;

    /** How long such a transaction may take, by the speed of the last one: others wait for the lock, and a shutdown. */
    private static final long SQLITE_BACKLOG_MILLIS = 300;
    private static final long SPOOL_RETRY_MILLIS = 30_000;

    /** How often waiting events are moved to the disk while the database takes none. */
    private static final long KEEP_MILLIS = 1_000;

    /** A database that has not answered the writer for this long counts as not saving: a locked one fails only later. */
    public static final long UNANSWERED_MILLIS = 5_000;

    /**
     * How long the writer waits for such an answer before it goes on without. SQLite gives up by itself about as
     * fast; a table locked on MySQL or MariaDB may take hours.
     */
    private static final long PATIENCE_MILLIS = 15_000;

    /**
     * How long a database server may be silent before the writer's connection is given up for a new one: nothing tells
     * the driver that the network lost it.
     */
    private static final Duration ANSWER_LIMIT = Duration.ofSeconds(60);

    /** Why nothing is saved while no attempt has failed yet. */
    private static final String NOT_READY = "the database is not ready";
    private static final String STOPPING = "the server is stopping";
    private static final String UNANSWERED = "the database does not answer";
    private static final String CATCHING_UP = "events that waited on disk are still being written to the database";

    /** How long past {@code writer.shutdown-timeout-seconds} onDisable waits for the spool files. */
    private static final int SPOOL_SECONDS = 5;

    /** When they should be done, counted from the same moment. */
    private static final long SPOOL_NANOS = TimeUnit.MILLISECONDS.toNanos(SPOOL_SECONDS * 1_000L - 500);

    private final @NotNull EventQueue queue;
    private final @NotNull StorageManager storage;
    private final @NotNull EventStore store;
    private final @NotNull SpoolBacklog backlog;
    private final @NotNull EventClock clock;
    private final @NotNull HawkeyeConfigProvider configProvider;

    private final ExecutorService thread = Executors.newSingleThreadExecutor(HawkeyeExecutors.threads("Hawkeye-Writer"));
    private final FlushRequests requests = new FlushRequests();
    private final WriterFailures failures = new WriterFailures();
    private final DropNotice drops = new DropNotice();
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong batches = new AtomicLong();
    private final AtomicLong spooled = new AtomicLong();
    /** Events in the last spool files that are still being written, at shutdown. */
    private final AtomicInteger spooling = new AtomicInteger();
    private final AtomicLong lastFlushMillis = new AtomicLong();
    private final CompletableFuture<Void> stopped = new CompletableFuture<>();
    private final DatabaseCalls calls = new DatabaseCalls();
    /** The home shard as the writer uses it, once it is ready. */
    private @Nullable StorageState.Ready home;
    private final EventIntake intake = new EventIntake();
    private volatile boolean running;
    /** When the writing is to end once the loop has stopped, in {@link System#nanoTime()}; set before that. */
    private volatile long stopAtNanos;
    /** How many events SQLite would write in {@link #SQLITE_BACKLOG_MILLIS}; 0 before the first batch. */
    private int backlogBatch;
    /** Whether the database took no write when it was last asked, so that waiting events are kept on disk. */
    private boolean outage;
    /** The last statement while the database has not answered it; nothing else is asked until then. */
    private @Nullable Unanswered unanswered;
    /** Whether events were kept on disk since the database last took any. */
    private boolean keeping;
    /** Whether events could not be kept on disk when that was last tried. */
    private boolean keepFailed;
    /** When this run began, Unix milliseconds; what is in the spool then is older. */
    private long startedMillis;
    private long startedNanos;
    private long scanRetryAtMillis;
    private boolean floorSet;
    private volatile long patienceMillis = PATIENCE_MILLIS;
    private volatile long spoolRetryMillis = SPOOL_RETRY_MILLIS;

    /**
     * Shortens the long waits for tests.
     *
     * @param patience   how long the writer waits for a database without an answer, in milliseconds
     * @param spoolRetry how long after a failed attempt the spool is tried again, in milliseconds
     */
    void tune(long patience, long spoolRetry) {
        patienceMillis = patience;
        spoolRetryMillis = spoolRetry;
    }

    @Override
    public void onEnable() {
        startedMillis = clock.millis();
        startedNanos = System.nanoTime();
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
            stopped.get(timeout + (long) SPOOL_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.error("The writer did not stop in time; up to {} queued event(s) may be lost", queued(), e);
            intake.stop(System.nanoTime());
        }
        thread.shutdownNow();
        calls.stop();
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
     * stored, but not for a single statement the database leaves without an answer, nor for a long backlog of an
     * outage.
     *
     * @return the result; never fails exceptionally
     */
    public @NotNull CompletableFuture<SaveResult> save() {
        return request(true);
    }

    private @NotNull CompletableFuture<SaveResult> request(boolean tested) {
        CompletableFuture<SaveResult> done = requests.add(queue.accepted(), tested);
        if (!running) {
            // The loop has ended, or ends right now, and may have released its last requests.
            done.complete(unsaved());
        }
        queue.wake();
        return done;
    }

    /**
     * The writer's counters.
     *
     * @return a snapshot
     */
    public @NotNull WriterStats stats() {
        return new WriterStats(queued(), unsavedEvents(), backlog.waiting(), written.get(), batches.get(),
                queue.dropped(), spooled.get(), failures.count(), lastFlushMillis.get(), notSaving());
    }

    private @Nullable SaveFailure notSaving() {
        long unansweredMillis = calls.unansweredMillis();
        return failures.current().orElseGet(() -> unansweredMillis < UNANSWERED_MILLIS ? null
                : new SaveFailure(UNANSWERED, clock.millis() - unansweredMillis));
    }

    private int queued() {
        return queue.size() + intake.size() + spooling.get();
    }

    /**
     * Whether events are on their way into the database, those in the spool included, so that one which takes no
     * writes shows by itself. Events still in the queue are not: what hoppers moved may be held back for a minute
     * ({@link MoveMerger}).
     *
     * @return whether such events wait
     */
    public boolean storing() {
        return intake.onTheirWay() > 0 || backlog.waiting() > 0;
    }

    /** Events not stored yet: in memory and in the spool. */
    private int unsavedEvents() {
        return queued() + backlog.waiting();
    }

    /** The answer to a request whose events are not all stored. */
    private @NotNull SaveResult unsaved() {
        String reason = failures.current().map(SaveFailure::reason).orElseGet(() -> {
            if (!running) {
                return STOPPING;
            }
            return storage.readyNow().isPresent() && backlog.waiting() > 0 ? CATCHING_UP : NOT_READY;
        });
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
            failures.damaged("the writer stopped (" + WriterFailures.reason(e) + "), restart the server");
        } finally {
            // A loop that ended by itself has the whole timeout left.
            if (running) {
                stopAtNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(settings().shutdownTimeoutSeconds());
            }
            // From here on flush() answers at once: nothing would complete a request queued later.
            running = false;
            try {
                drops.look(queue.dropped(), System.nanoTime());
                drops.over();
                shutdownDrain(stopAtNanos);
            } finally {
                intake.stop(stopAtNanos + SPOOL_NANOS);
                calls.stop();
                requests.take();
                requests.release(unsaved());
                stopped.complete(null);
            }
        }
    }

    /**
     * One pass of the loop. An unexpected failure, a server short of memory included, is counted and backed off like
     * a failed batch, so it never ends the writer while events are still captured and flushes still wait for it.
     */
    private void writeOnce() throws InterruptedException {
        drops.look(queue.dropped(), System.nanoTime());
        Pass pass;
        try {
            pass = writeAvailable();
        } catch (RuntimeException | Error e) {
            failures.failed(Where.LOOP, 0, e);
            pass = Pass.FAILED;
        }
        // Answered before any sleep: a failed attempt's callers read what is stored, not wait out the outage.
        switch (pass) {
            case DONE -> requests.release(stored());
            case NOT_READY -> {
                requests.release(unsaved());
                idle(settings().flushIntervalMillis(), outOfReach());
            }
            case UNANSWERED -> {
                requests.release(unsaved());
                idle(KEEP_MILLIS, true);
            }
            case FAILED -> {
                requests.release(unsaved());
                backOff();
            }
            case STOPPED -> {
                // The end of the loop answers, once it is known what could still be written.
            }
        }
    }

    /**
     * The answer to a request whose events are written: saved, unless others still wait in the spool or some may be
     * gone. A rollback would miss them just the same.
     */
    private @NotNull SaveResult stored() {
        return backlog.done() && !failures.damaged() ? new SaveResult.Saved() : unsaved();
    }

    /**
     * Writes every numbered event and the spool files, in turns, until nothing is ready or a write fails. Open seconds
     * are numbered too while someone waits for a flush. A flush is answered as soon as the events queued before it are
     * stored: under a steady load (a large edit) the pass itself may go on for minutes. When there was nothing to
     * write, the heartbeat tests that the database takes writes if anything depends on it ({@link #testDue}). After a
     * write it does so only for a {@link #save()} asked since: that write says nothing about the database of now.
     *
     * @return how the pass ended
     */
    private @NotNull Pass writeAvailable() {
        requests.take();
        if (!answered()) {
            return unsuccessful();
        }
        Optional<StorageState.Ready> ready = ready();
        if (ready.isEmpty()) {
            return Pass.NOT_READY;
        }
        if (!floorSet && !establishFloor(ready.get())) {
            return unsuccessful();
        }
        scanSpool();
        boolean wrote = false;
        // Whether someone came after the last write who needs to know that the database takes writes.
        boolean asked = false;
        while (running) {
            asked |= requests.take();
            drops.look(queue.dropped(), System.nanoTime());
            if (intake.isEmpty()) {
                takeEvents(clock.millis(), !requests.isEmpty());
            }
            boolean progress = false;
            if (!intake.isEmpty()) {
                if (!writeNumbered(ready.get(), () -> running)) {
                    return unsuccessful();
                }
                progress = true;
            }
            Replay replay = replayFile(ready.get(), wrote || progress);
            if (replay == Replay.FAILED && outage) {
                return unsuccessful();
            }
            if (progress || replay == Replay.STORED) {
                wrote = true;
                asked = false;
                answerStored();
                continue;
            }
            if (replay == Replay.GONE) {
                continue;
            }
            if ((wrote ? asked : testDue()) && !takesWrites(ready.get())) {
                return unsuccessful();
            }
            recovered();
            return Pass.DONE;
        }
        return Pass.STOPPED;
    }

    private @NotNull Optional<StorageState.Ready> ready() {
        if (home == null) {
            home = storage.readyNow().map(ready -> new StorageState.Ready(ready.home().answeringWithin(ANSWER_LIMIT),
                    ready.node())).orElse(null);
        }
        return Optional.ofNullable(home);
    }

    private @NotNull Pass unsuccessful() {
        return unanswered == null ? Pass.FAILED : Pass.UNANSWERED;
    }

    /**
     * Answers those whose events are stored. Someone who needs every event ({@link #save()}) waits a little for the
     * spool files of an outage too, but not for as long as many of them take.
     */
    private void answerStored() {
        if (intake.size() > 0) {
            return;
        }
        long now = System.nanoTime();
        requests.release(stored(), request -> request.events() <= queue.taken() && (backlog.done() || !request.tested()
                || now - request.askedNanos() >= TimeUnit.MILLISECONDS.toNanos(patienceMillis)));
    }

    /** Whether a test write is needed: someone asks, or only it can show that an earlier failure is over. */
    private boolean testDue() {
        return requests.tested() || outage || backlog.done() && failures.remembered();
    }

    private boolean takesWrites(@NotNull StorageState.Ready ready) {
        return ask(Where.TEST, 0, () -> {
            storage.writeHeartbeat(ready);
            return ready;
        }, answer -> {
        });
    }

    /**
     * Asks the database something and waits for the answer. While it is known to take no writes the wait is short:
     * events are captured all the time, and only between two waits are they kept on disk.
     *
     * @param where  what is asked
     * @param events how many events are to be written
     * @param work   what to do, on the thread of {@link DatabaseCalls}
     * @param then   what to do with the answer, on this thread; also when it comes late
     * @return {@code false} when it failed, or was not answered ({@link #unanswered})
     */
    private <T> boolean ask(@NotNull Where where, int events, @NotNull Callable<T> work, @NotNull Consumer<T> then) {
        CompletableFuture<T> answer = calls.ask(work);
        if (DatabaseCalls.await(answer, this::patient)) {
            return accept(where, events, answer, then);
        }
        unanswered = new Unanswered(answer, () -> accept(where, events, answer, then));
        if (!outage) {
            failures.failed(Where.UNANSWERED, events, new SQLTimeoutException(UNANSWERED));
        }
        outage = true;
        return false;
    }

    private boolean patient(long waitedNanos) {
        long limit = TimeUnit.MILLISECONDS.toNanos(outage ? Math.min(KEEP_MILLIS, patienceMillis) : patienceMillis);
        return waitedNanos < limit && (running || System.nanoTime() - stopAtNanos < 0);
    }

    private <T> boolean accept(@NotNull Where where, int events, @NotNull CompletableFuture<T> answer,
            @NotNull Consumer<T> then) {
        T result;
        try {
            result = answer.join();
        } catch (CompletionException e) {
            outage = true;
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            failures.failed(where, events, e.getCause());
            return false;
        }
        if (where != Where.NEWEST_ID) {
            // Only a write tells: a database with a full disk still answers every read.
            outage = false;
            keeping = false;
            failures.succeeded();
        }
        then.accept(result);
        return true;
    }

    /**
     * Looks for the answer to the statement that had none.
     *
     * @return {@code false} when there is still none, or when it failed
     */
    private boolean answered() {
        Unanswered asked = unanswered;
        if (asked == null) {
            return true;
        }
        if (!asked.answer().isDone()) {
            return false;
        }
        unanswered = null;
        if (!asked.accept().getAsBoolean()) {
            return false;
        }
        asked.stored().run();
        return true;
    }

    /** Forgets the failure once writing works again, unless a spool file cannot be read or stored. */
    private void recovered() {
        if (backlog.scanned() && !backlog.stuck()) {
            failures.recovered();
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
            intake.take(queue, now, all, settings().batchSize(), configProvider.get().logging().hopperMergeSeconds());
        } catch (RuntimeException | Error e) {
            failures.damaged("some events may be lost (" + WriterFailures.reason(e) + "), restart the server");
            throw e;
        }
    }

    /**
     * Sets the floor of the numbering past the newest slot already used: in the home database or the spool.
     *
     * @return {@code false} when the database could not be read
     */
    private boolean establishFloor(@NotNull StorageState.Ready ready) {
        // Spool files not stored yet hold ranks too, whether or not they can be written now.
        scanSpool();
        return ask(Where.NEWEST_ID, 0, () -> store.newestId(ready.home()), newestId -> {
            long newestSlot = newestId == 0 ? -1 : EventIds.slot(newestId);
            intake.floor(Math.max(newestSlot, newestSpooledSlot()) + 1);
            floorSet = true;
        });
    }

    /**
     * Sets the floor while the newest stored id is not known: past what an earlier run left in the spool, and past the
     * second this run began in, when an earlier one may still have written.
     */
    private void floorWithoutDatabase() {
        scanSpool();
        intake.floor(Math.max(newestSpooledSlot(), startedSlot()) + 1);
    }

    /** The newest slot of the spool's events. A file that cannot be read yet was written before this run began. */
    private long newestSpooledSlot() {
        return backlog.scanned() ? backlog.newestSlot() : Math.max(backlog.newestSlot(), startedSlot());
    }

    private long startedSlot() {
        return EventIds.slot(EventIds.floor(startedMillis));
    }

    /** Reads what an earlier run left in the spool, until that has succeeded once. */
    private void scanSpool() {
        if (backlog.scanned() || clock.millis() < scanRetryAtMillis) {
            return;
        }
        try {
            backlog.scan(() -> running);
        } catch (IOException e) {
            // Nobody knows which events wait there, so nothing may count as saved until they can be read.
            failures.failed(Where.SPOOL, 0, e);
            scanRetryAtMillis = clock.millis() + spoolRetryMillis;
        }
        intake.floor(backlog.newestSlot() + 1);
    }

    /**
     * Stores one spool file. Captured events do not wait for the files: the floor lies past every slot an earlier
     * run spooled, and this run's events were numbered together, so no two share an id. A file that cannot be stored
     * although the database works (it is tried again every {@link #SPOOL_RETRY_MILLIS}) must not stop the logging.
     *
     * @param ready the database
     * @param works whether it has just taken other events, so that a failure may be the file's
     * @return how it ended
     */
    private @NotNull Replay replayFile(@NotNull StorageState.Ready ready, boolean works) {
        Optional<Path> next = backlog.next(clock.millis(), outage);
        if (next.isEmpty()) {
            return Replay.NONE;
        }
        Path file = next.get();
        List<PendingEvent> events;
        try {
            Optional<List<PendingEvent>> read = backlog.read(file);
            if (read.isEmpty()) {
                return Replay.GONE;
            }
            events = read.get();
        } catch (IOException e) {
            failures.failed(Where.SPOOL, 0, e);
            backlog.postpone(file, clock.millis() + spoolRetryMillis);
            return Replay.FAILED;
        }
        int batchSize = Math.max(settings().batchSize(), SpoolBacklog.FILE_EVENTS);
        backlog.attempted(file);
        int start = backlog.storedPart(file);
        if (start >= events.size()) {
            // Nothing below would end a file of which nothing is written, and it would be read again at once for ever.
            backlog.stored(file);
            return Replay.GONE;
        }
        for (int from = start; from < events.size(); from += batchSize) {
            int end = Math.min(events.size(), from + batchSize);
            if (!running) {
                return Replay.NONE;
            }
            if (write(ready, events.subList(from, end), true)) {
                storedPart(file, end, events.size());
                continue;
            }
            if (unanswered != null) {
                // Should the answer still come, the next attempt goes on after these events.
                unanswered = unanswered.inFile(() -> storedPart(file, end, events.size()));
            } else if ((works || from > start) && takesWrites(ready)) {
                backlog.postpone(file, clock.millis() + spoolRetryMillis);
            }
            return Replay.FAILED;
        }
        return Replay.STORED;
    }

    /** Notes how many events of a spool file are stored. With the last of them the file goes. */
    private void storedPart(@NotNull Path file, int count, int all) {
        backlog.storedPart(file, count);
        if (count < all) {
            return;
        }
        backlog.stored(file);
        recovered();
        if (backlog.done()) {
            log.info("Every event that waited in the spool is stored");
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
        while (!intake.isEmpty() && goOn.getAsBoolean()) {
            int batchSize = settings().batchSize();
            boolean sqlite = ready.home().database().dialect() == Dialect.SQLITE;
            // With large payloads fewer: should the database not answer, the batch is encoded once more, for a file.
            List<PendingEvent> batch = intake.head(sqlite ? Math.max(batchSize, backlogBatch) : batchSize,
                    ShutdownSpool.FILE_BYTES);
            long start = System.nanoTime();
            boolean again = intake.maybeStored();
            intake.sent(batch.size());
            if (!write(ready, batch, again)) {
                if (unanswered != null) {
                    unanswered = unanswered.of(batch, () -> intake.stored(batch));
                    setAside();
                }
                return false;
            }
            long millis = Math.max(1, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            backlogBatch = (int) Math.min(SQLITE_BACKLOG_BATCH, batch.size() * SQLITE_BACKLOG_MILLIS / millis);
            intake.remove(batch.size());
            recovered();
        }
        return true;
    }

    /** Writes a batch. One that was sent before may be in the archive by now ({@link EventStore#writeAgain}). */
    private boolean write(@NotNull StorageState.Ready ready, @NotNull List<PendingEvent> batch, boolean again) {
        long start = System.nanoTime();
        String scope = storage.worldScope();
        return ask(Where.WRITE, batch.size(), () -> {
            if (again) {
                store.writeAgain(ready.home(), ready.node(), scope, batch);
            } else {
                store.write(ready.home(), ready.node(), scope, batch);
            }
            return batch.size();
        }, count -> {
            queue.progressed();
            written.addAndGet(count);
            batches.incrementAndGet();
            lastFlushMillis.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        });
    }

    /**
     * Keeps the events of a statement without an answer in a spool file of their own. Nobody knows yet whether the
     * database takes them: if so, the file is deleted, or they would be written a second time. While they are in none,
     * they are the oldest that wait, and nothing behind them goes to the disk.
     *
     * @return {@code false} when such events stay in memory
     */
    private boolean setAside() {
        if (unanswered == null || unanswered.inMemory().isEmpty()) {
            return true;
        }
        long megabytes = settings().maxSpoolMegabytes();
        if (megabytes == 0) {
            return false;
        }
        List<PendingEvent> batch = unanswered.inMemory();
        try {
            backlog.requireRoom(megabytes * 1024 * 1024);
            Path file = backlog.addFile(batch);
            unanswered = unanswered.inFile(() -> backlog.stored(file));
            intake.remove(batch.size());
            spooled.addAndGet(batch.size());
            return true;
        } catch (IOException e) {
            keepFailed(e);
            return false;
        }
    }

    /**
     * Whether the database is out of reach, not only still connecting as at every start.
     */
    private boolean outOfReach() {
        return switch (storage.state()) {
            case StorageState.Failed failed -> true;
            case StorageState.Incompatible incompatible -> true;
            case StorageState.Connecting connecting -> startedLongAgo();
            case StorageState.Ready ready -> startedLongAgo();
        };
    }

    private boolean startedLongAgo() {
        return System.nanoTime() - startedNanos >= TimeUnit.MILLISECONDS.toNanos(UNANSWERED_MILLIS);
    }

    /**
     * Moves the waiting events to the disk, so that neither a crash of the server nor a full queue costs them. What
     * waits for its second to end or in the {@link MoveMerger} stays in memory, as it does while the database works.
     * A wake ends it after the file at hand.
     *
     * @param deadlineNanos when to stop, in {@link System#nanoTime()}
     * @return {@code false} when they stay in memory
     */
    private boolean keepOnDisk(long deadlineNanos) {
        long megabytes = settings().maxSpoolMegabytes();
        if (megabytes == 0) {
            return false;
        }
        try {
            if (!floorSet) {
                floorWithoutDatabase();
            }
            if (!setAside()) {
                return false;
            }
            do {
                if (intake.isEmpty()) {
                    takeEvents(clock.millis(), false);
                }
                if (intake.isEmpty()) {
                    return true;
                }
                backlog.requireRoom(megabytes * 1024 * 1024);
                List<PendingEvent> events = intake.head(backlog.room(), backlog.roomBytes());
                backlog.add(events);
                intake.remove(events.size());
                spooled.addAndGet(events.size());
                if (!keeping) {
                    log.warn("The database takes no events; they are kept in the plugin's {} folder until it does",
                            EventSpool.FOLDER);
                }
                keeping = true;
                keepFailed = false;
                queue.progressed();
            } while (running && !queue.woken() && System.nanoTime() - deadlineNanos < 0);
            return true;
        } catch (IOException | RuntimeException | Error e) {
            keepFailed(e);
            return false;
        }
    }

    private void keepFailed(@NotNull Throwable e) {
        // Once: it is tried every second, and the reason may name another file each time.
        if (!keepFailed) {
            log.warn("Could not keep waiting events on disk, they stay in memory: {}", WriterFailures.reason(e));
        }
        keepFailed = true;
    }

    /**
     * Sleeps before the next attempt. Flush requests that arrived during the failed attempt are answered and
     * their wakes forgotten (the wake is cleared before they are taken, so none is lost); a later request,
     * the database becoming ready or shutdown ends the sleep for one attempt at once.
     */
    private void backOff() throws InterruptedException {
        long max = TimeUnit.SECONDS.toMillis(settings().maxRetryDelaySeconds());
        long delay = Math.min(max, MIN_RETRY_MILLIS << Math.min(failures.consecutive(), 10));
        queue.clearWake();
        requests.take();
        requests.release(unsaved());
        if (!running) {
            // onDisable cleared running before its wake, which the line above may have forgotten.
            return;
        }
        idle(delay, true);
    }

    /**
     * Waits like {@link EventQueue#pause} while the events cannot be written, and keeps them on disk meanwhile. Those
     * that stay in memory are encoded ({@link EventQueue#prepare}), so they are bytes rather than item copies. A wake
     * ends the wait.
     *
     * @param delayMillis how long to wait
     * @param keep        whether events are kept on disk; not while the database is only starting
     */
    private void idle(long delayMillis, boolean keep) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delayMillis);
        long left;
        do {
            if (!keep || !keepOnDisk(deadline)) {
                prepareQueued(deadline);
            }
            left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        } while (left > 0 && !queue.pause(Math.min(left, KEEP_MILLIS)));
    }

    private void prepareQueued(long deadline) {
        try {
            queue.prepare(deadline);
        } catch (RuntimeException | Error e) {
            // Only work done ahead: the event stays queued and is encoded when it is taken.
            log.warn("Could not encode the events that wait for the database", e);
        }
    }

    /**
     * Writes what is left and spools the rest, all of it before {@link #onDisable} stops waiting.
     *
     * @param deadline when to stop writing at the latest, in {@link System#nanoTime()}
     */
    private void shutdownDrain(long deadline) {
        long end = deadline + SPOOL_NANOS;
        ShutdownSpool rest = new ShutdownSpool(queue, intake, backlog, clock, spooled, spooling,
                SpoolBacklog.Addition::write);
        writeLast(() -> System.nanoTime() - deadline < 0
                && System.nanoTime() + ShutdownSpool.nanos(queued()) - end < 0);
        try {
            Optional<Throwable> refused = spoolRest(rest, deadline, end);
            if (refused.isEmpty()) {
                return;
            }
            // What is in no file is still here, under the ids it has, and the database may take it.
            if (System.nanoTime() - deadline < 0) {
                log.warn("Could not spool the last events; the database gets them until the timeout", refused.get());
            }
            writeLast(() -> System.nanoTime() - deadline < 0);
            Optional<Throwable> again = spoolRest(rest, deadline, end);
            if (again.isEmpty()) {
                return;
            }
            int lost = rest.abandon();
            if (refused.get() instanceof IOException && again.get() instanceof IOException) {
                log.error("Could not spool {} unwritten event(s); they are lost", lost, again.get());
            } else {
                // Short of memory, most likely. What was on its way between the queue and a file is not counted.
                log.error("Could not spool {} unwritten event(s) or more; they are lost", lost, again.get());
            }
        } finally {
            rest.report();
        }
    }

    /** Keeps what waits in spool files; returns why that failed. */
    private @NotNull Optional<Throwable> spoolRest(@NotNull ShutdownSpool rest, long deadline, long end) {
        try {
            if (!floorSet) {
                // What this run spools must come after what an earlier one did, also when the database (and with it the
                // newest stored id) was never reached.
                floorWithoutDatabase();
            }
            rest.keep(deadline, end, configProvider.get().logging().hopperMergeSeconds());
            return Optional.empty();
        } catch (IOException | RuntimeException | Error e) {
            return Optional.of(e);
        }
    }

    private void writeLast(@NotNull BooleanSupplier goOn) {
        try {
            writeUntil(goOn);
        } catch (RuntimeException | Error e) {
            log.error("Could not write the last events to the database", e);
        }
    }

    /**
     * Writes what waits to the database.
     *
     * @param goOn asked before every batch
     */
    private void writeUntil(@NotNull BooleanSupplier goOn) {
        Optional<StorageState.Ready> ready = ready();
        if (!answered() || ready.isEmpty() || !floorSet && !establishFloor(ready.get())) {
            return;
        }
        while (goOn.getAsBoolean()) {
            if (intake.isEmpty()) {
                takeEvents(clock.millis(), true);
            }
            if (intake.isEmpty() || !writeNumbered(ready.get(), goOn)) {
                return;
            }
        }
    }

    private @NotNull WriterSettings settings() {
        return configProvider.get().writer();
    }
}
