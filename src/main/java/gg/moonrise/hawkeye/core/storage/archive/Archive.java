package gg.moonrise.hawkeye.core.storage.archive;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRange;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.event.ArchiveRows;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.event.ItemRule;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.storage.index.SegmentContent;
import gg.moonrise.hawkeye.core.storage.index.ReadPlan;
import gg.moonrise.hawkeye.core.storage.index.SegmentIndex;
import gg.moonrise.hawkeye.core.storage.index.SegmentTexts;
import gg.moonrise.hawkeye.core.storage.index.TextGrams;
import gg.moonrise.hawkeye.core.storage.index.TextRow;
import gg.moonrise.hawkeye.core.storage.index.place.IdRuns;
import gg.moonrise.hawkeye.core.storage.index.place.SegmentPlaces;
import gg.moonrise.hawkeye.core.storage.segment.BestIds;
import gg.moonrise.hawkeye.core.storage.segment.ByteRange;
import gg.moonrise.hawkeye.core.storage.segment.ColumnRules;
import gg.moonrise.hawkeye.core.storage.segment.PackedSegment;
import gg.moonrise.hawkeye.core.storage.segment.Palettes;
import gg.moonrise.hawkeye.core.storage.segment.SegmentHeader;
import gg.moonrise.hawkeye.core.storage.segment.SegmentMatch;
import gg.moonrise.hawkeye.core.storage.segment.Segments;
import gg.moonrise.hawkeye.core.storage.segment.SharedColumns;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.query.EventCount;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.server.WorldKey;
import gg.moonrise.hawkeye.entity.storage.SegmentTotals;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The cold tier (docs/architecture.md, "Archive"). Settled events move from the indexed {@code event}
 * table into immutable segments of archive format 2 ({@link Segments}), up to
 * {@code archive.segment-events} at a time; reads merge both tiers, so lookups, rollbacks and purges
 * behave the same whichever tier holds an event. A read parses each candidate's header, skips segments
 * and units that cannot match, fetches the selected units by byte range and matches the filter's
 * column rules on their columns ({@link Segments#match}); only when a row matched does it get the
 * segment's ids (cache or shared frames) and apply the id rules, and it builds rows for the survivors
 * only. Both steps use the SQL's predicate ({@link EventFilter#matchesColumns},
 * {@link EventFilter#matchesId}). Rolled-back flags
 * live beside the segments ({@code segment_flag}); a purge deletes or rewrites whole segments. The
 * {@link SegmentIndex} is changed in every transaction that writes or rewrites a segment, and a read it
 * narrows asks only the segments it names. A new segment is encoded before its transaction begins
 * ({@link #prepare}) and stored inside it ({@link #store}), so the write lock is held only for the write.
 * Every method but {@link #compact}, {@link #prepareCompaction}, {@link #commitCompaction},
 * {@link #prepare}, {@link #totals} and {@link #catchUpIndex} runs on the caller's connection and
 * transaction.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class Archive {

    /** Segments read per candidate query. */
    public static final int SEGMENT_PAGE = 32;

    /** A segment budget for {@link #count(Connection, Shard, EventFilter, int)} that counts every candidate. */
    public static final int ALL_SEGMENTS = Integer.MAX_VALUE;

    /** Id ranges read by the first statement of a walk of the covering index; each later one reads four times as many. */
    public static final int FIRST_WALK = 64;

    /** The most id ranges one statement of a walk reads. */
    public static final int MAX_WALK = 4_096;

    /** Compresses frames on the calling thread: no burst of cores on a game server. */
    public static final Executor CALLING_THREAD = Runnable::run;

    /** Times a purge reads a segment again because a rollback changed its flags before its rewrite was stored. */
    private static final int REWRITE_ATTEMPTS = 3;

    /**
     * How many times one {@link #compact} call reads and encodes again after the hot rows it read changed
     * before it could store them (a rollback flag, a purge); then it packs nothing and the next run tries.
     */
    public static final int COMPACT_ATTEMPTS = 3;

    /**
     * The most payload bytes one pass packs (48 MiB): a unit's payload frame holds the {@code data} of up to
     * 16,384 rows and may not exceed {@code Compression.MAX_RAW_BYTES} (64 MiB).
     */
    public static final long PAYLOAD_BUDGET = 48L * 1024 * 1024;

    /** The most rows one {@link #prepareCompaction} call leaves behind as unencodable before it gives up. */
    public static final int MAX_SKIPS_PER_PASS = 16;

    private final @NotNull EventRepository eventRepository;
    private final @NotNull SegmentRepository segmentRepository;
    private final @NotNull SegmentCache cache;
    private final @NotNull SegmentIndex segmentIndex;
    /** Per shard: the id of the newest hot row left behind as unencodable; passes read after it. */
    private final Map<String, Long> skipFloors = new ConcurrentHashMap<>();
    private volatile long payloadBudget = PAYLOAD_BUDGET;

    /**
     * One packing pass: takes the {@code segment-events} oldest hot events that are older than
     * {@code settle-seconds} and packs them as one segment, when there are that many (or their payloads
     * reach {@link #PAYLOAD_BUDGET}) or when the oldest is older than {@code after-hours}. A batch that does
     * not encode is packed as its longest encodable prefix (halving); a single row that cannot be encoded is
     * left in the hot table and later passes of this process read after it ({@link PrefixEncoding}). Run passes until one returns 0. The rows are read and encoded
     * without a lock ({@link #prepareCompaction}); one short transaction then checks that they are
     * unchanged, stores the segment and deletes them ({@link #commitCompaction}). When they changed
     * meanwhile the pass reads again, up to {@link #COMPACT_ATTEMPTS} times.
     *
     * @param shard     the shard
     * @param settings  the archive settings
     * @param nowMillis the current time in Unix milliseconds
     * @return the number of events packed; 0 when there is nothing to do, or the rows kept changing
     * @throws SQLException when reading or writing fails (the transaction is rolled back)
     */
    public int compact(@NotNull Shard shard, @NotNull ArchiveSettings settings, long nowMillis) throws SQLException {
        Database database = shard.database();
        Sql sql = database.sql();
        int limit = settings.segmentEvents();
        long belowId = belowId(settings, nowMillis);
        long oldBound = oldBound(settings, nowMillis);
        long floor = skipFloor(shard);
        boolean due = database.read(connection -> {
            long oldest = eventRepository.oldestIdAfter(connection, sql, floor);
            if (oldest == 0 || oldest >= belowId) {
                return false;
            }
            return oldest < oldBound || eventRepository.hasAtLeast(connection, sql, floor, belowId, limit)
                    || eventRepository.payloadAtLeast(connection, sql, floor, belowId, limit, payloadBudget);
        });
        if (!due) {
            return 0;
        }
        for (int attempt = 0; attempt < COMPACT_ATTEMPTS; attempt++) {
            Optional<PreparedSegment> prepared = prepareCompaction(shard, settings, nowMillis);
            if (prepared.isEmpty()) {
                return 0;
            }
            if (commitCompaction(shard, prepared.get())) {
                return prepared.get().rows().size();
            }
        }
        log.debug("Archiving on shard {} stopped: the hot rows changed under {} passes in a row; the next run "
                + "tries again", shard.name(), COMPACT_ATTEMPTS);
        return 0;
    }

    /**
     * The first step of a packing pass: reads the candidate rows in auto-commit mode, without a lock, and
     * encodes them with no connection borrowed.
     *
     * @param shard     the shard
     * @param settings  the archive settings
     * @param nowMillis the current time in Unix milliseconds
     * @return the encoded segment; empty when there are too few settled rows and the oldest is not old
     *         enough
     * @throws SQLException when reading fails
     */
    public @NotNull Optional<PreparedSegment> prepareCompaction(@NotNull Shard shard, @NotNull ArchiveSettings settings,
            long nowMillis) throws SQLException {
        Database database = shard.database();
        int limit = settings.segmentEvents();
        long belowId = belowId(settings, nowMillis);
        for (int skips = 0; skips < MAX_SKIPS_PER_PASS; skips++) {
            long floor = skipFloor(shard);
            ArchiveRows read = database.read(connection -> eventRepository.oldestForArchive(connection,
                    database.sql(), floor, belowId, limit, payloadBudget));
            List<EventRow> rows = read.rows();
            if (rows.isEmpty() || !read.capped() && rows.size() < limit
                    && rows.getFirst().id() >= oldBound(settings, nowMillis)) {
                return Optional.empty();
            }
            switch (PrefixEncoding.encode(rows, prefix -> prepare(shard, prefix, CALLING_THREAD))) {
                case PrefixEncoding.Result.Encoded encoded -> {
                    return Optional.of(encoded.segment());
                }
                case PrefixEncoding.Result.Poisoned poisoned -> {
                    skipFloors.merge(shard.name(), poisoned.row().id(), Math::max);
                    log.warn("Event {} on shard {} cannot be archived and stays in the hot table; archiving goes on "
                            + "after it: {}", poisoned.row().id(), shard.name(), poisoned.reason());
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Replaces the payload budget of a pass, for tests.
     *
     * @param bytes the most payload bytes per pass
     */
    void tune(long bytes) {
        this.payloadBudget = bytes;
    }

    /**
     * The oldest event still waiting in the hot table (an index seek on the primary key).
     *
     * @param shard the shard
     * @return its id, 0 when the hot table is empty
     * @throws SQLException when the query fails
     */
    public long oldestWaitingId(@NotNull Shard shard) throws SQLException {
        return shard.database().read(connection -> eventRepository.oldestId(connection, shard.database().sql()));
    }

    private long skipFloor(@NotNull Shard shard) {
        return skipFloors.getOrDefault(shard.name(), 0L);
    }

    /**
     * The second step of a packing pass, in one short transaction: locks the hot rows in the prepared id
     * range and checks every prepared row is still there with the same flags, then stores the segment and
     * deletes the rows. A row written into the range after the read is not in the segment and stays hot.
     *
     * @param shard    the shard
     * @param prepared what {@link #prepareCompaction} returned
     * @return {@code true} when stored; {@code false} when a row was deleted or its flags changed since it
     *         was read (nothing is written)
     * @throws SQLException when reading or writing fails (the transaction is rolled back)
     */
    public boolean commitCompaction(@NotNull Shard shard, @NotNull PreparedSegment prepared) throws SQLException {
        Sql sql = shard.database().sql();
        List<Long> ids = prepared.rows().stream().map(EventRow::id).toList();
        return shard.database().transaction(connection -> {
            if (!eventRepository.lockUnchanged(connection, sql, prepared.rows())) {
                return false;
            }
            store(connection, shard, prepared);
            int deleted = eventRepository.deleteIds(connection, sql, ids);
            if (deleted != ids.size()) {
                throw new SQLException("archiving deleted " + deleted + " of " + ids.size() + " locked hot rows");
            }
            return true;
        });
    }

    /**
     * Encodes rows as one segment, before the transaction that stores it: reads the world order on a short
     * connection of its own and compresses with none borrowed. The rows' rolled-back flags go to the
     * segment's flag row.
     *
     * @param shard    the shard
     * @param rows     the rows, in any order, with distinct ids
     * @param executor where the segment's frames are compressed
     * @return the encoded segment, ready for {@link #store}
     * @throws SQLException when a world is unknown or reading fails
     * @throws IllegalArgumentException when the rows are empty or an id repeats
     */
    public @NotNull PreparedSegment prepare(@NotNull Shard shard, @NotNull List<EventRow> rows,
            @NotNull Executor executor) throws SQLException {
        List<Integer> order = shard.database().read(connection -> worldOrder(connection, shard, rows));
        PackedSegment packed = Segments.encode(rows, order, executor);
        return new PreparedSegment(rows, packed, TextGrams.of(rows, packed.rowUnits()));
    }

    /**
     * Stores an encoded segment and adds it to the segment index, without touching the hot table
     * (packing, bulk imports).
     *
     * @param connection a connection inside a transaction
     * @param shard      the shard
     * @param prepared   the segment {@link #prepare} encoded
     * @return the new segment's id
     * @throws SQLException when writing fails
     */
    public long store(@NotNull Connection connection, @NotNull Shard shard, @NotNull PreparedSegment prepared)
            throws SQLException {
        long id = segmentRepository.insert(connection, shard.database().sql(), prepared.segment());
        segmentIndex.added(connection, shard, content(id, prepared.rows(), prepared.texts()));
        return id;
    }

    /**
     * Indexes some of the segments written before the segment index existed (or after it was emptied),
     * newest first, in transactions of {@link SegmentIndex#CATCH_UP_BATCH}.
     *
     * @param shard       the shard
     * @param maxSegments the most segments to index
     * @return how many were indexed and whether more are missing
     * @throws SQLException when reading or writing fails
     */
    public @NotNull SegmentIndex.CatchUp catchUpIndex(@NotNull Shard shard, int maxSegments) throws SQLException {
        return segmentIndex.catchUp(shard, maxSegments);
    }

    /**
     * Archived events matching a filter, in reading order beyond a cursor. Reads segments in order and
     * stops once no further segment can hold one of the {@code limit} best events, counting the hot
     * events already found; within a segment it builds only the rows that can still be among them
     * ({@link SegmentMatch#rows(SharedColumns, LongPredicate, ItemRule, BestIds)}).
     *
     * @param connection  a connection
     * @param shard       the shard
     * @param filter      the filter
     * @param cursor      the exclusive keyset bound, 0 for none
     * @param limit       the most events wanted in total
     * @param newestFirst the order
     * @param hot         the hot-tier events already found for the same page
     * @return the archived events that can be among the {@code limit} best together with the hot ones (possibly
     *         more than needed; the caller merges and trims)
     * @throws SQLException when reading fails
     */
    public @NotNull List<EventRow> find(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter, long cursor, int limit, boolean newestFirst, @NotNull List<EventRow> hot)
            throws SQLException {
        if (limit <= 0) {
            return List.of();
        }
        BestIds best = new BestIds(limit, newestFirst);
        hot.forEach(row -> best.offer(row.id()));
        return read(connection, shard, filter, cursor, newestFirst, best);
    }

    /**
     * Every archived event matching a filter, each candidate segment read once (oldest segments first; the
     * caller orders the rows): what a rollback plans from, where a page loop would read the same segments again
     * for every page.
     *
     * @param connection a connection
     * @param shard      the shard
     * @param filter     the filter
     * @return the archived events, in no particular order
     * @throws SQLException when reading fails
     */
    public @NotNull List<EventRow> findAll(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter) throws SQLException {
        return read(connection, shard, filter, 0, false, null);
    }

    /** Reads candidate segments in order: all of them, or with {@code best} until none can improve the page. */
    private @NotNull List<EventRow> read(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter, long cursor, boolean newestFirst, @Nullable BestIds best) throws SQLException {
        List<EventRow> found = new ArrayList<>();
        ItemRule items = filter.filtersItems() ? filter.itemRule() : null;
        ReadPlan plan = segmentIndex.readPlan(connection, shard, filter);
        SegmentPages pages = pages(connection, shard, filter, plan, cursor, newestFirst);
        while (true) {
            List<SegmentRow> page = pages.next();
            if (page.isEmpty()) {
                return found;
            }
            for (SegmentRow segment : page) {
                if (best != null && best.full() && cannotImprove(segment, best.worst(), newestFirst)) {
                    return found;
                }
                SegmentHeader header = header(shard, segment);
                SegmentMatch match = match(connection, shard, segment, header, filter,
                        units(header, filter, plan.units(segment.id())));
                if (match.count() == 0) {
                    continue;
                }
                SharedColumns shared = shared(connection, shard, segment, header);
                LongPredicate idRule = idRule(segment, header, filter, cursor, newestFirst);
                found.addAll(best == null ? match.rows(shared, idRule, items) : match.rows(shared, idRule, items, best));
            }
        }
    }

    /**
     * Counts archived events matching a filter, every candidate segment.
     *
     * @param connection a connection
     * @param shard      the shard
     * @param filter     the filter
     * @return the count
     * @throws SQLException when reading fails
     */
    public long count(@NotNull Connection connection, @NotNull Shard shard, @NotNull EventFilter filter)
            throws SQLException {
        return count(connection, shard, filter, ALL_SEGMENTS).total();
    }

    /**
     * Counts archived events matching a filter, newest segments first, reading the bodies of at most
     * {@code maxSegments} segments. A candidate whose header selects no unit costs no body read and
     * does not use the budget; once the budget is spent and another candidate would need its body, the
     * count stops and is a lower bound.
     *
     * @param connection  a connection
     * @param shard       the shard
     * @param filter      the filter
     * @param maxSegments the most segment bodies to read; {@link #ALL_SEGMENTS} for an exact count
     * @return the count, exact when every candidate was counted
     * @throws SQLException when reading fails
     */
    public @NotNull EventCount count(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter, int maxSegments) throws SQLException {
        long count = 0;
        int read = 0;
        ItemRule items = filter.itemRule();
        ReadPlan plan = segmentIndex.readPlan(connection, shard, filter);
        SegmentPages pages = pages(connection, shard, filter, plan, 0, true);
        while (true) {
            List<SegmentRow> page = pages.next();
            if (page.isEmpty()) {
                return EventCount.of(count);
            }
            for (SegmentRow segment : page) {
                SegmentHeader header = header(shard, segment);
                int[] units = units(header, filter, plan.units(segment.id()));
                if (units.length == 0) {
                    continue;
                }
                if (read >= maxSegments) {
                    return EventCount.atLeast(count);
                }
                read++;
                count += count(connection, shard, segment, header, filter, items, units);
            }
        }
    }

    /**
     * Sets or clears the rolled-back flag of archived events. Only the segments' flag rows change; a
     * segment body is never rewritten for a flag.
     *
     * @param connection a connection inside a transaction
     * @param shard      the shard
     * @param ids        event ids (ids in the hot tier are ignored)
     * @param rolledBack the new value
     * @return the number of archived events whose flag changed
     * @throws SQLException when reading or writing fails
     */
    public int setRolledBack(@NotNull Connection connection, @NotNull Shard shard, @NotNull Collection<Long> ids,
            boolean rolledBack) throws SQLException {
        if (ids.isEmpty()) {
            return 0;
        }
        Sql sql = shard.database().sql();
        Set<Long> wanted = new HashSet<>(ids);
        long[] sorted = wanted.stream().mapToLong(Long::longValue).sorted().toArray();
        EventFilter range = EventFilter.everything(sorted[0], sorted[sorted.length - 1]);
        int changed = 0;
        SegmentRow after = null;
        while (true) {
            List<SegmentRow> page = segmentRepository.candidates(connection, sql, range, 0, after, SEGMENT_PAGE, false);
            for (SegmentRow segment : page) {
                after = segment;
                if (!anyWithin(sorted, segment.firstId(), segment.lastId())) {
                    continue;
                }
                Optional<int[]> stored = segmentRepository.flagsForUpdate(connection, sql, segment.id());
                if (stored.isEmpty()) {
                    continue;
                }
                long[] rowIds = shared(connection, shard, segment, header(shard, segment)).ids();
                BitSet flags = new BitSet(rowIds.length);
                Arrays.stream(stored.get()).forEach(flags::set);
                int here = 0;
                for (int ordinal = 0; ordinal < rowIds.length; ordinal++) {
                    if (flags.get(ordinal) != rolledBack && wanted.contains(rowIds[ordinal])) {
                        flags.set(ordinal, rolledBack);
                        here++;
                    }
                }
                if (here > 0) {
                    segmentRepository.writeFlags(connection, sql, segment.id(), flags.stream().toArray());
                    changed += here;
                }
            }
            if (page.size() < SEGMENT_PAGE) {
                return changed;
            }
        }
    }

    /**
     * Deletes archived events older than an id. A segment entirely older is deleted; a segment that
     * straddles the bound, or holds purged worlds next to others, is rewritten without the purged rows
     * (its flags kept) and the old one deleted. Like {@link #replace}, a rewrite reads and encodes without a
     * lock and swaps in a short transaction of its own (read again when a rollback changed its flags
     * meanwhile); the whole segments are deleted and the index trimmed in one short transaction at the end.
     *
     * @param shard    the shard
     * @param belowId  the exclusive id bound
     * @param worlds   world ids to purge, or empty for every world
     * @param segments the most segments to delete or rewrite in this call
     * @return the number of archived events deleted; 0 when nothing older is left
     * @throws SQLException when reading or writing fails
     */
    public int purge(@NotNull Shard shard, long belowId, @NotNull Collection<Integer> worlds, int segments)
            throws SQLException {
        Database database = shard.database();
        Sql sql = database.sql();
        Set<Integer> purgedWorlds = Set.copyOf(worlds);
        EventFilter purged = new EventFilter(0, belowId - 1, purgedWorlds, List.of(), EventFilter.Bounds.NONE,
                Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY);
        Predicate<EventRow> drop = row -> row.id() < belowId
                && (purgedWorlds.isEmpty() || purgedWorlds.contains(row.world()));
        int deleted = 0;
        int touched = 0;
        List<Long> whole = new ArrayList<>();
        SegmentRow after = null;
        while (touched < segments) {
            SegmentRow from = after;
            List<SegmentRow> page = database.read(connection -> segmentRepository.olderThan(connection, sql, belowId,
                    from, SEGMENT_PAGE));
            for (SegmentRow segment : page) {
                if (touched >= segments) {
                    break;
                }
                after = segment;
                SegmentHeader header = header(shard, segment);
                if (!header.mayMatch(purged)) {
                    continue;
                }
                boolean onlyPurgedWorlds = purgedWorlds.isEmpty()
                        || Arrays.stream(header.worldIds()).allMatch(purgedWorlds::contains);
                if (segment.lastId() < belowId && onlyPurgedWorlds) {
                    whole.add(segment.id());
                    deleted += segment.events();
                    touched++;
                    continue;
                }
                if (!purgedWorlds.isEmpty() && database.read(connection -> count(connection, shard, segment, purged,
                        purged.itemRule(), TextRow.EVERY_UNIT)) == 0) {
                    continue;
                }
                int removed = rewrite(shard, segment.id(), header, drop);
                if (removed > 0) {
                    deleted += removed;
                    touched++;
                }
            }
            if (page.size() < SEGMENT_PAGE) {
                break;
            }
        }
        if (deleted > 0) {
            database.transaction(connection -> {
                segmentRepository.delete(connection, sql, whole);
                return segmentIndex.trim(connection, shard);
            });
            whole.forEach(id -> cache.forget(database, id));
        }
        return deleted;
    }

    /**
     * How much the archive holds.
     *
     * @param shard the shard
     * @return events, segments and stored bytes
     * @throws SQLException when reading fails
     */
    public @NotNull SegmentTotals totals(@NotNull Shard shard) throws SQLException {
        return shard.database().read(connection -> segmentRepository.totals(connection, shard.database().sql()));
    }

    /**
     * The largest id the archive holds.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @return the id, or 0 when the archive is empty
     * @throws SQLException when reading fails
     */
    public long newestId(@NotNull Connection connection, @NotNull Sql sql) throws SQLException {
        return segmentRepository.newestId(connection, sql);
    }

    /**
     * Rewrites a segment without some rows: decodes everything with its current flags, encodes what is kept
     * as a new segment (flags included) and swaps it in through {@link #replace}, reading it again (up to
     * {@link #REWRITE_ATTEMPTS} times) when a rollback changed its flags before the swap.
     *
     * @return the number of rows dropped (0 leaves the segment as it is, or it is gone)
     */
    private int rewrite(@NotNull Shard shard, long segmentId, @NotNull SegmentHeader header,
            @NotNull Predicate<EventRow> drop) throws SQLException {
        Database database = shard.database();
        int[] units = IntStream.range(0, header.unitCount()).toArray();
        for (int attempt = 0; attempt < REWRITE_ATTEMPTS; attempt++) {
            Optional<SegmentRow> segment = database.read(connection -> segmentRepository.rows(connection,
                    database.sql(), List.of(segmentId)).stream().findFirst());
            if (segment.isEmpty()) {
                return 0;
            }
            List<EventRow> rows = database.read(connection -> decode(connection, shard, segment.get(), header, units));
            List<EventRow> kept = rows.stream().filter(drop.negate()).toList();
            int removed = rows.size() - kept.size();
            if (removed == 0) {
                return 0;
            }
            if (replace(shard, segment.get(), kept)) {
                return removed;
            }
        }
        return 0;
    }

    /**
     * Every row of a segment, with its flags as listed, when its header says a row may match a filter. Reads
     * without a lock.
     *
     * @param shard    the shard
     * @param segment  the segment, as listed
     * @param mayMatch the rows of interest
     * @return the rows in stored order, or empty when no row can match
     * @throws SQLException when reading fails (the segment may have been deleted meanwhile)
     */
    public @NotNull Optional<List<EventRow>> rows(@NotNull Shard shard, @NotNull SegmentRow segment,
            @NotNull EventFilter mayMatch) throws SQLException {
        SegmentHeader header = header(shard, segment);
        if (!header.mayMatch(mayMatch)) {
            return Optional.empty();
        }
        int[] units = IntStream.range(0, header.unitCount()).toArray();
        return Optional.of(shard.database().read(connection -> decode(connection, shard, segment, header, units)));
    }

    /**
     * Replaces a segment by one holding the given rows (the same events with changed payloads, from
     * {@link #rows}). Encodes before the transaction; inside it, gives up when the segment is gone or a
     * rollback changed its flags since it was listed, so the caller reads it again later. The new segment
     * gets a new id; the segment index moves to it.
     *
     * @param shard   the shard
     * @param segment the segment, as listed
     * @param rows    its rows, changed (empty deletes it)
     * @return whether the segment was replaced
     * @throws SQLException when writing fails
     */
    public boolean replace(@NotNull Shard shard, @NotNull SegmentRow segment, @NotNull List<EventRow> rows)
            throws SQLException {
        SegmentHeader header = header(shard, segment);
        PackedSegment packed = rows.isEmpty() ? null : Segments.encode(rows, worldOrder(header), CALLING_THREAD);
        SegmentTexts texts = packed == null ? SegmentTexts.NONE : TextGrams.of(rows, packed.rowUnits());
        Sql sql = shard.database().sql();
        return shard.database().transaction(connection -> {
            Optional<int[]> flags = segmentRepository.flagsForUpdate(connection, sql, segment.id());
            if (flags.isEmpty() || !Arrays.equals(flags.get(), segment.rolledBack())) {
                return false;
            }
            swap(connection, shard, segment, header, packed, rows, texts);
            return true;
        });
    }

    /** Stores a segment's replacement (or none, {@code null}), deletes it and moves the segment index along. */
    private void swap(@NotNull Connection connection, @NotNull Shard shard, @NotNull SegmentRow segment,
            @NotNull SegmentHeader header, @Nullable PackedSegment replacement, @NotNull List<EventRow> rows,
            @NotNull SegmentTexts texts) throws SQLException {
        Sql sql = shard.database().sql();
        Optional<SegmentContent> content = Optional.empty();
        if (replacement != null) {
            long id = segmentRepository.insert(connection, sql, replacement);
            content = Optional.of(content(id, rows, texts));
        }
        segmentRepository.delete(connection, sql, List.of(segment.id()));
        cache.forget(shard.database(), segment.id());
        segmentIndex.replaced(connection, shard, new RemovedSegment(segment.id(), header), content);
    }

    private static @NotNull List<Integer> worldOrder(@NotNull SegmentHeader header) {
        return Arrays.stream(header.worldIds()).boxed().toList();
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
        if (Thread.currentThread().isInterrupted()) {
            // A lookup past its timeout is cancelled by interrupting its thread: stop before the next segment.
            throw new SQLException("cancelled: the reading thread was interrupted", "70100");
        }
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
     * How many events of a segment match a filter: column matches counted directly when the
     * segment's ids all pass the id rules, else with ids computed for the matches (never rows). An item
     * search reads the payloads of the matches.
     */
    private long count(@NotNull Connection connection, @NotNull Shard shard, @NotNull SegmentRow segment,
            @NotNull EventFilter filter, @NotNull ItemRule items, long unitMask) throws SQLException {
        SegmentHeader header = header(shard, segment);
        return count(connection, shard, segment, header, filter, items, units(header, filter, unitMask));
    }

    private long count(@NotNull Connection connection, @NotNull Shard shard, @NotNull SegmentRow segment,
            @NotNull SegmentHeader header, @NotNull EventFilter filter, @NotNull ItemRule items, int @NotNull [] units)
            throws SQLException {
        SegmentMatch match = match(connection, shard, segment, header, filter, units);
        if (match.count() == 0) {
            return 0;
        }
        if (idsAllPass(segment, header, filter, 0, false)) {
            return filter.filtersItems() ? match.count(items) : match.count();
        }
        SharedColumns shared = shared(connection, shard, segment, header);
        LongPredicate idRule = idRule(segment, header, filter, 0, false);
        return filter.filtersItems() ? match.count(shared, idRule, items) : match.count(shared, idRule);
    }

    /** The id rules for a segment's rows: none when every id of the segment passes them. */
    private static @NotNull LongPredicate idRule(@NotNull SegmentRow segment, @NotNull SegmentHeader header,
            @NotNull EventFilter filter, long cursor, boolean newestFirst) {
        if (idsAllPass(segment, header, filter, cursor, newestFirst)) {
            return id -> true;
        }
        return id -> filter.matchesId(id) && beyond(id, cursor, newestFirst);
    }

    private @NotNull List<EventRow> decode(@NotNull Connection connection, @NotNull Shard shard,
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

    private @NotNull SharedColumns shared(@NotNull Connection connection, @NotNull Shard shard,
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

    private @NotNull SegmentHeader header(@NotNull Shard shard, @NotNull SegmentRow segment) {
        return cache.header(shard.database(), segment.id(), segment.header());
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

    /** The places, actors and item text trigrams of a new segment's rows, for the segment index. */
    private static @NotNull SegmentContent content(long segment, @NotNull List<EventRow> rows,
            @NotNull SegmentTexts texts) {
        SegmentPlaces.Builder builder = SegmentPlaces.builder(segment);
        rows.forEach(row -> builder.add(row.world(), row.position()));
        int[] actors = rows.stream().mapToInt(EventRow::actor).distinct().sorted().toArray();
        return new SegmentContent(builder.build(), actors, texts);
    }

    /**
     * The candidate segments of a read, page by page in reading order: those the segment index names when
     * it narrows the filter (their id ranges fetched first and ordered, then header and flags page by
     * page), else every segment whose id range overlaps the filter's, keyset-paged.
     */
    private @NotNull SegmentPages pages(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter, @NotNull ReadPlan plan, long cursor, boolean newestFirst) throws SQLException {
        Sql sql = shard.database().sql();
        Optional<IdRuns> planned = plan.segments();
        if (planned.isEmpty()) {
            return new KeysetPages(connection, sql, filter, cursor, newestFirst);
        }
        if (newestFirst && SegmentRepository.scattered(planned.get())) {
            return new WalkedPages(connection, sql, filter, cursor, planned.get());
        }
        Comparator<SegmentRange> order = newestFirst
                ? Comparator.comparingLong(SegmentRange::lastId).thenComparingLong(SegmentRange::id).reversed()
                : Comparator.comparingLong(SegmentRange::firstId).thenComparingLong(SegmentRange::id);
        List<Long> ids = segmentRepository.ranges(connection, sql, planned.get(), filter.minId(), filter.maxId())
                .stream().filter(range -> cursor == 0 || (newestFirst ? range.firstId() < cursor : range.lastId() > cursor))
                .sorted(order).map(SegmentRange::id).toList();
        return new PlannedPages(connection, sql, ids);
    }

    /** Candidate segments, a page at a time; an empty page ends them. */
    private interface SegmentPages {
        @NotNull List<SegmentRow> next() throws SQLException;
    }

    /** Every segment whose id range overlaps the filter's, by the {@code last_id}/{@code first_id} keyset. */
    @RequiredArgsConstructor
    private final class KeysetPages implements SegmentPages {

        private final @NotNull Connection connection;
        private final @NotNull Sql sql;
        private final @NotNull EventFilter filter;
        private final long cursor;
        private final boolean newestFirst;
        private @Nullable SegmentRow after;
        private boolean done;

        @Override
        public @NotNull List<SegmentRow> next() throws SQLException {
            if (done) {
                return List.of();
            }
            List<SegmentRow> page = segmentRepository.candidates(connection, sql, filter, cursor, after, SEGMENT_PAGE,
                    newestFirst);
            done = page.size() < SEGMENT_PAGE;
            if (!page.isEmpty()) {
                after = page.getLast();
            }
            return page;
        }
    }

    /**
     * The segments the segment index named, in reading order: small first pages, so a lookup that stops
     * after a segment or two fetches few headers.
     */
    @RequiredArgsConstructor
    private final class PlannedPages implements SegmentPages {

        private final @NotNull Connection connection;
        private final @NotNull Sql sql;
        private final @NotNull List<Long> ids;
        private int next;
        private int size = 4;

        @Override
        public @NotNull List<SegmentRow> next() throws SQLException {
            while (next < ids.size()) {
                List<Long> page = ids.subList(next, Math.min(ids.size(), next + size));
                next += page.size();
                size = Math.min(SEGMENT_PAGE, size * 2);
                List<SegmentRow> rows = segmentRepository.rows(connection, sql, page);
                if (!rows.isEmpty()) {
                    return rows;
                }
            }
            return List.of();
        }
    }

    /**
     * The segments the segment index named, newest first, when they are many (a busy place, an actor
     * seen all the time): the covering index is walked in reading order a page at a time and the named
     * ones are kept, so a lookup that fills its page from the newest segments never reads the id ranges
     * of the rest. A read of every candidate walks {@link #MAX_WALK} ranges a statement.
     */
    @RequiredArgsConstructor
    private final class WalkedPages implements SegmentPages {

        private final @NotNull Connection connection;
        private final @NotNull Sql sql;
        private final @NotNull EventFilter filter;
        private final long cursor;
        private final @NotNull IdRuns planned;
        private final Deque<Long> pending = new ArrayDeque<>();
        private @Nullable SegmentRange after;
        private boolean walked;
        private int walk = FIRST_WALK;
        private int size = 4;

        @Override
        public @NotNull List<SegmentRow> next() throws SQLException {
            while (true) {
                while (pending.size() < size && !walked) {
                    List<SegmentRange> ranges = segmentRepository.newestRanges(connection, sql, filter, cursor, after,
                            walk);
                    walked = ranges.size() < walk;
                    if (!ranges.isEmpty()) {
                        after = ranges.getLast();
                    }
                    for (SegmentRange range : ranges) {
                        if (planned.contains(range.id())) {
                            pending.add(range.id());
                        }
                    }
                    walk = Math.min(MAX_WALK, walk * 4);
                }
                if (pending.isEmpty()) {
                    return List.of();
                }
                List<Long> page = new ArrayList<>(size);
                while (page.size() < size && !pending.isEmpty()) {
                    page.add(pending.poll());
                }
                size = Math.min(SEGMENT_PAGE, size * 2);
                List<SegmentRow> rows = segmentRepository.rows(connection, sql, page);
                if (!rows.isEmpty()) {
                    return rows;
                }
            }
        }
    }

    /**
     * The worlds of some rows in the order the writer ranks events in: by scope, then name.
     */
    private static @NotNull List<Integer> worldOrder(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull List<EventRow> rows) throws SQLException {
        Set<Integer> ids = new HashSet<>();
        rows.forEach(row -> ids.add(row.world()));
        Map<Integer, WorldKey> keys = shard.dictionaries().worldKeys(connection, shard.database().sql(), ids);
        if (!keys.keySet().containsAll(ids)) {
            throw new SQLException("the world dictionary has no row for some of the worlds " + ids);
        }
        Comparator<Integer> byKey = Comparator.comparing((Integer id) -> keys.get(id).scope())
                .thenComparing(id -> keys.get(id).name());
        return ids.stream().sorted(byKey).toList();
    }

    private static long belowId(@NotNull ArchiveSettings settings, long nowMillis) {
        return EventIds.floor(nowMillis - Duration.ofSeconds(settings.settleSeconds()).toMillis());
    }

    private static long oldBound(@NotNull ArchiveSettings settings, long nowMillis) {
        return EventIds.floor(nowMillis - Duration.ofHours(settings.afterHours()).toMillis());
    }

    private static boolean anyWithin(long @NotNull [] sorted, long from, long to) {
        int at = Arrays.binarySearch(sorted, from);
        int index = at >= 0 ? at : -at - 1;
        return index < sorted.length && sorted[index] <= to;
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
