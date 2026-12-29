package gg.moonrise.hawkeye.core.service.importer.pipeline;

import gg.moonrise.hawkeye.core.service.importer.mapping.RowMapper;
import gg.moonrise.hawkeye.entity.importer.source.SourceNames;
import gg.moonrise.hawkeye.entity.importer.source.SourceReference;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * Keeps the dictionaries of a run up to date. CoreProtect goes on writing while the import reads, and can write a name
 * after the rows that use it, so an id the snapshot lacks is looked for in every batch, however long it was missing.
 * The first row of a batch with an id that was never looked for has all dictionaries read again. Ids that were missing
 * then are asked for by id first, all of them at once, and only when one has a name now everything is read again: rows
 * with an id CoreProtect has no name for cost each batch a small query instead of all its names. Used by the import
 * thread only.
 */
@RequiredArgsConstructor
final class NameRefresh {

    /** With more missing ids than this, everything is read without asking first. */
    private static final int MAX_ASKED = 1_000;

    private final @NotNull Names source;
    private final @NotNull RowMapper mapper;
    private boolean read;
    private boolean asked;

    /** Starts a batch: missing names are looked for again. */
    void batch() {
        read = false;
        asked = false;
    }

    /**
     * Reads the dictionaries again when that can name more of a row, at most once per batch.
     *
     * @param row the row to be mapped next
     * @throws SQLException when reading fails
     */
    void before(@NotNull SourceRow row) throws SQLException {
        if (mapper.knows(row)) {
            return;
        }
        if (!read && worthReading(row)) {
            mapper.names(source.read());
            read = true;
        }
        if (read) {
            mapper.missed(row);
        }
    }

    private boolean worthReading(@NotNull SourceRow row) throws SQLException {
        if (!mapper.missedBefore(row)) {
            return true;
        }
        if (asked) {
            return false;
        }
        asked = true;
        Set<SourceReference> missed = mapper.missed();
        return missed.size() > MAX_ASKED || source.anyNamed(missed);
    }

    /** The source's dictionaries. */
    interface Names {

        /**
         * Reads all dictionaries.
         *
         * @return the snapshot
         * @throws SQLException when reading fails
         */
        @NotNull SourceNames read() throws SQLException;

        /**
         * Whether at least one of some ids has a name.
         *
         * @param references the ids
         * @return {@code true} when a snapshot read now has one of them
         * @throws SQLException when reading fails
         */
        boolean anyNamed(@NotNull Collection<SourceReference> references) throws SQLException;
    }
}
