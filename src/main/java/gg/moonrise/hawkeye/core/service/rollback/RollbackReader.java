package gg.moonrise.hawkeye.core.service.rollback;

import gg.moonrise.hawkeye.config.file.RollbackSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.service.query.ZoneQueries;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlanBuilder;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlanOptions;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlanner;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongPredicate;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Reads the events of an operation from this server's worlds and plans it. Blocks on the database. */
@SpringComponent
@RequiredArgsConstructor
public final class RollbackReader {

    private final @NotNull StorageManager storage;
    private final @NotNull EventStore store;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull RollbackPlanner planner;

    /**
     * Counts and reads the events a request matches and plans them.
     *
     * @param home    the home shard
     * @param request the operation; its listener hears the count
     * @return the plan, or why there is none
     * @throws SQLException when reading fails
     */
    public @NotNull Planning read(@NotNull Shard home, @NotNull RollbackRequest request) throws SQLException {
        return read(home, request, null, new UndoLimits());
    }

    /**
     * Plans again what an earlier operation was about: only those events, and of them only the ones still in the
     * state this operation starts from, whatever happened to the others since.
     *
     * @param home    the home shard
     * @param request the operation, with the query the events were found with
     * @param events  the events
     * @param limits  what the undone operation left for this one, empty when it is not an undo
     * @return the plan, or why there is none
     * @throws SQLException when reading fails
     */
    public @NotNull Planning reread(@NotNull Shard home, @NotNull RollbackRequest request, @NotNull EventIdSet events,
            @NotNull UndoLimits limits) throws SQLException {
        return events.size() == 0 ? new Planning.Refused(new RollbackOutcome.NothingToDo(request.mode()))
                : read(home, request, events, limits);
    }

    private @NotNull Planning read(@NotNull Shard home, @NotNull RollbackRequest request, @Nullable EventIdSet only,
            @NotNull UndoLimits limits) throws SQLException {
        RollbackSettings settings = configProvider.get().rollback();
        RollbackMode mode = request.mode();
        PlanOptions options = PlanOptions.of(settings, request.issuer().origin());
        LookupQuery asked = only == null ? request.query() : request.query().withTime(only.window());
        Optional<LookupQuery> query = planner.query(asked, mode, options);
        if (query.isEmpty()) {
            return new Planning.Refused(new RollbackOutcome.NothingToDo(mode));
        }
        ShardScope scope = new ShardScope.Scopes(Set.of(storage.worldScope()));
        List<LookupQuery> owned = ZoneQueries.owned(configProvider.get().network(), storage.worldScope(),
                configProvider.get().server().name(), query.get());
        long max = only == null && settings.maxEvents() > 0 ? settings.maxEvents() : Long.MAX_VALUE;
        long count = 0;
        if (only == null) {
            long newest = store.newestSegment(home);
            count = count(home, owned, scope);
            // A purge replaces a segment it takes a part of, and a count that meets it then misses the rest. Only the
            // read below is sure to find that.
            if (count == 0 && store.newestSegment(home) == newest) {
                return new Planning.Refused(new RollbackOutcome.NothingToDo(mode));
            }
            if (count > max) {
                // Events the archiver moves between the counts of the two tiers are counted twice; not twice in a row.
                count = Math.min(count, count(home, owned, scope));
            }
            if (count > max) {
                return new Planning.Refused(new RollbackOutcome.TooLarge(count, settings.maxEvents()));
            }
            if (count > 0) {
                request.listener().started(mode, count);
            }
        }
        // The time around an earlier operation can hold far more events than the operation itself was allowed.
        LongPredicate wanted = only == null ? id -> true : id -> only.contains(id) && !limits.skips(id);
        PlanBuilder builder = planner.builder(mode, options, limits);
        long read = 0;
        for (LookupQuery part : owned) {
            List<StoredEvent> events = store.findAll(home, part, scope, wanted);
            read += events.size();
            if (read <= max) {
                events.forEach(builder::add);
            }
        }
        if (read > max) {
            // Events were stored after the count: by this server, by an import or from the spool of another one.
            return new Planning.Refused(new RollbackOutcome.TooLarge(read, settings.maxEvents()));
        }
        if (only == null && count == 0 && read > 0) {
            request.listener().started(mode, read);
        }
        RollbackPlan plan = builder.build();
        return plan.isEmpty() ? new Planning.Refused(new RollbackOutcome.NothingToDo(mode))
                : new Planning.Planned(plan);
    }

    private long count(@NotNull Shard home, @NotNull List<LookupQuery> parts, @NotNull ShardScope scope)
            throws SQLException {
        long count = 0;
        for (LookupQuery part : parts) {
            count += store.count(home, part, scope);
        }
        return count;
    }

    /** The planning step's result. */
    public sealed interface Planning {

        /**
         * Ready to apply or preview.
         *
         * @param plan the plan
         */
        record Planned(@NotNull RollbackPlan plan) implements Planning {
        }

        /**
         * Nothing to apply.
         *
         * @param outcome why
         */
        record Refused(@NotNull RollbackOutcome outcome) implements Planning {
        }
    }
}
