package gg.moonrise.hawkeye.core.storage.event;

import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.event.HotPage;
import gg.moonrise.hawkeye.core.repository.event.PayloadRule;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqlWork;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.FlagTargets;
import gg.moonrise.hawkeye.core.storage.archive.FoundRows;
import gg.moonrise.hawkeye.core.storage.archive.PreparedSegment;
import gg.moonrise.hawkeye.core.storage.shard.Dictionaries;
import gg.moonrise.hawkeye.core.storage.shard.DictionaryIds;
import gg.moonrise.hawkeye.core.storage.shard.DictionaryNames;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.EventCount;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.entity.server.WorldKey;
import gg.moonrise.hawkeye.entity.storage.PurgeBatch;
import gg.moonrise.hawkeye.entity.storage.PurgeCursor;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * The event operations the services and the writer use, on any shard: writing a batch, reading
 * pages, counting, flagging and purging. Owns all connection and transaction handling around the
 * repositories, so no service touches SQL. Every read merges the hot {@code event} table with the
 * packed archive ({@link Archive}), so callers never see which tier holds an event.
 */
@SpringComponent
@RequiredArgsConstructor
public final class EventStore {

    /**
     * Archive segments deleted or rewritten per purge batch. A rewrite decodes and re-encodes up to
     * {@code archive.segment-events} events before its own short transaction, so a batch stays at a few
     * seconds and never holds the write lock for an encoding.
     */
    public static final int PURGE_SEGMENTS = 8;

    /** Archive segments one purge batch looks at: those that stay cost a read of their header, sometimes of ids. */
    public static final int PURGE_LOOKS = 64;

    /** The most hot rows read per statement while an item search is applied to them. */
    public static final int HOT_SCAN = 1_000;

    /** The most hot rows read per statement while an item search is applied to an area. */
    private static final int AREA_SCAN = 16_000;

    /** Hot rows the first statement of an item search reads at least. */
    public static final int FIRST_SCAN = 64;

    /** The first statement of an item search reads this many times the events asked for, up to {@link #HOT_SCAN}. */
    private static final int FIRST_SCAN_FACTOR = 4;

    /** How many times larger each statement of an item search is than the one before. */
    private static final int SCAN_GROWTH = 4;

    /** How often a count starts, when events are packed while it counts the hot ones; the last one stands. */
    private static final int COUNT_ATTEMPTS = 3;

    /** Hot rows read per statement by {@link #findAll}. */
    public static final int HOT_PAGE = 5_000;

    /** How often a transaction begins that another one gets in the way of. */
    private static final int CONFLICT_ATTEMPTS = 3;

    /** MariaDB's {@code ER_CHECKREAD}, "Record has changed since last read in table". */
    private static final int CHANGED_SINCE_READ = 1020;

    /** The actor of an event whose own is not in the dictionary. */
    private static final Actor UNKNOWN_ACTOR = Actor.source("unknown");

    private final @NotNull EventRepository eventRepository;
    private final @NotNull QueryResolver queryResolver;
    private final @NotNull Archive archive;

    /**
     * Writes a batch: dictionary values are interned first in auto-commit mode (so an id never refers
     * to a rolled-back row), then every event is inserted in one transaction, all of them or none. Idempotent as
     * long as the events are in the hot table: retrying a batch then inserts nothing twice.
     *
     * @param home   the home shard
     * @param node   this server's registration
     * @param scope  this server's world scope
     * @param events the batch
     * @return the number of rows inserted
     * @throws SQLException when interning or inserting fails
     */
    public int write(@NotNull Shard home, @NotNull ServerNode node, @NotNull String scope,
            @NotNull List<PendingEvent> events) throws SQLException {
        if (events.isEmpty()) {
            return 0;
        }
        Database database = home.database();
        Sql sql = database.sql();
        List<EventRow> rows = resolve(home, node, scope, events, true);
        if (database.dialect() == Dialect.MYSQL && EventRepository.fitsOneStatement(database.dialect(), rows)) {
            // One statement is a transaction by itself. JDBC's own would cost three more round trips: auto-commit off,
            // the commit, and auto-commit on again. PostgreSQL needs one for its statement timeout, SQLite to begin it
            // with the write lock.
            return database.read(connection -> eventRepository.insert(connection, sql, rows));
        }
        return database.transaction(connection -> eventRepository.insert(connection, sql, rows));
    }

    /**
     * Writes a batch like {@link #write} whose events may be stored already: they waited in a spool file, or an earlier
     * attempt may have been committed although it failed. The archiver may have packed them since, where the event
     * table does not know them, so what the archive holds is taken out again in the same transaction: an event in both
     * would be counted twice, and rolled back twice.
     *
     * <p>The rows go in first and the archive is asked after them. A row that is being packed makes the insert wait for
     * that transaction, on every engine, so its segment is seen here ({@link Database#lockingTransaction}). No lock of
     * the archive is held meanwhile.
     *
     * @param home   the home shard
     * @param node   this server's registration
     * @param scope  this server's world scope
     * @param events the batch
     * @throws SQLException when interning, reading the archive or inserting fails
     */
    public void writeAgain(@NotNull Shard home, @NotNull ServerNode node, @NotNull String scope,
            @NotNull List<PendingEvent> events) throws SQLException {
        if (events.isEmpty()) {
            return;
        }
        Database database = home.database();
        Sql sql = database.sql();
        List<EventRow> rows = resolve(home, node, scope, events, true);
        FlagTargets targets = new FlagTargets(rows.stream().map(EventRow::id).toList());
        retryConflicts(() -> {
            // Before the transaction, which every writer waits for on SQLite: reading a segment takes a while.
            SqlWork<Integer> locating = connection -> archive.locate(connection, home, targets);
            if (database.dialect() == Dialect.POSTGRESQL) {
                // It ends what waits for a lock only in a transaction. This comes again with every attempt, and each
                // one given up would keep a connection of the server for as long as the archive is locked.
                database.lockingTransaction(locating);
            } else {
                database.read(locating);
            }
            return database.lockingTransaction(connection -> {
                eventRepository.insert(connection, sql, rows);
                Set<Long> archived = archive.held(connection, home, targets);
                if (archived.isEmpty()) {
                    return 0;
                }
                // An older build stored some a second time, and a rollback flagged only the copy in the event table.
                Set<Long> rolledBack = eventRepository.rolledBack(connection, sql, archived);
                archive.setRolledBack(connection, home, rolledBack, true);
                return eventRepository.deleteIds(connection, sql, archived);
            });
        });
    }

    /**
     * Writes a batch straight into the archive as one segment, or as several when the server does not take
     * one that large ({@link Archive#prepareAll}), resolved exactly like {@link #write} (bulk imports,
     * benchmarks). It is encoded before its transaction begins, which then only stores it. The events must be
     * older than anything the shard will still pack, and a retry writes the segment again: this is not idempotent.
     *
     * @param home     the home shard
     * @param node     the registration of the server the events belong to
     * @param scope    that server's world scope
     * @param events   the batch, in any order, with distinct stamps
     * @param executor where the segment's frames are compressed (a pool for a bulk import)
     * @return the number of events archived
     * @throws SQLException when interning or writing fails
     */
    public int writeArchived(@NotNull Shard home, @NotNull ServerNode node, @NotNull String scope,
            @NotNull List<PendingEvent> events, @NotNull Executor executor) throws SQLException {
        if (events.isEmpty()) {
            return 0;
        }
        List<EventRow> rows = resolve(home, node, scope, events, true);
        List<PreparedSegment> prepared = archive.prepareAll(home, rows, executor);
        home.database().lockingTransaction(connection -> store(connection, home, prepared));
        return rows.size();
    }

    /**
     * Writes imported history straight into the archive, like {@link #writeArchived},
     * with two differences: actors are interned without renaming one the shard already knows (the
     * source's name of a player may be older than the one this shard has seen), and {@code alongside}
     * runs on the same connection inside the segment's transaction, after the segment is stored (it is
     * encoded before that transaction begins). When
     * {@code alongside} throws, the segment is rolled back with it, so a checkpoint written there and
     * the segment always agree.
     *
     * @param home      the home shard
     * @param node      the import node the events belong to
     * @param scope     the world scope the events are stored under
     * @param events    the batch, in any order, with distinct stamps
     * @param executor  where the segment's frames are compressed
     * @param alongside work committed with the segment (the import checkpoint)
     * @return the number of events archived
     * @throws SQLException when interning, writing or {@code alongside} fails
     */
    public int writeImported(@NotNull Shard home, @NotNull ServerNode node, @NotNull String scope,
            @NotNull List<PendingEvent> events, @NotNull Executor executor, @NotNull SqlWork<?> alongside)
            throws SQLException {
        if (events.isEmpty()) {
            home.database().transaction(alongside);
            return 0;
        }
        List<EventRow> rows = resolve(home, node, scope, events, false);
        List<PreparedSegment> prepared = archive.prepareAll(home, rows, executor);
        home.database().lockingTransaction(connection -> {
            store(connection, home, prepared);
            return alongside.run(connection);
        });
        return rows.size();
    }

    private int store(@NotNull Connection connection, @NotNull Shard home, @NotNull List<PreparedSegment> prepared)
            throws SQLException {
        for (PreparedSegment segment : prepared) {
            archive.store(connection, home, segment);
        }
        return prepared.size();
    }

    /**
     * The newest id stored in a shard, hot or archived, of any server. The writer starts numbering after
     * its slot, so a restart never reuses a slot whose ranks are already stored.
     *
     * @param home the shard
     * @return the id, or 0 when the shard holds no event
     * @throws SQLException when reading fails
     */
    public long newestId(@NotNull Shard home) throws SQLException {
        Database database = home.database();
        Sql sql = database.sql();
        return database.transaction(connection -> Math.max(eventRepository.newestId(connection, sql),
                archive.newestId(connection, sql)));
    }

    /**
     * Reads a page of events.
     *
     * @param shard       the shard
     * @param query       the query
     * @param scope       which of the shard's worlds
     * @param cursor      the exclusive keyset bound from the previous page, 0 for the first
     * @param limit       the most events
     * @param newestFirst the order
     * @return the events in that order; empty when nothing matches
     * @throws SQLException when reading fails
     */
    public @NotNull List<StoredEvent> find(@NotNull Shard shard, @NotNull LookupQuery query,
            @NotNull ShardScope scope, long cursor, int limit, boolean newestFirst) throws SQLException {
        return shard.database().read(connection -> {
            Optional<EventFilter> filter = queryResolver.resolve(connection, shard, query, scope);
            if (filter.isEmpty()) {
                return List.of();
            }
            Sql sql = shard.database().sql();
            List<EventRow> hot = hot(connection, sql, filter.get(), cursor, limit, newestFirst);
            List<EventRow> archived = archive.find(connection, shard, filter.get(), cursor, limit, newestFirst, hot);
            List<EventRow> rows = new ArrayList<>(hot.size() + archived.size());
            rows.addAll(hot);
            rows.addAll(archived);
            Comparator<EventRow> order = Comparator.comparingLong(EventRow::id);
            rows.sort(newestFirst ? order.reversed() : order);
            FoundRows.dropDuplicates(rows);
            return stored(connection, shard, rows.size() > limit ? rows.subList(0, limit) : rows);
        });
    }

    /**
     * Every event matching a query, oldest first, reading each archive segment once (a rollback plans from
     * them). The same events as paging {@link #find} oldest first to the end, which reads the candidate segments
     * again for every page.
     *
     * @param shard  the shard
     * @param query  the query
     * @param scope  which of the shard's worlds
     * @param wanted the ids to return; the others of the query are read past and not kept in memory
     * @return the events, oldest first
     * @throws SQLException when reading fails
     */
    public @NotNull List<StoredEvent> findAll(@NotNull Shard shard, @NotNull LookupQuery query,
            @NotNull ShardScope scope, @NotNull LongPredicate wanted) throws SQLException {
        return findAll(shard, query, scope, wanted, Long.MAX_VALUE).orElseThrow();
    }

    /**
     * {@link #findAll(Shard, LookupQuery, ShardScope, LongPredicate)} for a caller that can only use so many events:
     * with one more the read ends, so it never holds more than that and what one segment adds.
     *
     * @param shard  the shard
     * @param query  the query
     * @param scope  which of the shard's worlds
     * @param wanted the ids to return; the others of the query are read past and not kept in memory
     * @param most   the most events of use
     * @return the events, oldest first, or empty when there are more
     * @throws SQLException when reading fails
     */
    public @NotNull Optional<List<StoredEvent>> findAll(@NotNull Shard shard, @NotNull LookupQuery query,
            @NotNull ShardScope scope, @NotNull LongPredicate wanted, long most) throws SQLException {
        return shard.database().read(connection -> {
            Optional<EventFilter> filter = queryResolver.resolve(connection, shard, query, scope);
            if (filter.isEmpty()) {
                return Optional.of(List.of());
            }
            Sql sql = shard.database().sql();
            FoundRows found = new FoundRows(most);
            hotAll(connection, sql, filter.get(), wanted, found);
            if (!found.tooMany()) {
                // Events packed between the two reads come back from both: a rollback would undo them twice.
                archive.findAll(connection, shard, filter.get(), wanted, found);
            }
            return found.tooMany() ? Optional.empty() : Optional.of(stored(connection, shard, found.sorted()));
        });
    }

    /**
     * Counts matching events, exactly.
     *
     * @param shard the shard
     * @param query the query
     * @param scope which of the shard's worlds
     * @return the count
     * @throws SQLException when reading fails
     */
    public long count(@NotNull Shard shard, @NotNull LookupQuery query, @NotNull ShardScope scope)
            throws SQLException {
        return count(shard, query, scope, Archive.ALL_SEGMENTS).total();
    }

    /**
     * Counts matching events: the hot tier exactly, the archive reading the bodies of at most
     * {@code maxSegments} segments, newest first ({@link Archive#count}).
     *
     * @param shard       the shard
     * @param query       the query
     * @param scope       which of the shard's worlds
     * @param maxSegments the most archive segment bodies to read; {@link Archive#ALL_SEGMENTS} for all
     * @return the count, a lower bound when the archive budget ran out
     * @throws SQLException when reading fails
     */
    public @NotNull EventCount count(@NotNull Shard shard, @NotNull LookupQuery query, @NotNull ShardScope scope,
            int maxSegments) throws SQLException {
        return shard.database().read(connection -> {
            Optional<EventFilter> filter = queryResolver.resolve(connection, shard, query, scope);
            if (filter.isEmpty()) {
                return EventCount.of(0);
            }
            Sql sql = shard.database().sql();
            for (int attempt = 1; ; attempt++) {
                // Hot events packed after they were counted would be counted again in their segment.
                long newest = archive.newestSegment(connection, sql);
                long hot = hotCount(connection, sql, filter.get());
                Optional<EventCount> archived = archive.count(connection, shard, filter.get(), maxSegments,
                        hot == 0 || attempt == COUNT_ATTEMPTS ? Long.MAX_VALUE : newest);
                if (archived.isPresent()) {
                    return EventCount.of(hot).plus(archived.get());
                }
            }
        });
    }

    /**
     * The newest archive segment. While it stays the same, no segment was stored and none was replaced by another, so
     * a count in between missed nothing.
     *
     * @param shard the shard
     * @return the segment id, 0 without segments
     * @throws SQLException when reading fails
     */
    public long newestSegment(@NotNull Shard shard) throws SQLException {
        return shard.database().read(connection -> archive.newestSegment(connection, shard.database().sql()));
    }

    /**
     * Sets or clears the rolled-back flag of events, in one transaction, in whichever tier holds them, and in every
     * copy of an event that is stored twice (older builds did that to a spool file that could not be deleted).
     *
     * @param shard      the shard
     * @param ids        the event ids
     * @param rolledBack the new value
     * @return how many events' flags were set, hot events also when they did not change. At most: of an event that is
     *         stored twice both copies count, as long as the sum is not above the number of ids
     * @throws SQLException when writing fails
     */
    public int setRolledBack(@NotNull Shard shard, @NotNull Collection<Long> ids, boolean rolledBack)
            throws SQLException {
        if (ids.isEmpty()) {
            return 0;
        }
        Sql sql = shard.database().sql();
        // A second zone can contend on a flag row or its insertion gap, or change it after this listed the segments,
        // and the archiver can replace a segment while this waits for it. Repeat only the database transaction, never
        // the already applied world edits.
        FlagTargets targets = new FlagTargets(ids);
        return retryConflicts(() -> {
            // Before the transaction: other writers wait for it, all of them on SQLite.
            shard.database().read(connection -> archive.locate(connection, shard, targets));
            return shard.database().lockingTransaction(connection -> {
                int hot = eventRepository.setRolledBack(connection, sql, ids, rolledBack);
                if (hot == targets.size() && hot == ids.size() && !targets.mayBeArchived()) {
                    // All are in the event table, and locked there now: none can have been packed since the look. An id
                    // that was given twice can count twice, in place of one that is not there.
                    return hot;
                }
                return Math.min(targets.size(),
                        hot + archive.setRolledBack(connection, shard, targets, rolledBack));
            });
        });
    }

    /**
     * Deletes one batch of events older than a time: up to {@code limit} hot events, and once the hot
     * tier has none left, up to {@link #PURGE_SEGMENTS} archive segments (or their older parts).
     *
     * @param shard        the shard
     * @param beforeMillis events strictly older than this are deleted
     * @param worlds       world ids to purge, or empty for every world
     * @param limit        the most hot events in this batch
     * @return the number of events deleted; 0 means the purge is complete
     * @throws SQLException when deleting fails
     */
    public int purgeBatch(@NotNull Shard shard, long beforeMillis, @NotNull Collection<Integer> worlds, int limit)
            throws SQLException {
        long belowId = EventIds.floor(beforeMillis);
        Sql sql = shard.database().sql();
        int hot = deleteHot(shard, 0, belowId, worlds, limit);
        if (hot >= limit) {
            return hot;
        }
        return hot + archive.purge(shard, belowId, worlds, PURGE_SEGMENTS);
    }

    /**
     * {@link #purgeBatch(Shard, long, Collection, int)} for a purge of many batches: each goes on where the one before
     * it stopped, so it does not look at the segments that stay again, nor at the hot events of worlds that stay. A
     * batch that has only looked at segments ends after {@link #PURGE_LOOKS} of them without deleting anything.
     *
     * @param shard        the shard
     * @param beforeMillis events strictly older than this are deleted, the same in every batch
     * @param worlds       world ids to purge, or empty for every world
     * @param limit        the most hot events in this batch
     * @param from         where the batch before this one stopped
     * @return the events deleted, and where the next batch goes on
     * @throws SQLException when deleting fails, or other work keeps changing what is to be deleted
     */
    public @NotNull PurgeBatch purgeBatch(@NotNull Shard shard, long beforeMillis, @NotNull Collection<Integer> worlds,
            int limit, @NotNull PurgeCursor from) throws SQLException {
        long belowId = EventIds.floor(beforeMillis);
        Sql sql = shard.database().sql();
        // Every walk of the archive begins with the hot tier, and the last one finds nothing in either.
        int hot = 0;
        if (from.atStart() && worlds.isEmpty()) {
            hot = deleteHot(shard, 0, belowId, worlds, limit);
            if (hot >= limit) {
                return new PurgeBatch(hot, PurgeCursor.START);
            }
        } else if (from.atStart() && sql.dialect() == Dialect.SQLITE) {
            // Found before the transaction, which every writer waits for, and looked for only once.
            List<Long> ids = shard.database().read(connection -> eventRepository.oldestOfWorlds(connection, sql,
                    from.hotId(), belowId, worlds, limit));
            hot = ids.isEmpty() ? 0
                    : shard.database().transaction(connection -> eventRepository.deleteIds(connection, sql, ids));
            if (ids.size() == limit) {
                // Like below: something else may have deleted or packed them first, so another walk looks again.
                return new PurgeBatch(hot, from.found(true, false).fromHot(ids.getLast() + 1));
            }
        } else if (from.atStart()) {
            OptionalLong last = shard.database().read(connection -> eventRepository.lastOfBatch(connection, sql,
                    from.hotId(), belowId, worlds, limit));
            long end = last.isPresent() ? last.getAsLong() + 1 : belowId;
            // Events can come in between the two statements, so this one has the limit too. What it leaves behind the
            // cursor is for the next walk.
            hot = deleteHot(shard, from.hotId(), end, worlds, limit);
            if (last.isPresent()) {
                // Counts as deleted even if another server was faster: only a walk that sees nothing is the last one.
                return new PurgeBatch(hot, from.found(true, false).fromHot(end));
            }
            if (hot >= limit) {
                return new PurgeBatch(hot, from.found(true, false));
            }
        }
        PurgeBatch archived = archive.purge(shard, belowId, worlds, PURGE_SEGMENTS, PURGE_LOOKS,
                from.found(hot > 0, false));
        return new PurgeBatch(hot + archived.deleted(), archived.next());
    }

    /**
     * Deletes the oldest hot events of a range. The statement waits for events that another server is deleting and goes
     * on with the next ones, which PostgreSQL only allows in a transaction that sees them gone.
     */
    private int deleteHot(@NotNull Shard shard, long fromId, long belowId, @NotNull Collection<Integer> worlds,
            int limit) throws SQLException {
        Database database = shard.database();
        SqlWork<Integer> delete = connection -> eventRepository.deleteBatch(connection, database.sql(), fromId,
                belowId, worlds, limit);
        return database.dialect() == Dialect.POSTGRESQL ? database.lockingTransaction(delete) : database.read(delete);
    }

    /**
     * The worlds of some scopes in a shard (for purges by world).
     *
     * @param shard  the shard
     * @param scopes world scopes, or empty for all
     * @return world id to key
     * @throws SQLException when reading fails
     */
    public @NotNull Map<Integer, WorldKey> worlds(@NotNull Shard shard, @NotNull Collection<String> scopes)
            throws SQLException {
        return shard.database().read(connection -> shard.dictionaries().worlds(connection, shard.database().sql(),
                scopes));
    }

    /**
     * Every server registered in a shard.
     *
     * @param shard the shard
     * @return the servers by node id
     * @throws SQLException when reading fails
     */
    public @NotNull List<ServerNode> servers(@NotNull Shard shard) throws SQLException {
        return shard.database().read(connection -> shard.dictionaries().refreshServers(connection,
                shard.database().sql()));
    }

    /**
     * A page of hot events. With an item search the SQL keeps the rows with a payload and the search is
     * applied here, reading pages until the page is full or the rows end. The first is small, since a payload can be
     * a whole inventory and a common match fills the page from a few rows; they grow to {@link #HOT_SCAN} rows, and
     * over an area to {@link #AREA_SCAN}: every page of one has to read and sort the whole area again.
     */
    private @NotNull List<EventRow> hot(@NotNull Connection connection, @NotNull Sql sql, @NotNull EventFilter filter,
            long cursor, int limit, boolean newestFirst) throws SQLException {
        if (!filter.filtersPayloads()) {
            return eventRepository.find(connection, sql, filter, cursor, limit, newestFirst);
        }
        PayloadRule rule = filter.payloadRule();
        List<EventRow> out = new ArrayList<>();
        Predicate<EventRow> search = row -> {
            if (rule.test(row.data())) {
                out.add(row);
            }
            return out.size() < limit;
        };
        int most = filter.hasArea() ? AREA_SCAN : HOT_SCAN;
        long at = cursor;
        for (int size = (int) Math.clamp((long) limit * FIRST_SCAN_FACTOR, FIRST_SCAN, HOT_SCAN); ;
                size = Math.min(most, size * SCAN_GROWTH)) {
            HotPage page = eventRepository.scan(connection, sql, HotPage.Columns.ALL, filter, at, size, newestFirst,
                    search);
            if (!page.goesOn(size)) {
                return out;
            }
            at = page.id();
        }
    }

    /**
     * Hands on every hot event matching a filter, in no useful order, an item search not applied yet. The first page
     * of an area is read by id, the newest first, and when it holds more, the rest is read by position, once.
     * Everything else is paged by id, along the primary key or an actor, the oldest first: InnoDB reads that faster.
     * It ends at the newest event there is now, so a read never runs after events that are being stored. A sink that
     * returns {@code false} ends the read: no statement follows.
     */
    private void hotEach(@NotNull Connection connection, @NotNull Sql sql, @NotNull HotPage.Columns columns,
            @NotNull EventFilter filter, @NotNull Predicate<EventRow> sink) throws SQLException {
        int size = filter.filtersPayloads() ? HOT_SCAN : HOT_PAGE;
        if (filter.hasArea()) {
            HotPage newest = eventRepository.scan(connection, sql, columns, filter, 0, size, true, sink);
            if (newest.goesOn(size)) {
                eventRepository.scanArea(connection, sql, columns, filter, newest.id(), size, sink);
            }
            return;
        }
        EventFilter stored = filter.until(eventRepository.newestId(connection, sql));
        long at = 0;
        HotPage page;
        do {
            page = eventRepository.scan(connection, sql, columns, stored, at, size, false, sink);
            at = page.id();
        } while (page.goesOn(size));
    }

    /** Finds every hot event matching a filter whose id is wanted. */
    private void hotAll(@NotNull Connection connection, @NotNull Sql sql, @NotNull EventFilter filter,
            @NotNull LongPredicate wanted, @NotNull FoundRows found) throws SQLException {
        PayloadRule rule = filter.payloadRule();
        hotEach(connection, sql, HotPage.Columns.ALL, filter, row -> !wanted.test(row.id()) || !rule.test(row.data())
                || found.add(row));
    }

    /** The hot events matching a filter: counted by the database, or here when an item search has to see them. */
    private long hotCount(@NotNull Connection connection, @NotNull Sql sql, @NotNull EventFilter filter)
            throws SQLException {
        if (!filter.filtersPayloads()) {
            return eventRepository.count(connection, sql, filter);
        }
        PayloadRule rule = filter.payloadRule();
        long[] count = new long[1];
        HotPage.Columns columns = filter.hasArea() ? HotPage.Columns.PAYLOAD : HotPage.Columns.UNPLACED_PAYLOAD;
        hotEach(connection, sql, columns, filter, row -> {
            if (rule.test(row.data())) {
                count[0]++;
            }
            return true;
        });
        return count[0];
    }

    /**
     * Builds the batch's rows. Dictionary values the cache does not know are interned first, in auto-commit mode; a
     * batch without any borrows no connection here.
     *
     * @param rename whether a known player's stored name follows the batch ({@code false} for imports)
     */
    private static @NotNull List<EventRow> resolve(@NotNull Shard home, @NotNull ServerNode node,
            @NotNull String scope, @NotNull List<PendingEvent> events, boolean rename) throws SQLException {
        DictionaryNames names = names(events);
        Dictionaries dictionaries = home.dictionaries();
        Optional<DictionaryIds> cached = dictionaries.cached(scope, names, rename);
        if (cached.isPresent()) {
            return rows(cached.get(), node, events);
        }
        // Concurrent first use of the same types can deadlock even in a single InnoDB multi-row
        // upsert. Only retry dictionary resolution, whose successful statements are auto-committed.
        return rows(retryConflicts(() -> home.database().read(connection ->
                dictionaries.intern(connection, home.database().sql(), scope, names, rename))), node, events);
    }

    @FunctionalInterface
    private interface Attempt<T> {
        @NotNull T run() throws SQLException;
    }

    private static <T> @NotNull T retryConflicts(@NotNull Attempt<T> work) throws SQLException {
        for (int attempt = 1; ; attempt++) {
            try {
                return work.run();
            } catch (SQLException e) {
                if (attempt >= CONFLICT_ATTEMPTS || !conflicted(e)) {
                    throw e;
                }
            }
        }
    }

    /**
     * Whether the server undid a transaction because of what another one did, so that the same work can go through when
     * it begins again. MariaDB with {@code innodb_snapshot_isolation}, its default since 11.6.2, also undoes one that
     * locks or changes a row which was changed since the transaction took its view. It reports that with the state of
     * every other error, a wait for a lock that took too long among them, so only its own code tells.
     */
    private static boolean conflicted(@NotNull SQLException failure) {
        String state = failure.getSQLState();
        return "40001".equals(state) || "40P01".equals(state)
                || failure.getErrorCode() == CHANGED_SINCE_READ && "HY000".equals(state);
    }

    private static @NotNull DictionaryNames names(@NotNull List<PendingEvent> events) {
        Set<String> worldNames = new HashSet<>();
        Map<String, Actor> actors = new HashMap<>();
        Set<String> types = new LinkedHashSet<>();
        for (PendingEvent event : events) {
            worldNames.add(event.world());
            actors.putIfAbsent(event.actor().key(), event.actor());
            if (!event.subject().isEmpty()) {
                types.add(event.subject());
            }
            if (event.secondary() != null) {
                types.add(event.secondary());
            }
        }
        return new DictionaryNames(worldNames, actors.values(), types);
    }

    private static @NotNull List<EventRow> rows(@NotNull DictionaryIds ids, @NotNull ServerNode node,
            @NotNull List<PendingEvent> events) throws SQLException {
        List<EventRow> rows = new ArrayList<>(events.size());
        for (PendingEvent event : events) {
            rows.add(new EventRow(EventIds.fromStamp(event.stamp(), node.node()),
                    require(ids.worlds(), event.world(), "world"),
                    event.position(),
                    require(ids.actors(), event.actor().key(), "actor"),
                    event.action().code(),
                    event.subject().isEmpty() ? 0 : require(ids.types(), event.subject(), "type"),
                    event.secondary() == null ? 0 : require(ids.types(), event.secondary(), "type"),
                    Math.max(0, event.amount()),
                    event.rolledBack() ? EventRow.ROLLED_BACK : 0,
                    event.data()));
        }
        return rows;
    }

    private static @NotNull List<StoredEvent> stored(@NotNull Connection connection, @NotNull Shard shard,
            @NotNull List<EventRow> rows) throws SQLException {
        if (rows.isEmpty()) {
            return List.of();
        }
        Sql sql = shard.database().sql();
        Dictionaries dictionaries = shard.dictionaries();
        Set<Integer> worldIds = new HashSet<>();
        Set<Integer> actorIds = new HashSet<>();
        Set<Integer> typeIds = new HashSet<>();
        Set<Integer> nodes = new HashSet<>();
        for (EventRow row : rows) {
            worldIds.add(row.world());
            actorIds.add(row.actor());
            nodes.add(EventIds.node(row.id()));
            if (row.subject() != 0) {
                typeIds.add(row.subject());
            }
            if (row.secondary() != 0) {
                typeIds.add(row.secondary());
            }
        }
        Map<Integer, WorldKey> worlds = dictionaries.worldKeys(connection, sql, worldIds);
        Map<Integer, Actor> actors = dictionaries.actors(connection, sql, actorIds);
        Map<Integer, String> types = dictionaries.typeNames(connection, sql, typeIds);
        Map<Integer, ServerNode> servers = dictionaries.servers(connection, sql, nodes);
        // Another writer may have joined an imported world since the last dictionary miss.
        if (servers.values().stream().anyMatch(ServerNode::imported)) {
            dictionaries.refreshServers(connection, sql);
        }
        List<StoredEvent> out = new ArrayList<>(rows.size());
        for (EventRow row : rows) {
            Optional<Action> action = Action.byCode(row.action());
            if (action.isEmpty()) {
                continue;
            }
            WorldKey world = worlds.get(row.world());
            ServerNode server = servers.get(EventIds.node(row.id()));
            out.add(new StoredEvent(row.id(),
                    server == null ? "#" + EventIds.node(row.id()) : server.name(),
                    world == null ? "#" + row.world() : world.name(),
                    row.position(),
                    actors.getOrDefault(row.actor(), UNKNOWN_ACTOR),
                    action.get(),
                    row.subject() == 0 ? "" : types.getOrDefault(row.subject(), "minecraft:air"),
                    row.secondary() == 0 ? null : types.getOrDefault(row.secondary(), "minecraft:air"),
                    row.amount(),
                    row.rolledBack(),
                    row.data()));
        }
        return out;
    }

    private static int require(@NotNull Map<String, Integer> ids, @NotNull String key, @NotNull String what)
            throws SQLException {
        Integer id = ids.get(key);
        if (id == null) {
            throw new SQLException("the " + what + " dictionary returned no id for " + key);
        }
        return id;
    }
}
