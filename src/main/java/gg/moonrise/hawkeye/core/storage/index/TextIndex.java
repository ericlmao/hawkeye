package gg.moonrise.hawkeye.core.storage.index;

import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.index.SegmentIndexRepository;
import gg.moonrise.hawkeye.core.repository.index.TextIndexRepository;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.storage.archive.SegmentCache;
import gg.moonrise.hawkeye.core.storage.index.place.IdRuns;
import gg.moonrise.hawkeye.core.storage.index.place.SegmentPlaces;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.core.storage.segment.SegmentHeader;
import gg.moonrise.hawkeye.core.storage.segment.UnitScan;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.util.text.SearchText;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * The item text part of the {@link SegmentIndex} (docs/architecture.md, "Segment index"): per trigram of the
 * item names and lore in the archive ({@link SearchText}), the ids of the segments whose items hold it
 * ({@code text_segment}). A search for {@code name:excalibur} reads only the segments holding every trigram
 * of "excalibur" among their names, instead of every segment's payloads. The caller holds the state lock for
 * every write.
 *
 * <p>It has its own {@code indexed_from} (row 2 of {@code segment_index}, schema version 8), because it was
 * added after the place and actor parts: catching up needs every payload of a segment decoded, so it runs
 * after the place catch-up, a few segments at a time, decoding outside the transaction that writes the rows.
 * A rewritten segment's old id is not taken out of the rows (finding its trigrams would mean decoding it): a
 * stored id that no longer exists is ignored by readers, and the rows lose it when they are trimmed.
 */
@SpringComponent
@RequiredArgsConstructor
public final class TextIndex {

    /** Segments indexed per catch-up transaction. */
    public static final int CATCH_UP_BATCH = 8;

    private final @NotNull TextIndexRepository texts;
    private final @NotNull SegmentIndexRepository state;
    private final @NotNull SegmentRepository segments;
    private final @NotNull SegmentCache cache;

    /**
     * Whether the text index narrows a filter: it has an item search whose every needle is at least
     * {@link SearchText#GRAM} characters long (a shorter one has no trigram, so it could be anywhere).
     *
     * @param filter the filter
     * @return {@code true} when {@link #plan} applies
     */
    public boolean applies(@NotNull EventFilter filter) {
        if (!filter.filtersItems()) {
            return false;
        }
        return filter.items().names().stream().allMatch(TextIndex::long3)
                && filter.items().lore().stream().allMatch(TextIndex::long3);
    }

    /**
     * The indexed segments that can hold an item the filter's search accepts: for each needle the segments
     * holding all of its trigrams, any needle of a kind, and both kinds when names and lore are searched.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param filter     a filter the index {@linkplain #applies applies} to
     * @return the segment ids (some may no longer exist)
     * @throws SQLException when reading fails
     */
    public @NotNull IdRuns plan(@NotNull Connection connection, @NotNull Sql sql, @NotNull EventFilter filter)
            throws SQLException {
        Set<String> names = filter.items().names();
        Set<String> lore = filter.items().lore();
        TreeSet<Long> wanted = new TreeSet<>();
        names.forEach(needle -> SearchText.grams(needle, false, wanted::add));
        lore.forEach(needle -> SearchText.grams(needle, true, wanted::add));
        Map<Long, IdRuns> rows = new TreeMap<>();
        texts.read(connection, sql, wanted).forEach((gram, body) -> rows.put(gram, IdRuns.fromBytes(body)));
        Optional<IdRuns> byName = names.isEmpty() ? Optional.empty() : Optional.of(any(names, false, rows));
        Optional<IdRuns> byLore = lore.isEmpty() ? Optional.empty() : Optional.of(any(lore, true, rows));
        if (byName.isPresent() && byLore.isPresent()) {
            return byName.get().intersect(byLore.get());
        }
        return byName.or(() -> byLore).orElseGet(IdRuns::new);
    }

    /**
     * Records segments just written: their ids join the rows of their trigrams, ids below the oldest stored
     * segment are dropped from every row rewritten, and a row left empty is deleted.
     *
     * @param connection a connection inside the writing transaction
     * @param sql        the shard's SQL context
     * @param added      the new segments
     * @param oldest     the oldest stored segment id (0 when none is stored)
     * @throws SQLException when reading or writing fails
     */
    public void apply(@NotNull Connection connection, @NotNull Sql sql, @NotNull List<SegmentContent> added,
            long oldest) throws SQLException {
        TreeSet<Long> touched = new TreeSet<>();
        for (SegmentContent content : added) {
            for (long gram : content.grams()) {
                touched.add(gram);
            }
        }
        if (touched.isEmpty()) {
            return;
        }
        Map<Long, IdRuns> rows = new TreeMap<>();
        texts.read(connection, sql, touched).forEach((gram, body) -> rows.put(gram, IdRuns.fromBytes(body)));
        touched.forEach(gram -> rows.computeIfAbsent(gram, ignored -> new IdRuns()));
        for (SegmentContent content : added) {
            for (long gram : content.grams()) {
                rows.get(gram).add(content.segment());
            }
        }
        List<TextIndexRepository.Row> written = new ArrayList<>(rows.size());
        List<Long> empty = new ArrayList<>();
        rows.forEach((gram, ids) -> {
            ids.dropBelow(oldest);
            if (ids.isEmpty()) {
                empty.add(gram);
            } else {
                written.add(new TextIndexRepository.Row(gram, ids.max(), ids.toBytes()));
            }
        });
        texts.delete(connection, sql, empty);
        texts.write(connection, sql, written);
    }

    /**
     * Deletes the rows that name no stored segment any more (after a purge).
     *
     * @param connection a connection inside the purging transaction
     * @param sql        the shard's SQL context
     * @param oldest     the oldest stored segment id, or {@link Long#MAX_VALUE} when none is stored
     * @return the number of rows deleted
     * @throws SQLException when writing fails
     */
    public int trim(@NotNull Connection connection, @NotNull Sql sql, long oldest) throws SQLException {
        return texts.deleteOlderThan(connection, sql, oldest);
    }

    /**
     * Indexes up to some of the segments below the text index's {@code indexed_from}, newest first,
     * {@link #CATCH_UP_BATCH} per transaction. Each batch is read and decoded on a connection of its own
     * first; its transaction then only checks that no other catch-up moved {@code indexed_from} meanwhile and
     * writes the rows, so the write lock is never held for the decoding.
     *
     * @param shard       the shard
     * @param maxSegments the most segments to index
     * @return how many were indexed
     * @throws SQLException when reading or writing fails
     */
    public int catchUp(@NotNull Shard shard, int maxSegments) throws SQLException {
        Database database = shard.database();
        Sql sql = database.sql();
        int done = 0;
        while (done < maxSegments) {
            int batch = Math.min(CATCH_UP_BATCH, maxSegments - done);
            Optional<Pending> pending = database.read(connection -> pending(connection, shard, batch));
            if (pending.isEmpty()) {
                break;
            }
            Pending read = pending.get();
            boolean written = database.transaction(connection -> {
                state.lockIndexedFrom(connection, sql);
                if (!state.textIndexedFrom(connection, sql).equals(Optional.of(read.indexedFrom()))) {
                    return false;
                }
                apply(connection, sql, read.contents(), segments.oldestSegmentId(connection, sql));
                state.setTextIndexedFrom(connection, sql, read.contents().getLast().segment());
                return true;
            });
            if (!written) {
                break;
            }
            done += read.contents().size();
        }
        return done;
    }

    /**
     * Whether stored segments are missing from the text index.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @return {@code true} when a segment below its {@code indexed_from} exists
     * @throws SQLException when reading fails
     */
    public boolean missing(@NotNull Connection connection, @NotNull Sql sql) throws SQLException {
        Optional<Long> indexedFrom = state.textIndexedFrom(connection, sql);
        return indexedFrom.isPresent() && !segments.idsBelow(connection, sql, indexedFrom.get(), 1).isEmpty();
    }

    /** The next batch of segments to catch up, read and decoded; empty when none is missing. */
    private @NotNull Optional<Pending> pending(@NotNull Connection connection, @NotNull Shard shard, int batch)
            throws SQLException {
        Sql sql = shard.database().sql();
        Optional<Long> indexedFrom = state.textIndexedFrom(connection, sql);
        if (indexedFrom.isEmpty()) {
            return Optional.empty();
        }
        List<Long> ids = segments.idsBelow(connection, sql, indexedFrom.get(), batch);
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        List<SegmentContent> contents = new ArrayList<>(ids.size());
        for (SegmentRow segment : segments.rows(connection, sql, ids)) {
            SegmentHeader header = cache.header(shard.database(), segment.id(), segment.header());
            contents.add(new SegmentContent(SegmentPlaces.builder(segment.id()).build(), new int[0],
                    gramsOf(connection, sql, segment.id(), header)));
        }
        if (contents.isEmpty()) {
            return Optional.empty();
        }
        // In the order of ids (newest first), so the last one is the new indexed_from.
        contents.sort((a, b) -> Long.compare(b.segment(), a.segment()));
        if (contents.getLast().segment() != ids.getLast()) {
            // The smallest id was deleted meanwhile: mark it done too, it holds nothing any more.
            contents.add(new SegmentContent(SegmentPlaces.builder(ids.getLast()).build(), new int[0], new long[0]));
        }
        return Optional.of(new Pending(indexedFrom.get(), contents));
    }

    /** The trigrams of a stored segment's items: every unit with payloads is read, only payloads decoded. */
    private long @NotNull [] gramsOf(@NotNull Connection connection, @NotNull Sql sql, long segment,
            @NotNull SegmentHeader header) throws SQLException {
        List<Integer> units = new ArrayList<>();
        List<ByteRange> ranges = new ArrayList<>();
        for (int unit = 0; unit < header.unitCount(); unit++) {
            if (header.unitInfo(unit).payloadLength() > 0) {
                units.add(unit);
                ranges.add(header.unit(unit));
            }
        }
        TextGrams grams = new TextGrams();
        if (ranges.isEmpty()) {
            return grams.build();
        }
        List<byte[]> frames = segments.readRanges(connection, sql, segment, ranges);
        for (int i = 0; i < units.size(); i++) {
            byte[] bytes = frames.get(i);
            UnitScan scan = new UnitScan(header, units.get(i), bytes, 0, bytes.length);
            boolean[] hasData = scan.hasData();
            for (int row = 0; row < hasData.length; row++) {
                if (hasData[row]) {
                    grams.add(scan.data(row));
                }
            }
        }
        return grams.build();
    }

    /** For each needle the segments holding all its trigrams; their union. */
    private static @NotNull IdRuns any(@NotNull Collection<String> needles, boolean lore,
            @NotNull Map<Long, IdRuns> rows) {
        IdRuns out = new IdRuns();
        for (String needle : needles) {
            IdRuns all = null;
            for (long gram : SearchText.grams(needle, lore)) {
                IdRuns row = rows.getOrDefault(gram, new IdRuns());
                all = all == null ? row : all.intersect(row);
                if (all.isEmpty()) {
                    break;
                }
            }
            if (all != null) {
                out.addAll(all);
            }
        }
        return out;
    }

    private static boolean long3(@NotNull String needle) {
        return needle.length() >= SearchText.GRAM;
    }

    /**
     * A catch-up batch read before its transaction.
     *
     * @param indexedFrom the text index's {@code indexed_from} when it was read
     * @param contents    the segments' trigrams, newest first
     */
    private record Pending(long indexedFrom, @NotNull List<SegmentContent> contents) {
    }
}
