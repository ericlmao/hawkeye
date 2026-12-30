package gg.moonrise.hawkeye.core.storage.index;

import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.index.SegmentIndexRepository;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.storage.archive.RemovedSegment;
import gg.moonrise.hawkeye.core.storage.archive.SegmentCache;
import gg.moonrise.hawkeye.core.storage.index.place.ChunkRef;
import gg.moonrise.hawkeye.core.storage.index.place.IdRuns;
import gg.moonrise.hawkeye.core.storage.index.place.SegmentPlaces;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.core.storage.segment.SegmentHeader;
import gg.moonrise.hawkeye.core.storage.segment.UnitScan;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * The segment index (docs/architecture.md, "Segment index"): which segments a lookup has to read. Its
 * place part is the {@link PlaceIndex}, its actor part the {@link ActorIndex}, its item text part the
 * {@link TextIndex}; all are changed in the same transactions, under the same lock. One
 * {@code indexed_from} covers places and actors, the text part has its own (it was added later and catches
 * up after them). It is changed in the transaction that writes or rewrites a
 * segment, trimmed after a purge, and caught up for segments written before it existed or after it was
 * emptied ({@code indexed_from}); every change takes the state lock first. A lookup reads only the
 * segments the index names, plus every segment below {@code indexed_from}.
 */
@SpringComponent
@RequiredArgsConstructor
public final class SegmentIndex {

    /** Segments indexed per catch-up transaction. */
    public static final int CATCH_UP_BATCH = 64;

    /** Batches read again in one call because a purge or rewrite changed them before their transaction. */
    private static final int CATCH_UP_RETRIES = 3;

    private final @NotNull SegmentIndexRepository state;
    private final @NotNull PlaceIndex places;
    private final @NotNull ActorIndex actors;
    private final @NotNull TextIndex texts;
    private final @NotNull SegmentRepository segments;
    private final @NotNull SegmentCache cache;

    /**
     * What one catch-up call did.
     *
     * @param indexed how many segments it indexed
     * @param more    whether segments are still missing from the index
     */
    public record CatchUp(int indexed, boolean more) {
    }

    /**
     * Records a segment just written, in the writing transaction.
     *
     * @param connection a connection inside the transaction that inserted the segment
     * @param shard      the shard
     * @param content    the places and actors of the segment's rows
     * @throws SQLException when reading or writing fails
     */
    public void added(@NotNull Connection connection, @NotNull Shard shard, @NotNull SegmentContent content)
            throws SQLException {
        Sql sql = shard.database().sql();
        state.lockIndexedFrom(connection, sql);
        apply(connection, shard, List.of(content), Optional.empty());
    }

    /**
     * Records that a segment was rewritten: its id leaves the rows its header names, and its replacement
     * (when anything was kept) is added.
     *
     * @param connection  a connection inside the rewriting transaction, after the old segment is deleted
     * @param shard       the shard
     * @param removed     the old segment
     * @param replacement the places and actors of the new segment, when one was written
     * @throws SQLException when reading or writing fails
     */
    public void replaced(@NotNull Connection connection, @NotNull Shard shard, @NotNull RemovedSegment removed,
            @NotNull Optional<SegmentContent> replacement) throws SQLException {
        Sql sql = shard.database().sql();
        state.lockIndexedFrom(connection, sql);
        apply(connection, shard, replacement.stream().toList(), Optional.of(removed));
    }

    /**
     * Deletes the rows that name no stored segment any more (after a purge).
     *
     * @param connection a connection inside the purging transaction
     * @param shard      the shard
     * @return the number of rows deleted
     * @throws SQLException when reading or writing fails
     */
    public int trim(@NotNull Connection connection, @NotNull Shard shard) throws SQLException {
        Sql sql = shard.database().sql();
        state.lockIndexedFrom(connection, sql);
        long oldest = segments.oldestSegmentId(connection, sql);
        long bound = oldest == 0 ? Long.MAX_VALUE : oldest;
        return places.trim(connection, sql, bound) + actors.trim(connection, sql, bound)
                + texts.trim(connection, sql, bound);
    }

    /**
     * Indexes up to some of the segments below {@code indexed_from}, newest first, a batch per
     * transaction, lowering {@code indexed_from} with each batch. Each batch is read and decoded on a
     * connection of its own first; its transaction then only checks that {@code indexed_from} and the batch's
     * segments are unchanged and writes the rows, so the write lock is never held for reading and decoding
     * (a batch that changed meanwhile is read again). Once the places and actors of every
     * segment are indexed and budget is left, the item text part catches up too, at most
     * {@link TextIndex#CATCH_UP_BATCH} segments per call (each needs its payloads decoded).
     *
     * @param shard       the shard
     * @param maxSegments the most segments to index
     * @return how many were indexed (by either part) and whether more are missing from either
     * @throws SQLException when reading or writing fails
     */
    public @NotNull CatchUp catchUp(@NotNull Shard shard, int maxSegments) throws SQLException {
        Database database = shard.database();
        Sql sql = database.sql();
        int done = 0;
        int retries = 0;
        while (done < maxSegments) {
            int batch = Math.min(CATCH_UP_BATCH, maxSegments - done);
            Optional<PendingBatch> pending = database.read(connection -> pending(connection, shard, batch));
            if (pending.isEmpty()) {
                break;
            }
            PendingBatch read = pending.get();
            boolean written = database.lockingTransaction(connection -> {
                long indexedFrom = state.lockIndexedFrom(connection, sql);
                if (indexedFrom != read.indexedFrom()
                        || !segments.idsBelow(connection, sql, indexedFrom, read.ids().size()).equals(read.ids())) {
                    return false;
                }
                apply(connection, shard, read.contents(), Optional.empty());
                state.setIndexedFrom(connection, sql, read.ids().getLast());
                return true;
            });
            if (written) {
                done += read.ids().size();
            } else if (++retries > CATCH_UP_RETRIES) {
                break;
            }
        }
        boolean placesMissing = database.read(connection -> missing(connection, database.sql()));
        if (!placesMissing && done < maxSegments) {
            done += texts.catchUp(shard, Math.min(TextIndex.CATCH_UP_BATCH, maxSegments - done));
        }
        boolean more = placesMissing || database.read(connection -> texts.missing(connection, database.sql()));
        return new CatchUp(done, more);
    }

    /**
     * The segments a lookup has to read: those the index names for the filter, plus every segment below
     * {@code indexed_from}. The place part narrows a filter with an area of at most
     * {@link PlaceIndex#MAX_AREA_CHUNKS} chunks, the actor part one listing 1 to
     * {@link ActorIndex#MAX_ACTORS} actors, the text part an item search of needles of at least three
     * characters; when several do, the plan is what all of them name. Empty when none does: then every
     * candidate's header decides.
     *
     * @param connection a connection
     * @param shard      the shard
     * @param filter     the filter
     * @return the segment ids (some may no longer exist)
     * @throws SQLException when reading fails
     */
    public @NotNull Optional<IdRuns> plan(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter) throws SQLException {
        return readPlan(connection, shard, filter).segments();
    }

    /**
     * {@link #plan}, with the units of some segments: where the item text part knows that a search's
     * trigrams are in only a few units of a segment, only those can hold a match.
     *
     * @param connection a connection
     * @param shard      the shard
     * @param filter     the filter
     * @return the plan
     * @throws SQLException when reading fails
     */
    public @NotNull ReadPlan readPlan(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter) throws SQLException {
        Optional<IdRuns> byPlaceOrActor = placeOrActorPlan(connection, shard, filter);
        Optional<TextIndex.Plan> byText = textPlan(connection, shard, filter);
        if (byText.isEmpty()) {
            return byPlaceOrActor.map(ids -> ReadPlan.of(ids, Map.of())).orElseGet(ReadPlan::everything);
        }
        IdRuns segments = byPlaceOrActor.isPresent() ? byPlaceOrActor.get().intersect(byText.get().segments())
                : byText.get().segments();
        return ReadPlan.of(segments, byText.get().units());
    }

    /** The text part's plan plus every segment below its own {@code indexed_from}; empty when it does not apply. */
    private @NotNull Optional<TextIndex.Plan> textPlan(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter) throws SQLException {
        if (!texts.applies(filter)) {
            return Optional.empty();
        }
        Sql sql = shard.database().sql();
        // Read before the rows: catching up only adds rows for segments below this value.
        Optional<Long> indexedFrom = state.textIndexedFrom(connection, sql);
        if (indexedFrom.isEmpty()) {
            return Optional.empty();
        }
        TextIndex.Plan plan = texts.plan(connection, sql, filter);
        if (indexedFrom.get() > 1) {
            plan.segments().addAll(IdRuns.range(0, indexedFrom.get() - 1));
        }
        return Optional.of(plan);
    }

    /** The place and actor parts' plan; empty when neither applies. */
    private @NotNull Optional<IdRuns> placeOrActorPlan(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter) throws SQLException {
        Optional<NavigableMap<ChunkRef, Boolean>> chunks = places.chunks(filter);
        boolean byActor = actors.applies(filter);
        if (chunks.isEmpty() && !byActor) {
            return Optional.empty();
        }
        Sql sql = shard.database().sql();
        // Read before the rows: catching up only adds rows for segments below this value.
        Optional<Long> indexedFrom = state.indexedFrom(connection, sql);
        if (indexedFrom.isEmpty()) {
            return Optional.empty();
        }
        IdRuns out;
        if (chunks.isPresent()) {
            out = places.plan(connection, shard, filter, chunks.get());
            if (byActor && !out.isEmpty()) {
                out = out.intersect(actors.plan(connection, sql, filter));
            }
        } else {
            out = actors.plan(connection, sql, filter);
        }
        // Every segment below indexed_from is a candidate: (place + old) and (actor + old) = both + old.
        if (indexedFrom.get() > 1) {
            out.addAll(IdRuns.range(0, indexedFrom.get() - 1));
        }
        return Optional.of(out);
    }

    /**
     * The next batch of segments to catch up, read and decoded without a lock; empty when none is missing.
     * A segment deleted between listing and reading is simply left out: the transaction sees the ids change
     * and the batch is read again.
     */
    private @NotNull Optional<PendingBatch> pending(@NotNull Connection connection, @NotNull Shard shard, int batch)
            throws SQLException {
        Sql sql = shard.database().sql();
        Optional<Long> indexedFrom = state.indexedFrom(connection, sql);
        if (indexedFrom.isEmpty()) {
            throw new SQLException("the segment index has no state row");
        }
        List<Long> ids = segments.idsBelow(connection, sql, indexedFrom.get(), batch);
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        List<SegmentContent> added = new ArrayList<>(ids.size());
        for (SegmentRow segment : segments.rows(connection, sql, ids)) {
            SegmentHeader header = cache.header(shard.database(), segment.id(), segment.header());
            added.add(new SegmentContent(placesOf(connection, shard, segment.id(), header), header.actorIds(),
                    SegmentTexts.NONE));
        }
        return Optional.of(new PendingBatch(indexedFrom.get(), ids, added));
    }

    /**
     * A catch-up batch read ahead of its transaction.
     *
     * @param indexedFrom {@code indexed_from} when it was read
     * @param ids         the segments below it, newest first
     * @param contents    their places and actors
     */
    private record PendingBatch(long indexedFrom, @NotNull List<Long> ids, @NotNull List<SegmentContent> contents) {
    }

    private boolean missing(@NotNull Connection connection, @NotNull Sql sql) throws SQLException {
        Optional<Long> indexedFrom = state.indexedFrom(connection, sql);
        return indexedFrom.isPresent() && !segments.idsBelow(connection, sql, indexedFrom.get(), 1).isEmpty();
    }

    /** Every part's write path, under the state lock the caller holds. */
    private void apply(@NotNull Connection connection, @NotNull Shard shard, @NotNull List<SegmentContent> added,
            @NotNull Optional<RemovedSegment> removal) throws SQLException {
        Sql sql = shard.database().sql();
        long oldest = segments.oldestSegmentId(connection, sql);
        places.apply(connection, shard, added.stream().map(SegmentContent::places).toList(), removal, oldest);
        actors.apply(connection, sql, added, removal, oldest);
        // Catch-up contents of the place part carry no trigrams: the text part catches up on its own.
        texts.apply(connection, sql, added, oldest);
    }

    /** The places of a stored segment's rows, from its units' positions (nothing else is decoded). */
    private @NotNull SegmentPlaces placesOf(@NotNull Connection connection, @NotNull Shard shard, long segment,
            @NotNull SegmentHeader header) throws SQLException {
        List<ByteRange> ranges = new ArrayList<>(header.unitCount());
        for (int unit = 0; unit < header.unitCount(); unit++) {
            ranges.add(header.unit(unit));
        }
        List<byte[]> frames = segments.readRanges(connection, shard.database().sql(), segment, ranges);
        int[] worldIds = header.worldIds();
        SegmentPlaces.Builder builder = SegmentPlaces.builder(segment);
        for (int unit = 0; unit < header.unitCount(); unit++) {
            byte[] bytes = frames.get(unit);
            UnitScan scan = new UnitScan(header, unit, bytes, 0, bytes.length);
            int[] worlds = scan.worldIndexes();
            long[] positions = scan.positions();
            for (int row = 0; row < positions.length; row++) {
                builder.add(worldIds[worlds[row]], positions[row]);
            }
        }
        return builder.build();
    }
}
