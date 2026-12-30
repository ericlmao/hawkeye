package gg.moonrise.hawkeye.core.storage.archive;

import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.event.PayloadRule;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.Interruption;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.storage.index.ReadPlan;
import gg.moonrise.hawkeye.core.storage.index.SegmentIndex;
import gg.moonrise.hawkeye.core.storage.index.TextGrams;
import gg.moonrise.hawkeye.core.storage.index.TextRow;
import gg.moonrise.hawkeye.core.storage.segment.BestIds;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.core.storage.segment.ColumnRules;
import gg.moonrise.hawkeye.core.storage.segment.Palettes;
import gg.moonrise.hawkeye.core.storage.segment.SegmentHeader;
import gg.moonrise.hawkeye.core.storage.segment.SegmentMatch;
import gg.moonrise.hawkeye.core.storage.segment.Segments;
import gg.moonrise.hawkeye.core.storage.segment.SharedColumns;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.query.EventCount;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.LongPredicate;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The read path of the {@link Archive}: lists the candidate segments of a filter ({@link SegmentPages}),
 * parses each header (cached), skips segments and units that cannot match, fetches the selected units by
 * byte range and matches the filter's column rules on their columns ({@link Segments#match}); only when a
 * row matched does it get the segment's ids (cache or shared frames) and apply the id rules. Also decodes
 * whole segments for a rewrite. Runs on the caller's connection and transaction; built by {@link Archive}.
 */
@RequiredArgsConstructor
public final class SegmentReader {

    private final @NotNull SegmentRepository segmentRepository;
    private final @NotNull SegmentCache cache;
    private final @NotNull SegmentIndex segmentIndex;

    /**
     * Reads candidate segments in order until none can improve the page.
     *
     * @param connection  a connection
     * @param shard       the shard
     * @param filter      the filter
     * @param cursor      the exclusive keyset bound, 0 for none
     * @param newestFirst the order
     * @param best        the best ids so far
     * @return the matching rows
     * @throws SQLException when reading fails, or the thread was interrupted (SQL state {@code 70100})
     */
    public @NotNull List<EventRow> read(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter, long cursor, boolean newestFirst, @NotNull BestIds best) throws SQLException {
        FoundRows found = new FoundRows(Long.MAX_VALUE);
        read(connection, shard, filter, cursor, newestFirst, best, id -> true, found);
        return found.rows();
    }

    /**
     * Reads every candidate segment, oldest first, and then every one stored since it began. A purge replaces a
     * segment it only takes a part of by one with a new id, which the segment index did not name when this asked it:
     * the events that were kept would be missing. So an event can come twice. Ends after the segment with which there
     * are too many.
     *
     * @param connection a connection
     * @param shard      the shard
     * @param filter     the filter
     * @param wanted     the ids to return; no rows are built for the others
     * @param found      receives the matching rows
     * @throws SQLException when reading fails, or the thread was interrupted (SQL state {@code 70100})
     */
    public void readAll(@NotNull Connection connection, @NotNull Shard shard, @NotNull EventFilter filter,
            @NotNull LongPredicate wanted, @NotNull FoundRows found) throws SQLException {
        Sql sql = shard.database().sql();
        PayloadRule items = filter.filtersPayloads() ? filter.payloadRule() : null;
        long newest = segmentRepository.newestSegmentId(connection, sql);
        read(connection, shard, filter, 0, false, null, wanted, found);
        while (!found.tooMany()) {
            Interruption.check();
            // By id, so that what replaces one of them meanwhile is listed further on. One that is gone when it is read
            // makes the read fail: its events are never left out.
            List<SegmentRow> stored = segmentRepository.byIdBetween(connection, sql, newest + 1, Long.MAX_VALUE,
                    Archive.SEGMENT_PAGE);
            for (SegmentRow segment : stored) {
                newest = segment.id();
                SegmentHeader header = header(shard, segment);
                SegmentMatch match = match(connection, shard, segment, header, filter,
                        units(header, filter, TextRow.EVERY_UNIT));
                if (match.count() > 0 && !found.addAll(match.rows(shared(connection, shard, segment, header),
                        wanted.and(idRule(segment, header, filter, 0, false)), items))) {
                    return;
                }
            }
            if (stored.size() < Archive.SEGMENT_PAGE) {
                return;
            }
        }
    }

    private void read(@NotNull Connection connection, @NotNull Shard shard, @NotNull EventFilter filter, long cursor,
            boolean newestFirst, @Nullable BestIds best, @NotNull LongPredicate wanted, @NotNull FoundRows found)
            throws SQLException {
        PayloadRule items = filter.filtersPayloads() ? filter.payloadRule() : null;
        ReadPlan plan = segmentIndex.readPlan(connection, shard, filter);
        SegmentPages pages = SegmentPages.of(segmentRepository, connection, shard.database().sql(), filter, plan,
                cursor, newestFirst);
        while (!found.tooMany()) {
            // A read whose segments all turn out to hold nothing never reaches the check of a segment.
            Interruption.check();
            List<SegmentRow> page = pages.next();
            if (page.isEmpty()) {
                return;
            }
            for (SegmentRow segment : page) {
                if (found.tooMany()
                        || best != null && best.full() && cannotImprove(segment, best.worst(), newestFirst)) {
                    return;
                }
                SegmentHeader header = header(shard, segment);
                SegmentMatch match = match(connection, shard, segment, header, filter,
                        units(header, filter, plan.units(segment.id())));
                if (match.count() == 0) {
                    continue;
                }
                SharedColumns shared = shared(connection, shard, segment, header);
                LongPredicate idRule = idRule(segment, header, filter, cursor, newestFirst);
                if (best == null) {
                    found.addAll(match.rows(shared, wanted.and(idRule), items));
                } else {
                    best.expect(segment.firstId(), segment.lastId());
                    found.addAll(match.rows(shared, idRule, items, best));
                }
            }
        }
    }

    /**
     * Counts matching events, newest segments first, in at most {@code maxSegments} segments, whether their
     * bodies are read or their headers are enough (see {@link Archive#count}).
     *
     * @param connection  a connection
     * @param shard       the shard
     * @param filter      the filter
     * @param maxSegments the most segments to count
     * @param newest      the newest segment there may be
     * @return the count, exact when every candidate was counted; empty when it would count a newer segment
     * @throws SQLException when reading fails
     */
    public @NotNull Optional<EventCount> count(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter, int maxSegments, long newest) throws SQLException {
        long count = 0;
        int read = 0;
        PayloadRule items = filter.payloadRule();
        ReadPlan plan = segmentIndex.readPlan(connection, shard, filter);
        SegmentPages pages = SegmentPages.of(segmentRepository, connection, shard.database().sql(), filter, plan,
                0, true);
        while (true) {
            Interruption.check();
            List<SegmentRow> page = pages.next();
            if (page.isEmpty()) {
                return Optional.of(EventCount.of(count));
            }
            for (SegmentRow segment : page) {
                SegmentHeader header = header(shard, segment);
                int[] units = units(header, filter, plan.units(segment.id()));
                if (units.length == 0) {
                    continue;
                }
                if (read >= maxSegments) {
                    return Optional.of(EventCount.atLeast(count));
                }
                // On any page: candidates come by their events, and late events are packed behind newer ones.
                if (segment.id() > newest) {
                    return Optional.empty();
                }
                read++;
                count += count(connection, shard, segment, header, filter, items, units);
            }
        }
    }

    /**
     * How many events of a segment match a filter: column matches counted directly when the
     * segment's ids all pass the id rules, else with ids computed for the matches (never rows). An item
     * search reads the payloads of the matches.
     *
     * @param connection a connection
     * @param shard      the shard
     * @param segment    the segment, as listed
     * @param filter     the filter
     * @param items      the filter's item rule
     * @param unitMask   the units a read plan leaves, {@link TextRow#EVERY_UNIT} for all
     * @return the count
     * @throws SQLException when reading fails
     */
    public long count(@NotNull Connection connection, @NotNull Shard shard, @NotNull SegmentRow segment,
            @NotNull EventFilter filter, @NotNull PayloadRule items, long unitMask) throws SQLException {
        SegmentHeader header = header(shard, segment);
        return count(connection, shard, segment, header, filter, items, units(header, filter, unitMask));
    }

    private long count(@NotNull Connection connection, @NotNull Shard shard, @NotNull SegmentRow segment,
            @NotNull SegmentHeader header, @NotNull EventFilter filter, @NotNull PayloadRule items,
            int @NotNull [] units) throws SQLException {
        Interruption.check();
        boolean everyId = idsAllPass(segment, header, filter, 0, false);
        if (everyId && ColumnRules.keepsEveryRow(header, filter)) {
            return Segments.count(header, filter, units, segment.rolledBack());
        }
        SegmentMatch match = match(connection, shard, segment, header, filter, units);
        if (match.count() == 0) {
            return 0;
        }
        if (everyId) {
            return filter.filtersPayloads() ? match.count(items) : match.count();
        }
        SharedColumns shared = shared(connection, shard, segment, header);
        LongPredicate idRule = idRule(segment, header, filter, 0, false);
        return filter.filtersPayloads() ? match.count(shared, idRule, items) : match.count(shared, idRule);
    }

    /**
     * The first step of a read: the rows of a segment whose columns pass the filter's column rules.
     * Fetches only the units the header selects (and the palette frame, when the filter needs it and
     * it is not cached), in one statement; computes no ids and builds no rows. Throws once the thread is
     * interrupted, so a cancelled read stops at the next segment.
     */
    private @NotNull SegmentMatch match(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull SegmentRow segment, @NotNull SegmentHeader header, @NotNull EventFilter filter,
            int @NotNull [] units) throws SQLException {
        Interruption.check();
        if (units.length == 0) {
            return Segments.match(header, filter, Optional.empty(), units, List.of(), segment.rolledBack());
        }
        Database database = shard.database();
        boolean needsPalettes = ColumnRules.needsPalettes(filter);
        Optional<Palettes> palettes = needsPalettes ? cache.palettes(database, segment.id()) : Optional.empty();
        boolean fetchPalettes = needsPalettes && palettes.isEmpty();
        List<ByteRange> ranges = new ArrayList<>(units.length + 1);
        for (int unit : units) {
            ranges.add(header.unit(unit));
        }
        if (fetchPalettes) {
            ranges.add(header.palettes());
        }
        List<byte[]> bytes = segmentRepository.readRanges(connection, database.sql(), segment.id(), ranges);
        if (fetchPalettes) {
            Palettes decoded = Segments.palettes(header, bytes.getLast());
            cache.keep(database, segment.id(), decoded);
            palettes = Optional.of(decoded);
            bytes = bytes.subList(0, units.length);
        }
        return Segments.match(header, filter, palettes, units, bytes, segment.rolledBack());
    }

    /**
     * Some units of a segment decoded as rows, with the segment's flags as listed.
     *
     * @param connection a connection
     * @param shard      the shard
     * @param segment    the segment, as listed
     * @param header     its header
     * @param units      the units to decode
     * @return the rows in stored order
     * @throws SQLException when reading fails
     */
    public @NotNull List<EventRow> decode(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull SegmentRow segment, @NotNull SegmentHeader header, int @NotNull [] units) throws SQLException {
        Database database = shard.database();
        Optional<SharedColumns> cached = cache.shared(database, segment.id());
        List<ByteRange> ranges = new ArrayList<>(units.length + 1);
        if (cached.isEmpty()) {
            ranges.add(header.shared());
        }
        for (int unit : units) {
            ranges.add(header.unit(unit));
        }
        List<byte[]> bytes = segmentRepository.readRanges(connection, database.sql(), segment.id(), ranges);
        SharedColumns shared;
        List<byte[]> frames;
        if (cached.isPresent()) {
            shared = cached.get();
            frames = bytes;
        } else {
            shared = Segments.shared(header, bytes.getFirst());
            cache.keep(database, segment.id(), shared);
            frames = bytes.subList(1, bytes.size());
        }
        return Segments.decodeUnits(header, shared, units, frames, segment.rolledBack());
    }

    /**
     * A segment's shared frames (ids and palettes), from the cache or read and kept.
     *
     * @param connection a connection
     * @param shard      the shard
     * @param segment    the segment, as listed
     * @param header     its header
     * @return the shared columns
     * @throws SQLException when reading fails
     */
    public @NotNull SharedColumns shared(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull SegmentRow segment, @NotNull SegmentHeader header) throws SQLException {
        Database database = shard.database();
        Optional<SharedColumns> cached = cache.shared(database, segment.id());
        if (cached.isPresent()) {
            return cached.get();
        }
        byte[] bytes = segmentRepository.readRanges(connection, database.sql(), segment.id(),
                List.of(header.shared())).getFirst();
        SharedColumns shared = Segments.shared(header, bytes);
        cache.keep(database, segment.id(), shared);
        return shared;
    }

    /**
     * A segment's parsed header, from the cache or parsed from the listed bytes.
     *
     * @param shard   the shard
     * @param segment the segment, as listed
     * @return the header
     */
    public @NotNull SegmentHeader header(@NotNull Shard shard, @NotNull SegmentRow segment) {
        return cache.header(shard.database(), segment.id(), segment.header());
    }

    /** The id rules for a segment's rows: none when every id of the segment passes them. */
    private static @NotNull LongPredicate idRule(@NotNull SegmentRow segment, @NotNull SegmentHeader header,
            @NotNull EventFilter filter, long cursor, boolean newestFirst) {
        if (idsAllPass(segment, header, filter, cursor, newestFirst)) {
            return id -> true;
        }
        return id -> filter.matchesId(id) && beyond(id, cursor, newestFirst);
    }

    /** The units the header selects for a filter, less those a plan's unit mask rules out. */
    private static int @NotNull [] units(@NotNull SegmentHeader header, @NotNull EventFilter filter, long unitMask) {
        int[] units = header.units(filter);
        if (unitMask == TextRow.EVERY_UNIT) {
            return units;
        }
        int size = 0;
        for (int unit : units) {
            if (TextGrams.names(unitMask, unit)) {
                units[size++] = unit;
            }
        }
        return size == units.length ? units : Arrays.copyOf(units, size);
    }

    private static boolean cannotImprove(@NotNull SegmentRow segment, long worstKept, boolean newestFirst) {
        return newestFirst ? segment.lastId() < worstKept : segment.firstId() > worstKept;
    }

    /**
     * Whether every id of a segment passes the id rules: its id range inside the filter's, entirely
     * beyond the cursor, and its only node a listed one (or no nodes listed).
     */
    private static boolean idsAllPass(@NotNull SegmentRow segment, @NotNull SegmentHeader header,
            @NotNull EventFilter filter, long cursor, boolean newestFirst) {
        boolean inRange = segment.firstId() >= filter.minId() && segment.lastId() <= filter.maxId();
        boolean pastCursor = cursor == 0 || (newestFirst ? segment.lastId() < cursor : segment.firstId() > cursor);
        int[] nodes = header.nodeIds();
        boolean nodesPass = filter.nodes().isEmpty() || nodes.length == 1 && filter.nodes().contains(nodes[0]);
        return inRange && pastCursor && nodesPass;
    }

    private static boolean beyond(long id, long cursor, boolean newestFirst) {
        return cursor == 0 || (newestFirst ? id < cursor : id > cursor);
    }
}
