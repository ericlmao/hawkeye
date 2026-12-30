package gg.moonrise.hawkeye.core.service.lookup.page;

import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.service.lookup.KillVictims;
import gg.moonrise.hawkeye.core.service.lookup.LookupOutcome;
import gg.moonrise.hawkeye.core.service.lookup.LookupService;
import gg.moonrise.hawkeye.core.service.lookup.LookupCursor;
import gg.moonrise.hawkeye.core.service.lookup.LookupTotal;
import gg.moonrise.hawkeye.core.service.lookup.LookupWarning;
import gg.moonrise.hawkeye.core.service.query.QueryTargets;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.moss.spring.SpringComponent;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Opens lookups and turns their pages. Opening runs the first page and a bounded count in parallel and
 * starts the sender's session ({@link LookupSessions}): the count reads at most {@link #COUNT_SEGMENTS}
 * ({@link #ITEM_COUNT_SEGMENTS} for an item search)
 * archive segments per shard, so a large result shows a lower bound ({@link LookupTotal.AtLeast})
 * rather than making the first page wait for the whole history. The exact count then runs in the background
 * ({@code lookup.background-counts} at once, the sender's previous one cancelled) and becomes the session's total
 * when it ends, so the pages after the first name their count. Turning to page {@code n} reads it
 * from its known start, or walks forward from the last known page when {@code n} is further, recording
 * every page start it passes; past a lower bound it keeps walking until the rows end, and once they do
 * the session's total becomes exact. A walk reads up to {@link #WALK_ROWS} rows per query, so a long
 * jump costs a few queries rather than one per page, and it ends between two of them once its page is known not to
 * exist (the exact count landed) or the sender opened another lookup. A shown page's player kills from before kills
 * kept their victim are named from the death snapshots next to them ({@link KillVictims}).
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class LookupPager {

    /** The most rows one walking query reads. */
    public static final int WALK_ROWS = 1_000;

    /** The most archive segment bodies the count of an opened lookup reads per shard. */
    public static final int COUNT_SEGMENTS = 16;

    /**
     * The same for an item or text search ({@code name:}, {@code text:} ...): every candidate segment's payloads are read,
     * about a hundred times a column match, so the count stops sooner and shows a lower bound ("4+").
     */
    public static final int ITEM_COUNT_SEGMENTS = 4;

    private final @NotNull LookupService lookupService;
    private final @NotNull LookupSessions sessions;
    private final @NotNull KillVictims killVictims;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull QueryTargets queryTargets;

    /** The exact counts running behind opened lookups, by session key; guarded by itself. */
    private final Map<String, BackgroundCount> backgroundCounts = new HashMap<>();
    /** Set when the plugin disables; no count starts after it. Guarded by {@link #backgroundCounts}. */
    private boolean closed;
    /** Tests only: see {@link #beforeInstall(Consumer)}. */
    private volatile @Nullable Consumer<LookupQuery> beforeInstall;

    /**
     * Runs a new lookup and shows its first page; the sender's session starts over with it.
     *
     * @param sender   who looks it up
     * @param query    the query
     * @param pageSize events per page
     * @return the first page, or why there is none
     */
    public @NotNull CompletableFuture<PageResult> open(@NotNull CommandSender sender, @NotNull LookupQuery query,
            int pageSize) {
        cancelBackgroundCount(LookupSessions.key(sender));
        CompletableFuture<LookupOutcome> count = lookupService.count(query,
                query.searchesPayloads() ? ITEM_COUNT_SEGMENTS : COUNT_SEGMENTS);
        return lookupService.page(query, 0, pageSize)
                .thenCombine(count, (page, total) -> opened(sender, query, pageSize, page, total))
                .thenCompose(this::withVictims)
                .exceptionally(LookupPager::failed);
    }

    /**
     * Shows a page of the sender's last lookup. One of other servers needs the permission for them each time.
     *
     * @param sender who asks, on their own thread
     * @param number the page number; below 1 means page 1
     * @return the page, or why there is none
     */
    public @NotNull CompletableFuture<PageResult> page(@NotNull CommandSender sender, int number) {
        return sessions.get(sender).map(session -> page(sender, session, number))
                .orElseGet(() -> CompletableFuture.completedFuture(new PageResult.NoSession()));
    }

    /**
     * Shows another page of a lookup the sender has on their screen, like {@link #page(CommandSender, int)}, unless it
     * is not their last one any more.
     *
     * @param sender who asks, on their own thread
     * @param shown  the page on the screen
     * @param number the page number; below 1 means page 1
     * @return the page, or why there is none
     */
    public @NotNull CompletableFuture<PageResult> turn(@NotNull CommandSender sender, @NotNull PageView shown,
            int number) {
        return sessions.get(sender).map(session -> session.query() == shown.query() ? page(sender, session, number)
                        : CompletableFuture.<PageResult>completedFuture(new PageResult.Superseded()))
                .orElseGet(() -> CompletableFuture.completedFuture(new PageResult.NoSession()));
    }

    private @NotNull CompletableFuture<PageResult> page(@NotNull CommandSender sender, @NotNull LookupSession session,
            int number) {
        // As for a lookup that is typed again. This runs on the sender's own thread, where permissions may be asked.
        if (!(session.query().servers() instanceof ServerScope.Local) && !sender.hasPermission(Permissions.NETWORK)) {
            return CompletableFuture.completedFuture(new PageResult.NetworkNotAllowed());
        }
        int target = Math.max(1, number);
        OptionalInt pages = session.pages();
        if (pages.isPresent() && target > pages.getAsInt()) {
            return CompletableFuture.completedFuture(new PageResult.OutOfRange(pages.getAsInt()));
        }
        return walk(sender, session, Math.min(target, session.knownPages()), target)
                .thenCompose(this::withVictims)
                .thenApply(result -> sessions.replaced(sender, session.query()) ? new PageResult.Superseded() : result)
                .exceptionally(LookupPager::failed);
    }

    /**
     * Whether the sender has opened another lookup since a page was read. Its buttons would turn the pages of that
     * one, so a screen that is about to show the page over it leaves it out.
     *
     * @param sender who asked for the page
     * @param result the page, or why there is none
     * @return {@code true} for a page of a lookup that is not their last any more; not when that one expired
     */
    public boolean superseded(@NotNull CommandSender sender, @NotNull PageResult result) {
        return result instanceof PageResult.Shown shown && sessions.replaced(sender, shown.view().query());
    }

    /** A shown page with the victims of its older player kills named ({@link KillVictims}). */
    private @NotNull CompletableFuture<PageResult> withVictims(@NotNull PageResult result) {
        if (!(result instanceof PageResult.Shown shown)) {
            return CompletableFuture.completedFuture(result);
        }
        PageView view = shown.view();
        return killVictims.name(view.query().servers(), view.events()).thenApply(events -> events == view.events()
                ? result : new PageResult.Shown(new PageView(view.query(), view.page(), view.pageSize(), view.total(),
                events, view.hasMore(), view.warnings(), view.counting())));
    }

    private @NotNull PageResult opened(@NotNull CommandSender sender, @NotNull LookupQuery query, int pageSize,
            @NotNull LookupOutcome page, @NotNull LookupOutcome count) {
        return switch (page) {
            case LookupOutcome.Page first -> {
                LookupTotal total = firstTotal(LookupTotal.of(count), first);
                List<LookupCursor> starts = new ArrayList<>();
                // Pinned beside the first event, so new events never move page 1 (newest first: they come before
                // it; oldest first: they come last anyway). A bare id keeps the first event's ties on the page.
                long pinned = first.events().isEmpty() ? 0 : first.events().getFirst().id()
                        + (query.order().newestFirst() ? 1 : -1);
                starts.add(new LookupCursor(pinned));
                if (first.hasMore()) {
                    starts.add(LookupCursor.after(first.events().getLast()));
                }
                List<LookupWarning> warnings = new ArrayList<>(first.warnings());
                if (count instanceof LookupOutcome.Count counted) {
                    warnings.addAll(counted.warnings());
                }
                // With a shard missing, an exact count would miss it too.
                boolean counting = install(sender, new LookupSession(query, pageSize, total, starts),
                        total instanceof LookupTotal.AtLeast && warnings.isEmpty());
                yield new PageResult.Shown(new PageView(query, 1, pageSize, total, first.events(), first.hasMore(),
                        distinctShards(warnings), counting));
            }
            case LookupOutcome.Problem problem -> new PageResult.Unavailable(problem);
            case LookupOutcome.Count unexpected -> throw new IllegalStateException("a page lookup returned a count");
        };
    }

    /**
     * Makes an opened lookup the sender's session and cancels the count behind their previous one, as one step under
     * the counts' lock: a lookup of theirs opened at the same time comes before or after, never between, so it
     * cannot cancel the count of the session that stays.
     *
     * <p>When {@code countExactly} is set (page 1 showed a lower bound), counts the lookup exactly behind its first
     * page and makes the count the session's total when it ends; nothing is sent. A count takes one of
     * {@code lookup.background-counts} per shard it reads (each holds a query thread), and is skipped when they are
     * taken; a count that fails, times out or misses a shard leaves the lower bound.
     *
     * @return whether a count started
     */
    private boolean install(@NotNull CommandSender sender, @NotNull LookupSession session, boolean countExactly) {
        LookupQuery query = session.query();
        Consumer<LookupQuery> hook = beforeInstall;
        if (hook != null) {
            hook.accept(query);
        }
        String key = LookupSessions.key(sender);
        int limit = configProvider.get().lookup().backgroundCounts();
        int weight = countExactly ? threads(query) : 0;
        CompletableFuture<LookupOutcome> count;
        synchronized (backgroundCounts) {
            sessions.put(sender, session);
            BackgroundCount previous = backgroundCounts.remove(key);
            if (previous != null) {
                previous.count().cancel(false);
            }
            if (!countExactly || closed) {
                return false;
            }
            int taken = backgroundCounts.values().stream().mapToInt(BackgroundCount::weight).sum();
            if (taken + weight > limit) {
                if (limit > 0) {
                    log.debug("Background counts take {} of {} slot(s); {} keeps the lower bound", taken, limit,
                            sender.getName());
                }
                return false;
            }
            count = lookupService.countInBackground(query);
            backgroundCounts.put(key, new BackgroundCount(query, count, weight));
        }
        count.whenComplete((outcome, error) -> {
            // The total lands before the entry goes, so a page never sees neither (counting() reads the entry).
            OptionalLong exact = exactTotal(outcome);
            if (exact.isPresent()) {
                sessions.update(sender, query, current -> current.total() instanceof LookupTotal.AtLeast atLeast
                        && exact.getAsLong() >= atLeast.events()
                        ? current.withTotal(new LookupTotal.Exact(exact.getAsLong())) : current);
            } else if (!(error instanceof CancellationException)) {
                log.debug("The background count for {} ended without an exact total: {}", sender.getName(),
                        error != null ? error.toString() : outcome);
            }
            synchronized (backgroundCounts) {
                backgroundCounts.computeIfPresent(key, (k, running) -> running.count() == count ? null : running);
            }
        });
        // A count that already ended (the database not ready) gave nothing to wait for.
        return mayGiveTotal(count);
    }

    /** Whether a background count still runs, or ended with a total its callback is about to give the session. */
    private static boolean mayGiveTotal(@NotNull CompletableFuture<LookupOutcome> count) {
        return !count.isDone() || !count.isCompletedExceptionally() && exactTotal(count.getNow(null)).isPresent();
    }

    /** The total of a background count that may become the session's: exact, with every shard read. */
    private static @NotNull OptionalLong exactTotal(@Nullable LookupOutcome outcome) {
        return outcome instanceof LookupOutcome.Count counted && counted.exact() && counted.warnings().isEmpty()
                ? OptionalLong.of(counted.total()) : OptionalLong.empty();
    }

    /** The query threads a count of the query holds: one per shard it reads (the targets are cached). */
    private int threads(@NotNull LookupQuery query) {
        try {
            return Math.max(1, queryTargets.shards(query.servers()).size());
        } catch (RuntimeException e) {
            log.debug("Could not resolve the shards of a background count: {}", e.toString());
            return Integer.MAX_VALUE / 2;
        }
    }

    /**
     * Cancels every background count, so the query pool's shutdown does not wait for one.
     */
    @PreDestroy
    public void cancelBackgroundCounts() {
        List<BackgroundCount> running;
        synchronized (backgroundCounts) {
            closed = true;
            running = List.copyOf(backgroundCounts.values());
            backgroundCounts.clear();
        }
        running.forEach(count -> count.count().cancel(false));
    }

    /** Whether the exact count of a sender's lookup still runs behind it. */
    private boolean counting(@NotNull CommandSender sender, @NotNull LookupQuery query) {
        synchronized (backgroundCounts) {
            BackgroundCount running = backgroundCounts.get(LookupSessions.key(sender));
            return running != null && running.query() == query && mayGiveTotal(running.count());
        }
    }

    /**
     * Tests only: runs once a lookup's first page and bounded count are read, on the thread that finished the later
     * of them (normally a query thread), just before the lookup becomes the sender's session.
     *
     * @param hook what to run, given the lookup; {@code null} for nothing
     */
    void beforeInstall(@Nullable Consumer<LookupQuery> hook) {
        beforeInstall = hook;
    }

    /** Cancels the count running behind a sender's last lookup, if any. */
    private void cancelBackgroundCount(@NotNull String key) {
        BackgroundCount running;
        synchronized (backgroundCounts) {
            running = backgroundCounts.remove(key);
        }
        if (running != null) {
            running.count().cancel(false);
        }
    }

    /**
     * An exact count running behind an opened lookup.
     *
     * @param query  the lookup it counts
     * @param count  its result
     * @param weight the query threads it may hold: one per shard it reads
     */
    private record BackgroundCount(@NotNull LookupQuery query, @NotNull CompletableFuture<LookupOutcome> count,
            int weight) {
    }

    /**
     * Reads from page {@code from} (whose start is known) up to page {@code target}, a batch of pages
     * per query.
     */
    private @NotNull CompletableFuture<PageResult> walk(@NotNull CommandSender sender, @NotNull LookupSession session,
            int from, int target) {
        int pageSize = session.pageSize();
        int batch = Math.min(target - from + 1, Math.max(1, WALK_ROWS / pageSize));
        return lookupService.page(session.query(), session.start(from), batch * pageSize).thenCompose(outcome ->
                switch (outcome) {
                    case LookupOutcome.Page rows -> walked(sender, session, from, target, rows);
                    case LookupOutcome.Problem problem ->
                            CompletableFuture.completedFuture(new PageResult.Unavailable(problem));
                    case LookupOutcome.Count unexpected ->
                            throw new IllegalStateException("a page lookup returned a count");
                });
    }

    private @NotNull CompletableFuture<PageResult> walked(@NotNull CommandSender sender, @NotNull LookupSession session,
            int from, int target, @NotNull LookupOutcome.Page rows) {
        int pageSize = session.pageSize();
        List<StoredEvent> events = rows.events();
        long read = (long) (from - 1) * pageSize + events.size();
        // Page from + j starts below the last event of page from + j - 1.
        List<LookupCursor> starts = new ArrayList<>(events.size() / pageSize);
        for (int end = pageSize; end < events.size() || end == events.size() && rows.hasMore(); end += pageSize) {
            starts.add(LookupCursor.after(events.get(end - 1)));
        }
        UnaryOperator<LookupSession> change = current -> {
            // Rows that end with a shard missing say nothing about the total.
            LookupSession next = rows.hasMore() || !rows.warnings().isEmpty() ? current
                    : current.withTotal(ended(current.total(), false, read));
            return next.withStarts(from + 1, starts);
        };
        // Read before the session: a count gives its total before it leaves, so a lower bound read after this
        // with no count running is one no count will replace.
        boolean counting = counting(sender, session.query());
        // Applied to the latest state, so an exact count that ended meanwhile is kept.
        LookupSession updated = sessions.update(sender, session.query(), change).orElseGet(() -> {
            log.debug("A newer lookup replaced the session of {} during a page walk", sender.getName());
            return change.apply(session);
        });
        // As a long: a page number is what somebody typed.
        long skipped = (long) (target - from) * pageSize;
        if (skipped < events.size() || (skipped == 0 && target == 1)) {
            int offset = (int) skipped;
            int end = Math.min(events.size(), offset + pageSize);
            boolean hasMore = end < events.size() || rows.hasMore();
            return CompletableFuture.completedFuture(new PageResult.Shown(new PageView(session.query(), target,
                    pageSize, updated.total(), events.subList(offset, end), hasMore, rows.warnings(),
                    updated.total() instanceof LookupTotal.AtLeast && counting)));
        }
        if (!rows.hasMore() || events.isEmpty()) {
            int last = from + Math.max(0, (events.size() + pageSize - 1) / pageSize - 1);
            return CompletableFuture.completedFuture(new PageResult.OutOfRange(events.isEmpty()
                    ? Math.max(1, from - 1) : last));
        }
        OptionalInt pages = updated.pages();
        if (pages.isPresent() && target > pages.getAsInt()) {
            return CompletableFuture.completedFuture(new PageResult.OutOfRange(pages.getAsInt()));
        }
        if (sessions.replaced(sender, session.query())) {
            log.debug("Stopped walking to page {} for {}: they opened another lookup", target, sender.getName());
            return CompletableFuture.completedFuture(new PageResult.Superseded());
        }
        int next = from + events.size() / pageSize;
        return walk(sender, updated, next, target);
    }

    /**
     * The total shown with page 1: a lower bound is never below the rows page 1 found (the page and the
     * count may have read different segments), and it is exact when page 1 is the last and read every shard.
     *
     * @param counted what the bounded count gave
     * @param first   page 1
     * @return the total
     */
    public static @NotNull LookupTotal firstTotal(@NotNull LookupTotal counted, @NotNull LookupOutcome.Page first) {
        long seen = first.events().size() + (first.hasMore() ? 1 : 0);
        LookupTotal total = counted instanceof LookupTotal.AtLeast atLeast && atLeast.events() < seen
                ? new LookupTotal.AtLeast(seen) : counted;
        // Rows that end with a shard missing say nothing about the total.
        return first.warnings().isEmpty() ? ended(total, first.hasMore(), first.events().size()) : total;
    }

    /**
     * A lower bound becomes exact once the rows have ended: every event before the last read was on a
     * full page. So does an exact count, which may include events newer than page 1 (it ran later), while the
     * pages never show them.
     *
     * @param total   the total so far
     * @param hasMore whether rows follow the last one read
     * @param read    the events from the newest to the last one read
     */
    private static @NotNull LookupTotal ended(@NotNull LookupTotal total, boolean hasMore, long read) {
        return !hasMore && (total instanceof LookupTotal.AtLeast || total instanceof LookupTotal.Exact)
                ? new LookupTotal.Exact(read) : total;
    }

    private static @NotNull List<LookupWarning> distinctShards(@NotNull List<LookupWarning> warnings) {
        Set<String> seen = new HashSet<>();
        return warnings.stream().filter(warning -> seen.add(warning.shard())).toList();
    }

    private static @NotNull PageResult failed(@NotNull Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        log.error("A lookup failed", cause);
        return new PageResult.Unavailable(new LookupOutcome.Failed(Objects.requireNonNullElse(cause.getMessage(),
                cause.getClass().getSimpleName())));
    }
}
