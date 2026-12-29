package gg.moonrise.hawkeye.core.service.importer.pipeline;

import gg.moonrise.hawkeye.core.repository.coreprotect.schema.SourceDialect;
import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectSource;
import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectSources;
import gg.moonrise.hawkeye.core.service.importer.ImportListener;
import gg.moonrise.hawkeye.core.service.importer.ImportOutcome;
import gg.moonrise.hawkeye.core.service.importer.ImportProgress;
import gg.moonrise.hawkeye.core.service.importer.mapping.block.BlockDataDecoder;
import gg.moonrise.hawkeye.core.service.importer.mapping.block.BlockStates;
import gg.moonrise.hawkeye.core.service.importer.mapping.item.ItemDecoder;
import gg.moonrise.hawkeye.core.service.importer.mapping.MappedRow;
import gg.moonrise.hawkeye.core.service.importer.mapping.RowMapper;
import gg.moonrise.hawkeye.core.storage.importer.ImportStore;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.importer.CheckpointResult;
import gg.moonrise.hawkeye.entity.importer.ImportState;
import gg.moonrise.hawkeye.entity.importer.source.SourceCursor;
import gg.moonrise.hawkeye.entity.importer.source.SourceLocation;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import gg.moonrise.hawkeye.entity.importer.source.SourceSettings;
import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import gg.moonrise.hawkeye.entity.importer.source.SourceType;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.redact.RedactedErrors;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * One import of a CoreProtect database (docs/architecture.md, "Imports"): finds and opens the source,
 * takes its checkpoint, k-way merges its tables by time ({@link SourceMerge}), maps each row
 * ({@link RowMapper}) and writes a segment with its checkpoint whenever a batch closes
 * ({@link SegmentWriter}). A batch closes when it holds {@link RunSettings#batchEvents()} events or
 * {@link RunSettings#batchBytes()} of payload, when {@link RunSettings#checkpointRows()} rows were consumed
 * without filling one, when the source is read to its end, or on cancel; except at the end it closes only
 * between two seconds unless it holds twice as much, so in practice no second of the source
 * is split over two runs.
 *
 * <p>A run imports what the source held when it began, up to its {@link RunHorizon}: the start minus the
 * source's settle time ({@code CoreProtectSource#settleSeconds}, for rows a server engine may still be
 * making visible). Later rows (a CoreProtect that is still logging) are left unread for the next run:
 * every table then stops at the same time, so the next run's rows are all newer than what is stored and
 * none has to be displaced. In rowid order a row stamped more than {@link RunHorizon#FUTURE_SECONDS} ahead
 * (a clock that ran ahead) is consumed and skipped, because waiting for its time would hold back the rows
 * behind it; in time order no row past the horizon is ever consumed.
 *
 * <p>Before reading, every stored cursor is checked against the source ({@code CoreProtectSource#anchor}):
 * a table a CoreProtect purge renumbered continues by time.
 *
 * <p>Runs on one thread; {@link #cancel()} and {@link #progress()} may be called from any thread.
 */
@Slf4j
public final class ImportRun {

    /** What every source key starts with: {@code coreprotect:<scope>:<fingerprint>}. */
    public static final String SOURCE_KEY = "coreprotect:";

    /** How many consumed rows pass between progress checks. */
    public static final int CHECK_ROWS = 4096;

    private final @NotNull RunSettings settings;
    private final @NotNull CoreProtectSources sources;
    private final @NotNull ImportStore store;
    private final @NotNull Shard home;
    private final @NotNull Clock clock;
    private final @NotNull Executor executor;
    private final @NotNull ImportListener listener;
    private final @NotNull BlockStates blockStates;
    private final @NotNull ItemDecoder items;
    private final @NotNull BlockDataDecoder blockData;
    private volatile boolean cancelled;
    private volatile ImportProgress latest;
    private long lastReport;

    /**
     * A run, not started.
     *
     * @param settings    what to import
     * @param sources     opens CoreProtect databases
     * @param store       the import storage
     * @param home        the home shard
     * @param clock       the clock
     * @param executor    where segment frames are compressed
     * @param listener    hears how it goes
     * @param blockStates the server's block state normalisation
     * @param items       the item metadata decoder
     * @param blockData   the decoder of what blocks held
     */
    public ImportRun(@NotNull RunSettings settings, @NotNull CoreProtectSources sources, @NotNull ImportStore store,
            @NotNull Shard home, @NotNull Clock clock, @NotNull Executor executor, @NotNull ImportListener listener,
            @NotNull BlockStates blockStates, @NotNull ItemDecoder items, @NotNull BlockDataDecoder blockData) {
        this.settings = settings;
        this.sources = sources;
        this.store = store;
        this.home = home;
        this.clock = clock;
        this.executor = executor;
        this.listener = listener;
        this.blockStates = blockStates;
        this.items = items;
        this.blockData = blockData;
    }

    /** Asks the run to stop: the batch it is on closes at the next second and is written. */
    public void cancel() {
        cancelled = true;
    }

    /**
     * Whether the run was asked to stop.
     *
     * @return {@code true} from {@link #cancel()} on
     */
    public boolean cancelled() {
        return cancelled;
    }

    /**
     * Where the run stands.
     *
     * @return the latest snapshot, or empty before the source is open
     */
    public @NotNull Optional<ImportProgress> progress() {
        return Optional.ofNullable(latest);
    }

    /**
     * Runs the import on the calling thread.
     *
     * @return how it ended; every failure is an outcome, never an exception
     */
    public @NotNull ImportOutcome call() {
        return switch (sources.locate(settings.argument(), settings.defaultFolder(), settings.baseFolder())) {
            case SourceLocation.Missing missing -> new ImportOutcome.SourceMissing(missing.path());
            case SourceLocation.Invalid invalid -> new ImportOutcome.SourceInvalid(invalid.reason());
            case SourceLocation.Found found -> open(found.settings());
        };
    }

    private @NotNull ImportOutcome open(@NotNull SourceSettings source) {
        if (source.type() == SourceType.DUCKDB && settings.coreProtectEnabled()) {
            return new ImportOutcome.CoreProtectRunning();
        }
        try (CoreProtectSource opened = sources.open(source)) {
            return begin(opened);
        } catch (SQLException | RuntimeException e) {
            // A driver's message can name the user ("Access denied for user 'root'@..."): never log or show it.
            Throwable safe = RedactedErrors.safe(e, source.redactor());
            log.warn("The CoreProtect import from {} failed", source.describe(), safe);
            return new ImportOutcome.Failed(Objects.requireNonNullElse(safe.getMessage(),
                    safe.getClass().getSimpleName()));
        }
    }

    private @NotNull ImportOutcome begin(@NotNull CoreProtectSource source) throws SQLException {
        if (source.migrating()) {
            return new ImportOutcome.SourceMigrating();
        }
        String key = SOURCE_KEY + settings.scope() + ":" + source.fingerprint();
        ImportState state = store.begin(home, key, settings.serverName(), settings.scope(), source.order(),
                clock.millis());
        if (!state.order().equals(source.order())) {
            return new ImportOutcome.OrderChanged();
        }
        ServerNode node = store.node(home, state);
        SegmentWriter writer = new SegmentWriter(store, home, node, settings.scope(), key, executor, state);
        return importRows(source, writer, node);
    }

    private @NotNull ImportOutcome importRows(@NotNull CoreProtectSource source, @NotNull SegmentWriter writer,
            @NotNull ServerNode node) throws SQLException {
        ImportState start = writer.holding();
        boolean resumed = start.imported() > 0 || !start.cursors().isEmpty();
        String description = source.settings().describe();
        RunTally tally = new RunTally(start);
        Set<SourceTable> tables = source.tables();
        anchor(source, tables, tally, description);
        RunHorizon horizon = RunHorizon.of(settings.startedMillis(),
                Math.max(source.settleSeconds(), settings.settleSeconds()), source.timeOrder());
        RowMapper mapper = new RowMapper(source.names(), blockStates, items, blockData, horizon.lastMillis());
        SourceMerge merge = new SourceMerge(source::read, tables, tally::cursor, settings.pageRows(), horizon);
        // Any later, and CoreProtect has written the names of every row up to the horizon.
        long namesComplete = horizon.lastMillis() + SourceDialect.SERVER_SETTLE_SECONDS * 1000;
        RowEstimate estimate = new RowEstimate(source::remaining, description,
                source.timeOrder() ? RowEstimate.TIME_ORDER_MILLIS : 0);
        if (resumed) {
            log.info("Resuming the CoreProtect import from {} into node {}: {} event(s) imported before",
                    description, node.name(), start.imported());
        } else {
            log.info("Importing CoreProtect history from {} into node {} ({} tables)", description, node.name(),
                    tables.size());
        }
        lastReport = clock.millis();
        if (!cancelled) {
            ImportProgress first = publish(tally, description, resumed,
                    estimate.count(tables, tally::cursor, tally.rowsRead(), lastReport));
            lastReport = clock.millis();
            notify(() -> listener.started(first));
        }
        while (true) {
            Batch batch = fill(source, merge, mapper, namesComplete, tally, () -> report(estimate, tables, tally,
                    description, resumed));
            if (writer.write(batch.events(), tally, batch.exhausted(), clock.millis())
                    instanceof CheckpointResult.Superseded) {
                log.warn("The CoreProtect import from {} stopped: another run moved its checkpoint", description);
                return new ImportOutcome.Superseded();
            }
            if (batch.exhausted()) {
                // Rows past the horizon stay for the next run: say how many, rather than nothing.
                long later = merge.held() ? estimate.count(tables, tally::cursor, tally.rowsRead(), clock.millis())
                        : 0;
                ImportProgress totals = publish(tally, description, resumed, later);
                logEnd("finished", description, totals);
                if (later > 0) {
                    log.info("About {} row(s) of {} were logged after {} and are left for the next run", later,
                            description, Instant.ofEpochSecond(horizon.seconds()));
                }
                return new ImportOutcome.Finished(totals);
            }
            if (cancelled) {
                ImportProgress totals = publish(tally, description, resumed, estimate.left(tally.rowsRead()));
                logEnd("cancelled", description, totals);
                return new ImportOutcome.Cancelled(totals);
            }
            report(estimate, tables, tally, description, resumed);
        }
    }

    /**
     * Checks every stored cursor against the source before reading starts: a table renumbered since the
     * checkpoint (a SQLite {@code /co purge}) continues by time instead of from a row id that now names
     * another row.
     */
    private static void anchor(@NotNull CoreProtectSource source, @NotNull Set<SourceTable> tables,
            @NotNull RunTally tally, @NotNull String description) throws SQLException {
        for (SourceTable table : tables) {
            SourceCursor stored = tally.cursor(table);
            SourceCursor anchored = source.anchor(table, stored);
            if (!anchored.equals(stored)) {
                log.warn("The {} table of {} was renumbered since the last import (a CoreProtect purge): continuing "
                                + "by time after rowid {} instead of {}", table.tableName(), description,
                        anchored.rowId(), stored.rowId());
                tally.reanchor(table, anchored);
            }
        }
    }

    /**
     * Consumes rows until the batch closes (see the class comment). The dictionaries are re-read at most once, for the
     * first row that names an id they lack. An id that is missing even after CoreProtect had the time to write it
     * ({@code namesComplete}) has no name: other rows with it do not have all dictionaries read again.
     */
    private @NotNull Batch fill(@NotNull CoreProtectSource source, @NotNull SourceMerge merge,
            @NotNull RowMapper mapper, long namesComplete, @NotNull RunTally tally, @NotNull Reporter reporter)
            throws SQLException {
        List<PendingEvent> events = new ArrayList<>();
        long bytes = 0;
        boolean refreshed = false;
        long lastTime = Long.MIN_VALUE;
        while (true) {
            Optional<SourceRow> head = merge.peek();
            if (head.isEmpty()) {
                // Every table is read to its end, or the next row in merge order lies past the horizon.
                return new Batch(events, true);
            }
            if (overfull(events, bytes, tally) || closing(events, bytes, tally) && head.get().time() != lastTime) {
                return new Batch(events, false);
            }
            SourceRow row = merge.next();
            if (!refreshed && !mapper.knows(row)) {
                boolean complete = clock.millis() >= namesComplete;
                mapper.names(source.names());
                if (complete) {
                    mapper.giveUp(row);
                }
                refreshed = true;
            }
            switch (mapper.map(row)) {
                case MappedRow.Mapped mapped -> {
                    events.add(mapped.event());
                    bytes += mapped.event().data() == null ? 0 : mapped.event().data().length;
                }
                case MappedRow.Skipped skipped -> tally.skipped(skipped.reason());
            }
            tally.consumed(row);
            lastTime = row.time();
            if (tally.sinceCheckpoint() % CHECK_ROWS == 0) {
                reporter.check();
            }
        }
    }

    /** Twice what closes a batch: it closes even inside a second (never in practice). */
    private boolean overfull(@NotNull List<PendingEvent> events, long bytes, @NotNull RunTally tally) {
        return events.size() >= 2L * settings.batchEvents() || bytes >= 2 * settings.batchBytes()
                || tally.sinceCheckpoint() >= 2 * settings.checkpointRows();
    }

    private boolean closing(@NotNull List<PendingEvent> events, long bytes, @NotNull RunTally tally) {
        return cancelled || events.size() >= settings.batchEvents() || bytes >= settings.batchBytes()
                || tally.sinceCheckpoint() >= settings.checkpointRows();
    }

    /** Publishes a snapshot, and tells the listener when the progress interval has passed. */
    private void report(@NotNull RowEstimate estimate, @NotNull Set<SourceTable> tables, @NotNull RunTally tally,
            @NotNull String description, boolean resumed) {
        long now = clock.millis();
        if (now - lastReport < settings.progressMillis()) {
            publish(tally, description, resumed, estimate.left(tally.rowsRead()));
            return;
        }
        lastReport = now;
        ImportProgress progress = publish(tally, description, resumed, cancelled ? estimate.left(tally.rowsRead())
                : estimate.refresh(tables, tally::cursor, tally.rowsRead(), now));
        notify(() -> listener.progress(progress));
    }

    private @NotNull ImportProgress publish(@NotNull RunTally tally, @NotNull String description, boolean resumed,
            long remaining) {
        ImportProgress progress = tally.progress(description, resumed, remaining,
                clock.millis() - settings.startedMillis());
        latest = progress;
        return progress;
    }

    private void logEnd(@NotNull String how, @NotNull String description, @NotNull ImportProgress totals) {
        log.info("The CoreProtect import from {} {}: {} event(s) in {} s ({} in all), {} row(s) read, skipped {}, "
                        + "{} displaced, {} item blob(s) and the data of {} block(s) could not be decoded", description,
                how, totals.imported(), Math.round(totals.seconds()), totals.importedTotal(), totals.rowsRead(), totals.skipped(),
                totals.displaced(), items.failures(), blockData.failures());
    }

    private static void notify(@NotNull Runnable call) {
        try {
            call.run();
        } catch (RuntimeException e) {
            log.warn("An import listener failed", e);
        }
    }

    /** A progress check from inside the read loop. */
    @FunctionalInterface
    private interface Reporter {

        void check() throws SQLException;
    }

    /**
     * A closed batch.
     *
     * @param events    the mapped events
     * @param exhausted whether every table is read to its end
     */
    private record Batch(@NotNull List<PendingEvent> events, boolean exhausted) {
    }
}
