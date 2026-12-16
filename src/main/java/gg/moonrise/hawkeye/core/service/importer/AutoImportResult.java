package gg.moonrise.hawkeye.core.service.importer;

import org.jetbrains.annotations.NotNull;

/** What an automatic import run did ({@link AutoImport#runOnce()}). */
public sealed interface AutoImportResult {

    /** {@code auto-import.enabled} is off. */
    record Disabled() implements AutoImportResult {
    }

    /**
     * The import was started.
     *
     * @param outcome how it ended
     */
    record Ran(@NotNull ImportOutcome outcome) implements AutoImportResult {
    }
}
