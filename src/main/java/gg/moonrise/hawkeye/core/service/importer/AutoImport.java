package gg.moonrise.hawkeye.core.service.importer;

import gg.moonrise.hawkeye.config.file.AutoImportSettings;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.moss.spring.Enableable;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Starts the CoreProtect import without a command when {@code auto-import.enabled} is set, for a server
 * whose owner is not there when it restarts. It runs once per server start, on the first tick: every plugin
 * is enabled by then, so {@link ImportService} sees whether CoreProtect still runs, and the import then
 * waits for storage. An import the restart interrupted continues from its checkpoint; a complete one reads
 * nothing. Progress and the result go to the log, as nobody issued a command to reply to.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class AutoImport implements Enableable {

    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull StorageManager storage;
    private final @NotNull ImportService importService;
    private final @NotNull ServerThreads threads;

    @Override
    public void onEnable() {
        if (!configProvider.get().autoImport().enabled()) {
            return;
        }
        log.info("auto-import is on: the CoreProtect import starts once the server has started");
        threads.runGlobal(() -> storage.ready()
                .thenCompose(ready -> runOnce())
                .whenComplete((result, error) -> {
                    if (error != null) {
                        log.error("The automatic CoreProtect import could not start", error);
                    }
                }));
    }

    /**
     * Runs the import now when {@code auto-import.enabled} is set, from {@code auto-import.source}.
     *
     * @return what the run did, once the import ended; never fails exceptionally
     */
    public @NotNull CompletableFuture<AutoImportResult> runOnce() {
        AutoImportSettings settings = configProvider.get().autoImport();
        if (!settings.enabled()) {
            return CompletableFuture.completedFuture(new AutoImportResult.Disabled());
        }
        return importService.start(settings.source(), new LogListener()).thenApply(outcome -> {
            report(outcome);
            return new AutoImportResult.Ran(outcome);
        });
    }

    private void report(@NotNull ImportOutcome outcome) {
        switch (outcome) {
            case ImportOutcome.Finished finished -> {
                ImportProgress totals = finished.totals();
                log.info("Automatic CoreProtect import done: {} event(s) imported in this run, {} in all, {} row(s) "
                        + "skipped, {} row(s) left. Set auto-import.enabled to false once nothing is left",
                        totals.imported(), totals.importedTotal(), totals.skippedTotal(), totals.rowsRemaining());
            }
            case ImportOutcome.Cancelled cancelled -> log.info("Automatic CoreProtect import stopped after {} event(s) "
                    + "({} in all); it continues at the next server start", cancelled.totals().imported(),
                    cancelled.totals().importedTotal());
            case ImportOutcome.AlreadyRunning running ->
                    log.info("Automatic CoreProtect import not started: an import is already running");
            case ImportOutcome.NotReady notReady ->
                    log.warn("Automatic CoreProtect import not started: the database is not connected");
            case ImportOutcome.SourceMissing missing -> log.warn("Automatic CoreProtect import not started: no "
                    + "CoreProtect config or database at {} (auto-import.source)", missing.path());
            case ImportOutcome.SourceInvalid invalid ->
                    log.warn("Automatic CoreProtect import not started: {}", invalid.reason());
            case ImportOutcome.CoreProtectRunning running -> log.warn("Automatic CoreProtect import not started: "
                    + "CoreProtect is enabled on this server and keeps its database in use. Remove its jar and "
                    + "restart; the import then starts by itself");
            case ImportOutcome.SourceMigrating migrating -> log.warn("Automatic CoreProtect import not started: a "
                    + "CoreProtect migration of the database is incomplete");
            case ImportOutcome.OrderChanged changed -> log.warn("Automatic CoreProtect import not started: its "
                    + "checkpoint was taken in another scan order than the database has now");
            case ImportOutcome.Superseded superseded -> log.warn("Automatic CoreProtect import stopped: another "
                    + "server imports the same database");
            case ImportOutcome.Failed failed -> log.warn("Automatic CoreProtect import failed: {}. What it "
                    + "imported stays; it continues at the next server start", failed.reason());
        }
    }

    /** Writes the progress of an import nobody watches to the log. */
    private static final class LogListener implements ImportListener {

        @Override
        public void progress(@NotNull ImportProgress progress) {
            log.info("Automatic CoreProtect import: {} event(s) in this run, {} in all, {}% of the database read, "
                    + "{} events/s", progress.imported(), progress.importedTotal(), progress.percent(),
                    String.format(Locale.ROOT, "%.0f", progress.eventsPerSecond()));
        }
    }
}
