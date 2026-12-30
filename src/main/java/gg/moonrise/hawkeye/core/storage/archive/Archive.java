package gg.moonrise.hawkeye.core.storage.archive;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.repository.archive.SegmentGoneException;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRange;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.event.ArchiveRows;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.event.LockedRange;
import gg.moonrise.hawkeye.core.repository.event.PayloadRule;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqlWork;
import gg.moonrise.hawkeye.core.storage.index.SegmentContent;
import gg.moonrise.hawkeye.core.storage.index.SegmentIndex;
import gg.moonrise.hawkeye.core.storage.index.SegmentTexts;
import gg.moonrise.hawkeye.core.storage.index.TextGrams;
import gg.moonrise.hawkeye.core.storage.index.TextRow;
import gg.moonrise.hawkeye.core.storage.index.place.SegmentPlaces;
import gg.moonrise.hawkeye.core.storage.segment.BestIds;
import gg.moonrise.hawkeye.core.storage.segment.PackedSegment;
import gg.moonrise.hawkeye.core.storage.segment.SegmentHeader;
import gg.moonrise.hawkeye.core.storage.segment.SegmentMatch;
import gg.moonrise.hawkeye.core.storage.segment.Segments;
import gg.moonrise.hawkeye.core.storage.segment.SharedColumns;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.query.EventCount;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.server.WorldKey;
import gg.moonrise.hawkeye.entity.storage.PurgeBatch;
import gg.moonrise.hawkeye.entity.storage.PurgeCursor;
import gg.moonrise.hawkeye.entity.storage.SegmentTotals;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.Serial;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransactionRollbackException;
import java.sql.SQLTransientException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import java.util.stream.IntStream;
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
 * transaction. The read path (candidate pages, matching, counting, decoding) is {@link SegmentReader}.
 */
@Slf4j
@SpringComponent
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

    /** Walks in a row that found events to purge and deleted none, because their segments changed, before it fails. */
    private static final int PURGE_WALKS = 3;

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
    /** The SQL state of a transaction that only has to run again. */
    private static final String RETRY = "40001";

    private final @NotNull SegmentReader reader;
    /** Per shard: the id of the newest hot row left behind as unencodable; passes read after it. */
    private final Map<String, Long> skipFloors = new ConcurrentHashMap<>();
    private volatile long payloadBudget = PAYLOAD_BUDGET;
    /** Per shard whose server took no segment of a whole budget: the payload bytes that gave one it takes. */
    private final Map<String, Long> smallerBudgets = new ConcurrentHashMap<>();

    /**
     * The archive of every shard.
     *
     * @param eventRepository   the hot table
     * @param segmentRepository the segment tables
     * @param cache             parsed headers, shared frames and palettes
     * @param segmentIndex      the segment index
     */
    public Archive(@NotNull EventRepository eventRepository, @NotNull SegmentRepository segmentRepository,
            @NotNull SegmentCache cache, @NotNull SegmentIndex segmentIndex) {
        this.eventRepository = eventRepository;
        this.segmentRepository = segmentRepository;
        this.cache = cache;
        this.segmentIndex = segmentIndex;
        this.reader = new SegmentReader(segmentRepository, cache, segmentIndex);
    }

    /**
     * One packing pass: takes the {@code segment-events} oldest hot events that are older than
     * {@code settle-seconds} and packs them as one segment, when there are that many (or their payloads
     * reach {@link #PAYLOAD_BUDGET}) or when the oldest is older than {@code after-hours}. A batch that does
     * not encode, or whose segment is larger than the server takes in a statement, is packed as its longest prefix
     * that works (halving); a single row for which nothing does is left in the hot table and later passes of this
     * process read after it ({@link PrefixEncoding}). Run passes until one returns 0. The rows are read and encoded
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
                    || eventRepository.payloadAtLeast(connection, sql, floor, belowId, budget(shard));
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
        long room = maxStatementBytes(database);
        for (int skips = 0; skips < MAX_SKIPS_PER_PASS; skips++) {
            long floor = skipFloor(shard);
            ArchiveRows read = database.read(connection -> eventRepository.oldestForArchive(connection,
                    database.sql(), floor, belowId, limit, budget(shard)));
            List<EventRow> rows = read.rows();
            if (rows.isEmpty() || !read.capped() && rows.size() < limit
                    && rows.getFirst().id() >= oldBound(settings, nowMillis)) {
                return Optional.empty();
            }
            switch (PrefixEncoding.encode(rows, prefix -> prepareFitting(shard, prefix,
                    read.capped() && prefix.size() == rows.size(), room))) {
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

    /** The most payload bytes the next pass reads: {@link #payloadBudget}, or less when that was too much before. */
    private long budget(@NotNull Shard shard) {
        return Math.min(payloadBudget, smallerBudgets.getOrDefault(shard.name(), Long.MAX_VALUE));
    }

    private long maxStatementBytes(@NotNull Database database) throws SQLException {
        return database.read(connection -> segmentRepository.maxStatementBytes(connection, database.sql()));
    }

    /**
     * {@link #prepare} for a pass. When the segment is too large for the server, the next passes read half as much
     * payload, so that they do not encode the rest in vain. They read twice as much again once a segment of the whole
     * budget is so small that two of them would fit with room to spare. A quarter of the limit is always enough:
     * escaping doubles it at most.
     *
     * @param full whether the rows are all that a pass read and the budget ended them: a part of them says nothing
     *             about what the whole budget gives
     */
    private @NotNull PreparedSegment prepareFitting(@NotNull Shard shard, @NotNull List<EventRow> rows, boolean full,
            long room) throws SQLException {
        PreparedSegment prepared = prepare(shard, rows, CALLING_THREAD);
        if (room == Long.MAX_VALUE) {
            return prepared;
        }
        try {
            long left = requireRoom(prepared, room);
            // Twice the segment is at most three quarters of the limit; an eighth more would still fit.
            if (full && left >= room - room / 8 * 3) {
                smallerBudgets.computeIfPresent(shard.name(), (name, budget) -> budget < payloadBudget / 2 ? budget * 2
                        : null);
            }
            return prepared;
        } catch (SegmentTooLargeException e) {
            long payload = rows.stream().mapToLong(row -> row.data() == null ? 0 : row.data().length).sum();
            smallerBudgets.put(shard.name(), Math.max(room / 4, payload / 2));
            throw e;
        }
    }

    /**
     * Checks that the server can store a segment. An eighth of its limit stays free for what a rewrite may add later
     * ({@link #replace}); a single event may use all of it.
     *
     * @param room the most bytes of a statement
     * @return how many bytes are left
     * @throws SegmentTooLargeException when there are too few
     */
    private static long requireRoom(@NotNull PreparedSegment prepared, long room) {
        long bytes = SegmentRepository.statementBytes(prepared.segment());
        int events = prepared.rows().size();
        if (bytes > (events == 1 ? room : room - room / 8)) {
            throw new SegmentTooLargeException(events, bytes, room);
        }
        return room - bytes;
    }

    private long skipFloor(@NotNull Shard shard) {
        return skipFloors.getOrDefault(shard.name(), 0L);
    }

    /**
     * The second step of a packing pass, in one short transaction: locks the hot rows in the prepared id
     * range and checks every prepared row is still there with the same flags, then deletes the rows and
     * stores the segment. A row written into the range after the read is not in the segment and stays hot. While
     * there is none, one statement deletes the whole range, which is much faster than naming every row. On a server
     * engine such a row can still arrive between the check and that statement; it is then deleted too, the numbers
     * differ and the transaction is undone. The rows go first, so that this gap stays short, and the segment index is
     * locked only after them.
     *
     * @param shard    the shard
     * @param prepared what {@link #prepareCompaction} returned
     * @return {@code true} when stored; {@code false} when a row was deleted or its flags changed since it
     *         was read, or one arrived during the transaction (nothing is written)
     * @throws SQLException when reading or writing fails (the transaction is rolled back)
     */
    public boolean commitCompaction(@NotNull Shard shard, @NotNull PreparedSegment prepared) throws SQLException {
        Sql sql = shard.database().sql();
        PackedSegment segment = prepared.segment();
        int packed = prepared.rows().size();
        try {
            return shard.database().lockingTransaction(connection -> {
                LockedRange locked = eventRepository.lockUnchanged(connection, sql, prepared.rows());
                if (locked == LockedRange.CHANGED) {
                    return false;
                }
                boolean alone = locked == LockedRange.ALONE;
                int deleted = alone
                        ? eventRepository.deleteRange(connection, sql, segment.firstId(), segment.lastId())
                        : eventRepository.deleteIds(connection, sql,
                                prepared.rows().stream().map(EventRow::id).toList());
                if (alone && deleted > packed) {
                    throw new LateRowException();
                }
                if (deleted != packed) {
                    throw new SQLException("archiving deleted " + deleted + " of " + packed + " locked hot rows");
                }
                store(connection, shard, prepared);
                return true;
            });
        } catch (LateRowException e) {
            return false;
        }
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
     * Encodes rows as few segments as the server can store ({@link #prepare}): one, unless it is above what the server
     * takes in a statement. Then each half of the rows, by id, is encoded for itself, and so on.
     *
     * @param shard    the shard
     * @param rows     the rows, in any order, with distinct ids
     * @param executor where the segments' frames are compressed
     * @return the encoded segments, ready for {@link #store}
     * @throws SQLException when a world is unknown, reading fails or a single event is above what the server takes
     * @throws IllegalArgumentException when the rows are empty or an id repeats
     */
    public @NotNull List<PreparedSegment> prepareAll(@NotNull Shard shard, @NotNull List<EventRow> rows,
            @NotNull Executor executor) throws SQLException {
        long room = maxStatementBytes(shard.database());
        List<PreparedSegment> prepared = new ArrayList<>();
        Deque<List<EventRow>> waiting = new ArrayDeque<>(List.of(rows));
        while (!waiting.isEmpty()) {
            List<EventRow> part = waiting.pop();
            try {
                PreparedSegment segment = prepare(shard, part, executor);
                if (room != Long.MAX_VALUE) {
                    requireRoom(segment, room);
                }
                prepared.add(segment);
            } catch (SegmentTooLargeException e) {
                if (part.size() == 1) {
                    throw new SQLException("event " + part.getFirst().id() + " cannot be archived: " + e.getMessage(),
                            e);
                }
                List<EventRow> sorted = part.stream().sorted(Comparator.comparingLong(EventRow::id)).toList();
                waiting.push(sorted.subList(sorted.size() / 2, sorted.size()));
                waiting.push(sorted.subList(0, sorted.size() / 2));
            }
        }
        return prepared;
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
     * ({@link SegmentMatch#rows(SharedColumns, LongPredicate, PayloadRule, BestIds)}).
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
        return reader.read(connection, shard, filter, cursor, newestFirst, best);
    }

    /**
     * Finds every archived event matching a filter, each candidate segment read once (oldest segments first; the
     * caller orders the rows), until the caller has too many: what a rollback plans from, where a page loop would read
     * the same segments again for every page.
     *
     * @param connection a connection
     * @param shard      the shard
     * @param filter     the filter
     * @param wanted     the ids to return; no rows are built for the others
     * @param found      receives the archived events, in no particular order
     * @throws SQLException when reading fails
     */
    public void findAll(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter, @NotNull LongPredicate wanted, @NotNull FoundRows found)
            throws SQLException {
        reader.readAll(connection, shard, filter, wanted, found);
    }

    /**
     * Counts archived events matching a filter, newest segments first, reading the bodies of at most
     * {@code maxSegments} segments. A candidate whose header selects no unit costs no body read and
     * does not use the budget. One whose rows all match is counted from its header, without a body read, and uses the
     * budget all the same. Once the budget is spent and another candidate has units to count, the count stops and is a
     * lower bound.
     *
     * @param connection  a connection
     * @param shard       the shard
     * @param filter      the filter
     * @param maxSegments the most segments to count; {@link #ALL_SEGMENTS} for an exact count
     * @param newest      the newest segment there may be ({@link #newestSegment}), or {@link Long#MAX_VALUE}
     * @return the count, exact when every candidate was counted; empty when it would count a newer segment
     * @throws SQLException when reading fails
     */
    public @NotNull Optional<EventCount> count(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull EventFilter filter, int maxSegments, long newest) throws SQLException {
        return reader.count(connection, shard, filter, maxSegments, newest);
    }

    /**
     * The segment stored last. A read that counts the hot table first asks for it before: a newer one may hold events
     * that were counted there already.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @return its id, or 0 when the archive is empty
     * @throws SQLException when reading fails
     */
    public long newestSegment(@NotNull Connection connection, @NotNull Sql sql) throws SQLException {
        return segmentRepository.newestSegmentId(connection, sql);
    }

    /**
     * Finds the rows that hold some events, reading and decoding the ids of every segment that can hold one and was
     * not looked at yet. It is most of the work of {@link #setRolledBack} and needs no lock, so call it before that
     * transaction. A segment deleted meanwhile is left out, which {@link FlagTargets#mayBeArchived} tells.
     *
     * @param connection a connection, outside that transaction
     * @param shard      the shard
     * @param targets    the events; gets the rows
     * @return the number of segments looked at
     * @throws SQLException when reading fails
     */
    public int locate(@NotNull Connection connection, @NotNull Shard shard, @NotNull FlagTargets targets)
            throws SQLException {
        if (targets.isEmpty()) {
            return 0;
        }
        List<SegmentRange> unknown = segmentRepository.overlapping(connection, shard.database().sql(), targets.first(),
                targets.last(), range -> targets.mayBeIn(range) && targets.rowsIn(range.id()).isEmpty());
        locate(connection, shard, unknown, targets);
        targets.looked(unknown);
        return unknown.size();
    }

    private void locate(@NotNull Connection connection, @NotNull Shard shard, @NotNull List<SegmentRange> segments,
            @NotNull FlagTargets targets) throws SQLException {
        List<Long> unread = new ArrayList<>();
        for (SegmentRange segment : segments) {
            Optional<SharedColumns> cached = cache.shared(shard.database(), segment.id());
            if (cached.isPresent()) {
                targets.find(segment, cached.get().ids());
            } else {
                unread.add(segment.id());
            }
        }
        for (int from = 0; from < unread.size(); from += SEGMENT_PAGE) {
            for (SegmentRow segment : segmentRepository.rows(connection, shard.database().sql(),
                    unread.subList(from, Math.min(unread.size(), from + SEGMENT_PAGE)))) {
                try {
                    targets.find(new SegmentRange(segment.id(), segment.firstId(), segment.lastId()),
                            reader.shared(connection, shard, segment, reader.header(shard, segment)).ids());
                } catch (SegmentGoneException e) {
                    log.debug("Not flagging in a segment that was replaced meanwhile", e);
                }
            }
        }
    }

    /**
     * Which of some events the archive holds, as this transaction sees it. Segments that {@link #locate} did not see
     * are read here.
     *
     * @param connection a connection inside a transaction
     * @param shard      the shard
     * @param targets    the events
     * @return the ids of those in a segment
     * @throws SQLException when reading fails; with SQL state {@code 40001} when a segment was replaced meanwhile and
     *                      the transaction has to run again
     */
    public @NotNull Set<Long> held(@NotNull Connection connection, @NotNull Shard shard, @NotNull FlagTargets targets)
            throws SQLException {
        Set<Long> held = new HashSet<>();
        for (SegmentRange segment : segmentRepository.overlapping(connection, shard.database().sql(), targets.first(),
                targets.last(), targets::mayBeIn)) {
            if (targets.rowsIn(segment.id()).isEmpty()) {
                locate(connection, shard, List.of(segment), targets);
            }
            for (long id : targets.idsIn(segment.id()).orElseThrow(() -> replaced(segment))) {
                held.add(id);
            }
        }
        return held;
    }

    /**
     * Sets or clears the rolled-back flag of archived events that {@link #locate} did not look for.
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
        return setRolledBack(connection, shard, new FlagTargets(ids), rolledBack);
    }

    /**
     * Sets or clears the rolled-back flag of archived events. Only the segments' flag rows change; a
     * segment body is never rewritten for a flag. The segments are listed again here, because events may have been
     * packed or their segments replaced since {@link #locate}; one it did not see is read under the lock.
     *
     * @param connection a connection inside a transaction
     * @param shard      the shard
     * @param targets    the events (those in the hot tier are ignored)
     * @param rolledBack the new value
     * @return the number of archived events whose flag changed
     * @throws SQLException when reading or writing fails; with SQL state {@code 40001} when a segment was replaced
     *                      meanwhile and the transaction has to run again
     */
    public int setRolledBack(@NotNull Connection connection, @NotNull Shard shard, @NotNull FlagTargets targets,
            boolean rolledBack) throws SQLException {
        if (targets.isEmpty()) {
            return 0;
        }
        Sql sql = shard.database().sql();
        List<SegmentRange> segments = segmentRepository.overlapping(connection, sql, targets.first(), targets.last(),
                targets::mayBeIn);
        // Every transaction locks segments in this order, so two of them do not deadlock.
        segments.sort(Comparator.comparingLong(SegmentRange::firstId).thenComparingLong(SegmentRange::id));
        int changed = 0;
        for (SegmentRange segment : segments) {
            if (targets.rowsIn(segment.id()).filter(rows -> rows.length == 0).isPresent()) {
                continue;
            }
            int[] stored = segmentRepository.flagsForUpdate(connection, sql, segment.id())
                    .orElseThrow(() -> replaced(segment));
            if (targets.rowsIn(segment.id()).isEmpty()) {
                locate(connection, shard, List.of(segment), targets);
            }
            BitSet flags = new BitSet();
            Arrays.stream(stored).forEach(flags::set);
            int before = flags.cardinality();
            for (int row : targets.rowsIn(segment.id()).orElseThrow(() -> replaced(segment))) {
                flags.set(row, rolledBack);
            }
            int here = Math.abs(flags.cardinality() - before);
            if (here > 0) {
                segmentRepository.writeFlags(connection, sql, segment.id(), flags.stream().toArray());
                changed += here;
            }
        }
        return changed;
    }

    /**
     * Compacted, purged or converted since the transaction listed it: its events are in another segment now, which only
     * a new transaction is sure to see.
     */
    private static @NotNull SQLException replaced(@NotNull SegmentRange segment) {
        return new SQLTransactionRollbackException("segment " + segment.id() + " was replaced meanwhile", RETRY);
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
        return purge(shard, belowId, worlds, segments, ALL_SEGMENTS, PurgeCursor.START).deleted();
    }

    /**
     * {@link #purge(Shard, long, Collection, int)} as one batch of many: it goes on after the segments that earlier
     * batches looked at, and looks at no more than {@code looks}.
     *
     * @param shard    the shard
     * @param belowId  the exclusive id bound
     * @param worlds   world ids to purge, or empty for every world
     * @param segments the most segments to delete or rewrite in this call
     * @param looks    the most segments to look at in this call
     * @param from     where the batch before this one stopped
     * @return the archived events deleted, and where the next batch goes on
     * @throws SQLException when reading or writing fails, or other work changed segments before their events could be
     *                      deleted in {@link #PURGE_WALKS} walks in a row
     */
    public @NotNull PurgeBatch purge(@NotNull Shard shard, long belowId, @NotNull Collection<Integer> worlds,
            int segments, int looks, @NotNull PurgeCursor from) throws SQLException {
        Database database = shard.database();
        Sql sql = database.sql();
        Set<Integer> purgedWorlds = Set.copyOf(worlds);
        EventFilter purged = new EventFilter(0, belowId - 1, purgedWorlds, List.of(), EventFilter.Bounds.NONE,
                Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY);
        Predicate<EventRow> drop = row -> row.id() < belowId
                && (purgedWorlds.isEmpty() || purgedWorlds.contains(row.world()));
        int deleted = 0;
        int touched = 0;
        int looked = 0;
        boolean missed = false;
        boolean end = false;
        Map<Long, Integer> whole = new LinkedHashMap<>();
        PurgeCursor cursor = from;
        while (!end && touched < segments && looked < looks) {
            PurgeCursor after = cursor;
            int limit = Math.min(SEGMENT_PAGE, looks - looked);
            List<SegmentRow> page = database.read(connection -> segmentRepository.olderThan(connection, sql, belowId,
                    after, limit));
            end = page.size() < limit;
            for (SegmentRow segment : page) {
                if (touched >= segments) {
                    end = false;
                    break;
                }
                looked++;
                cursor = cursor.after(segment.firstId(), segment.id());
                SegmentHeader header = reader.header(shard, segment);
                if (!header.mayMatch(purged)) {
                    continue;
                }
                boolean onlyPurgedWorlds = purgedWorlds.isEmpty()
                        || Arrays.stream(header.worldIds()).allMatch(purgedWorlds::contains);
                if (segment.lastId() < belowId && onlyPurgedWorlds) {
                    whole.put(segment.id(), segment.events());
                    touched++;
                    continue;
                }
                OptionalInt removed;
                try {
                    if (!purgedWorlds.isEmpty() && database.read(connection -> reader.count(connection, shard, segment,
                            purged, purged.payloadRule(), TextRow.EVERY_UNIT)) == 0) {
                        continue;
                    }
                    removed = rewrite(shard, segment.id(), header, drop);
                } catch (SegmentGoneException e) {
                    removed = OptionalInt.empty();
                }
                missed |= removed.isEmpty();
                deleted += removed.orElse(0);
                if (removed.orElse(1) > 0) {
                    touched++;
                }
            }
        }
        if (deleted > 0 || !whole.isEmpty()) {
            // A segment that something else replaced since it was listed is not deleted: its events are still there.
            List<Long> gone = database.lockingTransaction(connection -> {
                List<Long> there = segmentRepository.delete(connection, sql, List.copyOf(whole.keySet()));
                segmentIndex.trim(connection, shard);
                return there;
            });
            deleted += gone.stream().mapToInt(whole::get).sum();
            missed |= gone.size() < whole.size();
            whole.keySet().forEach(id -> cache.forget(database, id));
        }
        cursor = cursor.found(deleted > 0, missed);
        PurgeCursor next = end ? cursor.end() : cursor;
        if (next.fruitless() >= PURGE_WALKS) {
            throw new SQLTransientException("archived events kept changing during the purge, run it again");
        }
        return new PurgeBatch(deleted, next);
    }

    /**
     * How much the archive holds.
     *
     * @param shard the shard
     * @return events, segments and stored bytes
     * @throws SQLException when reading fails
     */
    public @NotNull SegmentTotals totals(@NotNull Shard shard) throws SQLException {
        Database database = shard.database();
        SqlWork<SegmentTotals> totals = connection -> segmentRepository.totals(connection, database.sql());
        return database.dialect().lengthReadsTheValue() ? database.transaction(totals) : database.read(totals);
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
     * @return the number of rows dropped (0 leaves the segment as it is); empty when the segment is gone or its flags
     *         changed every time
     */
    private @NotNull OptionalInt rewrite(@NotNull Shard shard, long segmentId, @NotNull SegmentHeader header,
            @NotNull Predicate<EventRow> drop) throws SQLException {
        Database database = shard.database();
        int[] units = IntStream.range(0, header.unitCount()).toArray();
        for (int attempt = 0; attempt < REWRITE_ATTEMPTS; attempt++) {
            Optional<SegmentRow> segment = database.read(connection -> segmentRepository.rows(connection,
                    database.sql(), List.of(segmentId)).stream().findFirst());
            if (segment.isEmpty()) {
                return OptionalInt.empty();
            }
            List<EventRow> rows = database.read(connection -> reader.decode(connection, shard, segment.get(), header,
                    units));
            List<EventRow> kept = rows.stream().filter(drop.negate()).toList();
            int removed = rows.size() - kept.size();
            if (removed == 0 || replace(shard, segment.get(), kept)) {
                return OptionalInt.of(removed);
            }
        }
        return OptionalInt.empty();
    }

    /**
     * Every row of a segment, with its flags as listed, when its header says that each of some filters may match a
     * row. Reads without a lock.
     *
     * @param shard    the shard
     * @param segment  the segment, as listed
     * @param mayMatch the rows of interest: the segment must be able to hold one for each filter
     * @return the rows in stored order, or empty when no row can match one of the filters
     * @throws SQLException when reading fails (the segment may have been deleted meanwhile)
     */
    public @NotNull Optional<List<EventRow>> rows(@NotNull Shard shard, @NotNull SegmentRow segment,
            @NotNull EventFilter @NotNull ... mayMatch) throws SQLException {
        SegmentHeader header = reader.header(shard, segment);
        if (!Arrays.stream(mayMatch).allMatch(header::mayMatch)) {
            return Optional.empty();
        }
        int[] units = IntStream.range(0, header.unitCount()).toArray();
        return Optional.of(shard.database().read(connection -> reader.decode(connection, shard, segment, header,
                units)));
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
        SegmentHeader header = reader.header(shard, segment);
        PackedSegment packed = rows.isEmpty() ? null : Segments.encode(rows, worldOrder(header), CALLING_THREAD);
        SegmentTexts texts = packed == null ? SegmentTexts.NONE : TextGrams.of(rows, packed.rowUnits());
        Sql sql = shard.database().sql();
        return shard.database().lockingTransaction(connection -> {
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

    /** The places, actors and item text trigrams of a new segment's rows, for the segment index. */
    private static @NotNull SegmentContent content(long segment, @NotNull List<EventRow> rows,
            @NotNull SegmentTexts texts) {
        SegmentPlaces.Builder builder = SegmentPlaces.builder(segment);
        rows.forEach(row -> builder.add(row.world(), row.position()));
        int[] actors = rows.stream().mapToInt(EventRow::actor).distinct().sorted().toArray();
        return new SegmentContent(builder.build(), actors, texts);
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

    /** Undoes an archiving transaction that deleted a row its segment does not hold. */
    private static final class LateRowException extends SQLException {

        @Serial
        private static final long serialVersionUID = 1L;
    }
}
