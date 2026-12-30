package gg.moonrise.hawkeye.core.service.rollback;

import gg.moonrise.hawkeye.config.file.RollbackSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.event.EventWriter;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.rollback.apply.ChunkApplier;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.core.storage.archive.SpaceReclaimer;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.storage.SaveResult;
import gg.moonrise.moss.spring.Disableable;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Rollback, restore, preview, apply, cancel and undo on this server's worlds.
 *
 * <p>An operation first has the write queue stored, so it sees every event captured before the command; while the
 * database does not take them it changes nothing ({@link RollbackOutcome.Unsaved}), because an event it misses would
 * be undone wrongly, or a second time. It then counts and
 * reads the matching events of this server's worlds on the home shard on the query executor and plans the
 * result ({@link RollbackReader}), then changes the world chunk by chunk on each chunk's region
 * ({@link ChunkApplier}) while the flags of the events it settled are stored ({@link RollbackFlags}).
 *
 * <p>No event is ever undone twice. Operations that change the world run one after the other
 * ({@link RollbackTurns}), from reading the events until their flags are stored, so the next one reads what the
 * last one did. A preview is only a picture: applying it reads its events again and leaves out those someone
 * else dealt with since. Only events whose change was made are flagged, also when the operation is cut short.
 * Undo reverses exactly the events the issuer's last operation flagged. Each issuer runs one operation at a time.
 *
 * <p>Network seam: {@link #run} refuses a query that names other servers with
 * {@link RollbackOutcome.NetworkUnsupported}; that branch is where network jobs get dispatched. A
 * job's target server applies its part with {@link #runLocal}, which never looks at the query's
 * server scope.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class RollbackService implements Disableable {

    private static final long PROGRESS_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(2);

    private final @NotNull StorageManager storage;
    private final @NotNull EventWriter writer;
    private final @NotNull HawkeyeExecutors executors;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull RollbackReader reader;
    private final @NotNull ChunkApplier applier;
    private final @NotNull RollbackFlags flags;
    private final @NotNull RollbackPreviews previews;
    private final @NotNull SpaceReclaimer reclaimer;
    private final RollbackTurns turns = new RollbackTurns();
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private final Map<String, LastOperation> lastOperations = new ConcurrentHashMap<>();
    /** Numbers operations and network jobs in the order they were asked for. */
    private final AtomicLong requests = new AtomicLong();
    /** Per issuer the network jobs being sent, and the last one sent. */
    private final Map<String, NavigableSet<Long>> networkJobs = new ConcurrentHashMap<>();
    private volatile boolean stopped;

    /**
     * Ends the running operation: the server cancels the plugin's tasks, so it would never finish. What it changed
     * so far is flagged before this returns, and so before the server saves the worlds. A compaction of the database
     * goes first: the flags would wait for all of it.
     */
    @Override
    public void onDisable() {
        // First: whoever hears that the running operation ended must not begin another ({@link #stopped()}).
        stopped = true;
        applier.stop();
        reclaimer.stop();
        flags.close();
    }

    /**
     * Whether the server stops. No operation begins any more; this is so before the running one ends.
     *
     * @return {@code true} from the start of {@link #onDisable}
     */
    public boolean stopped() {
        return stopped;
    }

    /**
     * Runs a rollback or restore (or shows its preview).
     *
     * @param request the operation
     * @return how it ended; never fails exceptionally
     */
    public @NotNull CompletableFuture<RollbackOutcome> run(@NotNull RollbackRequest request) {
        if (!isLocal(request.query().servers())) {
            return done(new RollbackOutcome.NetworkUnsupported());
        }
        return runLocal(request);
    }

    /**
     * Runs a rollback or restore on this server's own worlds, whatever server scope the query names.
     *
     * @param request the operation
     * @return how it ended; never fails exceptionally
     */
    public @NotNull CompletableFuture<RollbackOutcome> runLocal(@NotNull RollbackRequest request) {
        Optional<StorageState.Ready> ready = storage.readyNow();
        if (ready.isEmpty()) {
            return done(new RollbackOutcome.NotReady());
        }
        if (request.preview() && request.issuer().player().isEmpty()) {
            return done(new RollbackOutcome.PreviewNeedsPlayer());
        }
        Shard home = ready.get().home();
        return exclusively(request, () -> request.preview()
                ? read(home, request, null).thenApply(planning -> switch (planning) {
                    case RollbackReader.Planning.Refused refused -> refused.outcome();
                    case RollbackReader.Planning.Planned planned -> preview(request, planned.plan());
                })
                : inTurn(home, request, null));
    }

    /**
     * Applies the issuer's preview to the world: the previewed events that are still as they were when it was
     * shown, and no others.
     *
     * @param issuer   the player who previewed
     * @param listener hears progress
     * @return how it ended; never fails exceptionally
     */
    public @NotNull CompletableFuture<RollbackOutcome> apply(@NotNull RollbackIssuer issuer,
            @NotNull RollbackListener listener) {
        Optional<Player> player = issuer.player();
        if (player.isEmpty()) {
            return done(new RollbackOutcome.PreviewNeedsPlayer());
        }
        Optional<StorageState.Ready> ready = storage.readyNow();
        if (ready.isEmpty()) {
            return done(new RollbackOutcome.NotReady());
        }
        if (running.contains(issuer.key())) {
            return done(new RollbackOutcome.AlreadyRunning());
        }
        Optional<RollbackPreviews.Preview> taken = previews.take(player.get().getUniqueId());
        if (taken.isEmpty()) {
            return done(new RollbackOutcome.NoPreview());
        }
        RollbackPreviews.Preview preview = taken.get();
        EventIdSet previewed = preview.events();
        RollbackRequest request = new RollbackRequest(preview.request().mode(), preview.request().query(), issuer,
                false, listener);
        return exclusively(request, () -> inTurn(ready.get().home(), request, Only.previewed(previewed)))
                .whenComplete((outcome, error) -> {
                    if (outcome instanceof RollbackOutcome.Unsaved && previews.putBack(preview)) {
                        return;
                    }
                    if (outcome instanceof RollbackOutcome.Applied applied && applied.events() == previewed.size()) {
                        previews.applied(preview);
                    } else {
                        previews.revert(preview);
                    }
                });
    }

    /**
     * Drops the issuer's preview and sends them the real blocks again.
     *
     * @param issuer the player who previewed
     * @return {@link RollbackOutcome.PreviewCancelled}, or why not
     */
    public @NotNull RollbackOutcome cancel(@NotNull RollbackIssuer issuer) {
        Optional<UUID> player = issuer.player().map(Player::getUniqueId);
        if (player.isEmpty()) {
            return new RollbackOutcome.PreviewNeedsPlayer();
        }
        return previews.cancel(player.get()) ? new RollbackOutcome.PreviewCancelled()
                : new RollbackOutcome.NoPreview();
    }

    /**
     * Reverses the issuer's last applied rollback or restore: the opposite mode over exactly the events it
     * flagged, so neither an older operation with the same query nor events it left alone are touched.
     *
     * @param issuer   who undoes
     * @param listener hears progress
     * @return how it ended; never fails exceptionally
     */
    public @NotNull CompletableFuture<RollbackOutcome> undo(@NotNull RollbackIssuer issuer,
            @NotNull RollbackListener listener) {
        Optional<StorageState.Ready> ready = storage.readyNow();
        if (ready.isEmpty()) {
            return done(new RollbackOutcome.NotReady());
        }
        LastOperation last = lastOperations.get(issuer.key());
        if (last == null || networkJobs(issuer.key()).higher(last.request()) != null) {
            return done(new RollbackOutcome.NothingToUndo());
        }
        RollbackRequest request = new RollbackRequest(last.mode().opposite(), last.query(), issuer, false, listener);
        return exclusively(request, () -> inTurn(ready.get().home(), request, last.undoable()));
    }

    /**
     * Forgets what an issuer did last, when nobody can undo it (a network job's own issuer).
     *
     * @param issuer the issuer's key
     */
    public void forgetLast(@NotNull String issuer) {
        lastOperations.remove(issuer);
    }

    /**
     * Keeps the issuer from undoing what they did last while they send a network job, which is the last thing they
     * did if it gets anywhere. Operations of others are still taken into account in the meantime.
     *
     * @param issuer the issuer's key
     * @return hears whether the job was sent
     */
    public @NotNull Consumer<Boolean> sendingJob(@NotNull String issuer) {
        long job = requests.incrementAndGet();
        networkJobs(issuer).add(job);
        return sent -> {
            if (sent) {
                // The hidden operation stays: an undo of it may be waiting its turn, and has to hear of others' work.
                networkJobs(issuer).headSet(job).clear();
            } else {
                networkJobs(issuer).remove(job);
            }
        };
    }

    private @NotNull NavigableSet<Long> networkJobs(@NotNull String issuer) {
        return networkJobs.computeIfAbsent(issuer, key -> new ConcurrentSkipListSet<>());
    }

    /**
     * Whether a query stays on this server: no {@code s:}, or {@code s:} naming only this server.
     *
     * @param servers the query's server scope
     * @return {@code true} when only this server's worlds are meant
     */
    public boolean isLocal(@NotNull ServerScope servers) {
        return switch (servers) {
            case ServerScope.Local local -> true;
            case ServerScope.Named named -> named.names().equals(Set.of(configProvider.get().server().name()));
            case ServerScope.Network network -> false;
        };
    }

    /** One operation per issuer; whatever goes wrong in it becomes its outcome. */
    private @NotNull CompletableFuture<RollbackOutcome> exclusively(@NotNull RollbackRequest request,
            @NotNull Supplier<CompletableFuture<RollbackOutcome>> work) {
        String key = request.issuer().key();
        if (!running.add(key)) {
            return done(new RollbackOutcome.AlreadyRunning());
        }
        CompletableFuture<RollbackOutcome> outcome;
        try {
            outcome = work.get();
        } catch (RuntimeException e) {
            outcome = CompletableFuture.failedFuture(e);
        }
        return outcome.exceptionally(error -> failed(request, error))
                .whenComplete((result, error) -> running.remove(key));
    }

    /**
     * Reads, applies and flags once every earlier operation is over.
     *
     * @param only the events to look at, or {@code null} for every match of the query
     */
    private @NotNull CompletableFuture<RollbackOutcome> inTurn(@NotNull Shard home, @NotNull RollbackRequest request,
            @Nullable Only only) {
        long number = requests.incrementAndGet();
        return turns.take(() -> {
            if (stopped) {
                throw ChunkApplier.cutShort();
            }
            long start = System.nanoTime();
            return read(home, request, only).thenCompose(planning -> switch (planning) {
                case RollbackReader.Planning.Refused refused -> {
                    // Neither says what became of the events.
                    if (!(refused.outcome() instanceof RollbackOutcome.Unsaved
                            || refused.outcome() instanceof RollbackOutcome.TooLarge)) {
                        tellOutdated(request, only, 0);
                    }
                    yield done(refused.outcome());
                }
                case RollbackReader.Planning.Planned planned -> {
                    tellOutdated(request, only, planned.plan().events());
                    yield apply(home, request, planned.plan(), number, start);
                }
            });
        }, () -> notify(() -> request.listener().waiting(request.mode())));
    }

    /** Says how many of the events an operation is about were dealt with by someone else since. */
    private static void tellOutdated(@NotNull RollbackRequest request, @Nullable Only only, int left) {
        if (only != null && left < only.events().size()) {
            notify(() -> request.listener().outdated(request.mode(), only.events().size() - left));
        }
    }

    private @NotNull CompletableFuture<RollbackReader.Planning> read(@NotNull Shard home,
            @NotNull RollbackRequest request, @Nullable Only only) {
        return writer.save().thenCompose(saved -> switch (saved) {
            case SaveResult.Unsaved unsaved -> CompletableFuture.completedFuture(new RollbackReader.Planning.Refused(
                    new RollbackOutcome.Unsaved(request.mode(), unsaved.reason(), unsaved.waiting())));
            case SaveResult.Saved everything -> onQuery(() -> {
                try {
                    if (only == null) {
                        return reader.read(home, request);
                    }
                    return only.undo() ? reader.undo(home, request, only.events(), only.limits())
                            : reader.reread(home, request, only.events());
                } catch (SQLException e) {
                    throw new CompletionException(e);
                }
            });
        });
    }

    private @NotNull RollbackOutcome preview(@NotNull RollbackRequest request, @NotNull RollbackPlan plan) {
        int minutes = configProvider.get().rollback().previewMinutes();
        Player player = request.issuer().player().orElseThrow();
        RollbackPreviews.Preview preview = previews.show(request, plan, player, minutes);
        return new RollbackOutcome.Previewed(request.mode(), preview.plan().blocks(), minutes);
    }

    private @NotNull CompletableFuture<RollbackOutcome> apply(@NotNull Shard home, @NotNull RollbackRequest request,
            @NotNull RollbackPlan plan, long number, long startNanos) {
        RollbackSettings settings = configProvider.get().rollback();
        RollbackFlags.Operation operation = flags.open(home, plan.mode().flagsRolledBack());
        UndoLimits limits = new UndoLimits();
        // Cut short or not, what was changed is flagged, and can be undone.
        return applier.apply(plan, settings.blocksPerTick(), settings.concurrentChunks(), progress(request, operation),
                        limits)
                .handle(Changed::new)
                .thenCompose(changed -> operation.finish().thenApply(events -> {
                    if (events.size() > 0) {
                        // Only the last to touch an event can undo it.
                        Only undoable = new Only(events.filter(event -> !limits.skips(event)), limits, true);
                        lastOperations.remove(request.issuer().key());
                        lastOperations.values().stream().map(LastOperation::undoable).forEach(earlier ->
                                earlier.limits().supersede(events.filter(earlier.events()::contains), plan));
                        lastOperations.put(request.issuer().key(),
                                new LastOperation(request.mode(), request.query(), undoable, number));
                    }
                    if (changed.result() == null) {
                        throw new CompletionException(changed.error());
                    }
                    return applied(request, changed.result(), events.size(), startNanos);
                }));
    }

    private static @NotNull RollbackOutcome applied(@NotNull RollbackRequest request,
            @NotNull ChunkApplier.Result result, int events, long startNanos) {
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        log.info("{} by {}: {} event(s), {} block(s), {} item change(s), {} entit(ies), {} event(s) not applied, {} ms",
                request.mode(), request.issuer().name(), events, result.blocks(), result.items(), result.entities(),
                result.unapplied().events(), millis);
        return new RollbackOutcome.Applied(request.mode(), events, result.blocks(), result.items(), result.entities(),
                millis, result.unapplied());
    }

    private @NotNull ChunkApplier.Progress progress(@NotNull RollbackRequest request,
            @NotNull RollbackFlags.Operation operation) {
        AtomicLong last = new AtomicLong(System.nanoTime());
        return new ChunkApplier.Progress() {
            @Override
            public void settled(@NotNull List<Long> events) {
                operation.add(events);
            }

            @Override
            public void chunkDone(int done, int total) {
                long now = System.nanoTime();
                long previous = last.get();
                if (done < total && now - previous >= PROGRESS_INTERVAL_NANOS && last.compareAndSet(previous, now)) {
                    RollbackService.notify(() -> request.listener().progress(request.mode(), done, total));
                }
            }
        };
    }

    private @NotNull RollbackOutcome failed(@NotNull RollbackRequest request, @NotNull Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (cause instanceof CancellationException) {
            log.warn("{} by {}: {}", request.mode(), request.issuer().name(), cause.getMessage());
        } else {
            log.warn("{} by {} failed", request.mode(), request.issuer().name(), cause);
        }
        return new RollbackOutcome.Failed(Objects.requireNonNullElse(cause.getMessage(),
                cause.getClass().getSimpleName()));
    }

    /**
     * Runs work on the query executor. A full executor fails the future instead of throwing into the
     * thread that completed the previous stage (the writer or a region thread).
     */
    private <T> @NotNull CompletableFuture<T> onQuery(@NotNull Supplier<T> work) {
        try {
            return CompletableFuture.supplyAsync(work, executors.query());
        } catch (RejectedExecutionException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private static void notify(@NotNull Runnable call) {
        try {
            call.run();
        } catch (RuntimeException e) {
            log.warn("A rollback listener failed", e);
        }
    }

    private static @NotNull CompletableFuture<RollbackOutcome> done(@NotNull RollbackOutcome outcome) {
        return CompletableFuture.completedFuture(outcome);
    }

    /** How changing the world ended: with a result, or with an error after part of it. */
    private record Changed(@Nullable ChunkApplier.Result result, @Nullable Throwable error) {
    }

    /**
     * An issuer's last applied operation, for undo.
     *
     * @param mode     the mode
     * @param query    the query its events were found with
     * @param undoable the events it flagged, without those an undo leaves alone
     * @param request  its number among everything asked for: a later network job hides it
     */
    private record LastOperation(@NotNull RollbackMode mode, @NotNull LookupQuery query, @NotNull Only undoable,
            long request) {
    }

    /**
     * The events an operation is about when it is not every match of its query.
     *
     * @param events the events
     * @param limits what an undone operation left for this one, else empty
     * @param undo   whether an operation changed them, which this one reverses, or a preview showed them
     */
    private record Only(@NotNull EventIdSet events, @NotNull UndoLimits limits, boolean undo) {

        private static @NotNull Only previewed(@NotNull EventIdSet events) {
            return new Only(events, new UndoLimits(), false);
        }
    }
}
