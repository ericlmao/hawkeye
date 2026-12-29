package gg.moonrise.hawkeye.core.storage.archive;

import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.migration.DataMigrationRepository;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.Schema;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.actor.ActorKind;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.storage.MigrationProgress;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.DeathPairs;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Writes the victims of player kills logged before kills kept them (schema version 7, {@code data_migration}
 * row {@value Schema#KILL_VICTIMS}). Such a kill holds only the type {@code minecraft:player}; the same death
 * wrote a {@code SNAPSHOT_DEATH} whose actor is the player who died, at the same block within the same moment
 * ({@link DeathPairs}). The kill gets that player as its {@link Payload.EntityInfo} (without a health, which was
 * never kept), as a kill logged now has.
 *
 * <p>The {@link Archiver} runs it on the server holding the archive lease, after packing, for a bounded time
 * per run, so the work spreads over as many runs as it needs and resumes after a restart. First the hot table:
 * its rows are updated in place in one step, and the largest segment id then becomes the bound. Then every
 * segment up to the bound whose header may hold a player kill and a death, oldest id first: its rows are read
 * without a lock, the kills paired with the deaths in the same segment, and a segment with any pair is encoded
 * again with the payloads filled in and replaces the old one ({@link Archive#replace}); a segment a rollback
 * changed meanwhile is read again on the next run. A kill whose death landed in another segment or tier keeps no
 * victim; lookups still name it from the snapshot when they show it.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class KillVictimMigration {

    /** The subject of a kill whose victim was a player. */
    public static final String PLAYER = "minecraft:player";

    /** Segments listed per query. */
    public static final int SEGMENT_PAGE = 16;

    /** Hot rows read per query. */
    public static final int HOT_PAGE = 10_000;

    private final @NotNull Archive archive;
    private final @NotNull EventRepository eventRepository;
    private final @NotNull SegmentRepository segmentRepository;
    private final @NotNull DataMigrationRepository migrations;
    private final @NotNull Clock clock;

    /**
     * What one run did.
     *
     * @param done  whether the migration has finished (or the database has none to do)
     * @param named the kills given a victim in this run
     */
    public record Step(boolean done, int named) {
    }

    /**
     * Works on the migration until it is done or the time is up.
     *
     * @param shard       the shard (its archive lease held)
     * @param untilMillis when to stop starting another segment
     * @return what the run did
     * @throws SQLException when reading or writing fails; the progress saved so far stays
     */
    public @NotNull Step run(@NotNull Shard shard, long untilMillis) throws SQLException {
        Database database = shard.database();
        Sql sql = database.sql();
        Optional<MigrationProgress> found = database.read(connection -> migrations.find(connection, sql,
                Schema.KILL_VICTIMS));
        if (found.isEmpty() || found.get().done()) {
            return new Step(true, 0);
        }
        MigrationProgress progress = found.get();
        Codes codes = codes(shard);
        int named = 0;
        if (progress.phase() == MigrationProgress.Phase.HOT) {
            named += hot(shard, codes);
            long bound = database.read(connection -> segmentRepository.newestSegmentId(connection, sql));
            progress = save(database, new MigrationProgress(MigrationProgress.Phase.SEGMENTS, bound, 0));
        }
        while (progress.phase() == MigrationProgress.Phase.SEGMENTS && clock.millis() < untilMillis) {
            long from = progress.nextSegment();
            long bound = progress.bound();
            List<SegmentRow> page = database.read(connection -> segmentRepository.byIdBetween(connection, sql, from,
                    bound, SEGMENT_PAGE));
            if (page.isEmpty()) {
                progress = save(database, new MigrationProgress(MigrationProgress.Phase.DONE, bound, from));
                log.info("Finished naming the victims of player kills logged before kills kept them");
                break;
            }
            long next = from;
            boolean retry = false;
            for (SegmentRow segment : page) {
                if (clock.millis() >= untilMillis) {
                    break;
                }
                Visit visit = segment(shard, segment, codes);
                if (visit.retry()) {
                    retry = true;
                    break;
                }
                named += visit.named();
                next = segment.id() + 1;
            }
            // Once a page: most segments are only looked at, and looking again after a crash changes nothing.
            if (next > from) {
                progress = save(database, new MigrationProgress(MigrationProgress.Phase.SEGMENTS, bound, next));
            }
            if (retry) {
                return new Step(false, named);
            }
        }
        return new Step(progress.done(), named);
    }

    /**
     * The payloads that name killed players among rows: each kill without a payload paired with a player's
     * death snapshot ({@link DeathPairs}) gets that player as an {@link Payload.EntityInfo}.
     *
     * @param rows   the rows (a segment, or the hot table)
     * @param codes  the action codes and the player type id
     * @param actors the actors of actor ids
     * @return kill id to its new encoded payload
     */
    public static @NotNull Map<Long, byte[]> victims(@NotNull List<EventRow> rows, @NotNull Codes codes,
            @NotNull Function<Set<Integer>, Map<Integer, Actor>> actors) {
        List<DeathPairs.Moment<Place>> kills = new ArrayList<>();
        List<EventRow> deathRows = new ArrayList<>();
        for (EventRow row : rows) {
            if (unnamed(row, codes)) {
                kills.add(new DeathPairs.Moment<>(row.id(), Place.of(row)));
            } else if (row.action() == codes.death()) {
                deathRows.add(row);
            }
        }
        if (kills.isEmpty() || deathRows.isEmpty()) {
            return Map.of();
        }
        Map<Integer, Actor> known = actors.apply(Set.copyOf(deathRows.stream().map(EventRow::actor).toList()));
        Map<Long, Actor> victims = new HashMap<>();
        List<DeathPairs.Moment<Place>> deaths = new ArrayList<>();
        for (EventRow death : deathRows) {
            Actor actor = known.get(death.actor());
            if (actor != null && actor.kind() == ActorKind.PLAYER) {
                victims.put(death.id(), actor);
                deaths.add(new DeathPairs.Moment<>(death.id(), Place.of(death)));
            }
        }
        Map<Long, byte[]> data = new HashMap<>();
        DeathPairs.pair(kills, deaths).forEach((kill, death) -> {
            Actor victim = victims.get(death);
            data.put(kill, PayloadCodec.encode(new Payload.EntityInfo(victim.uuid().orElseThrow(), victim.name(), 0)));
        });
        return data;
    }

    /**
     * The dictionary ids the migration matches on.
     *
     * @param kill       the code of {@link Action#ENTITY_KILL}
     * @param death      the code of {@link Action#SNAPSHOT_DEATH}
     * @param playerType the type id of {@value #PLAYER}
     */
    public record Codes(int kill, int death, int playerType) {
    }

    /** Whether a row is a kill of a player that does not say which. */
    private static boolean unnamed(@NotNull EventRow row, @NotNull Codes codes) {
        return row.action() == codes.kill() && row.subject() == codes.playerType() && row.data() == null;
    }

    /** The hot table's kills, named in place; returns how many. */
    private int hot(@NotNull Shard shard, @NotNull Codes codes) throws SQLException {
        Database database = shard.database();
        Sql sql = database.sql();
        EventFilter filter = filter(Set.of(codes.kill(), codes.death()), Set.of());
        List<EventRow> rows = new ArrayList<>();
        long cursor = 0;
        while (true) {
            long after = cursor;
            List<EventRow> page = database.read(connection -> eventRepository.find(connection, sql, filter, after,
                    HOT_PAGE, false));
            // Only what pairing needs is kept: the kills of mobs are many, and a death snapshot is a whole inventory.
            for (EventRow row : page) {
                if (row.action() == codes.death()) {
                    rows.add(row.withData(null));
                } else if (unnamed(row, codes)) {
                    rows.add(row);
                }
            }
            if (page.size() < HOT_PAGE) {
                break;
            }
            cursor = page.getLast().id();
        }
        Map<Long, byte[]> data = victims(rows, codes, ids -> actors(shard, ids));
        if (data.isEmpty()) {
            return 0;
        }
        return database.transaction(connection -> eventRepository.setData(connection, sql, data));
    }

    /** One segment: replaced with its kills named, left alone, or to be read again later. */
    private @NotNull Visit segment(@NotNull Shard shard, @NotNull SegmentRow segment, @NotNull Codes codes)
            throws SQLException {
        Optional<List<EventRow>> rows;
        try {
            rows = archive.rows(shard, segment, filter(Set.of(codes.kill()), Set.of(codes.playerType())),
                    filter(Set.of(codes.death()), Set.of()));
        } catch (SQLException e) {
            if (gone(shard, segment)) {
                return new Visit(false, 0);
            }
            throw e;
        }
        if (rows.isEmpty()) {
            return new Visit(false, 0);
        }
        Map<Long, byte[]> data = victims(rows.get(), codes, ids -> actors(shard, ids));
        if (data.isEmpty()) {
            return new Visit(false, 0);
        }
        List<EventRow> named = rows.get().stream()
                .map(row -> data.containsKey(row.id()) ? row.withData(data.get(row.id())) : row).toList();
        if (archive.replace(shard, segment, named)) {
            return new Visit(false, data.size());
        }
        return gone(shard, segment) ? new Visit(false, 0) : new Visit(true, 0);
    }

    private boolean gone(@NotNull Shard shard, @NotNull SegmentRow segment) throws SQLException {
        Sql sql = shard.database().sql();
        return shard.database().read(connection -> segmentRepository.rows(connection, sql, List.of(segment.id())))
                .isEmpty();
    }

    private @NotNull Codes codes(@NotNull Shard shard) throws SQLException {
        Sql sql = shard.database().sql();
        int player = shard.database().read(connection -> shard.dictionaries().internTypes(connection, sql,
                List.of(PLAYER))).get(PLAYER);
        return new Codes(Action.ENTITY_KILL.code(), Action.SNAPSHOT_DEATH.code(), player);
    }

    private static @NotNull Map<Integer, Actor> actors(@NotNull Shard shard, @NotNull Set<Integer> ids) {
        Sql sql = shard.database().sql();
        try {
            return shard.database().read(connection -> shard.dictionaries().actors(connection, sql, ids));
        } catch (SQLException e) {
            throw new IllegalStateException("could not read the actors of death snapshots: " + e.getMessage(), e);
        }
    }

    private @NotNull MigrationProgress save(@NotNull Database database, @NotNull MigrationProgress progress)
            throws SQLException {
        database.transaction(connection -> {
            migrations.save(connection, database.sql(), Schema.KILL_VICTIMS, progress);
            return null;
        });
        return progress;
    }

    private static @NotNull EventFilter filter(@NotNull Set<Integer> actions, @NotNull Set<Integer> types) {
        return new EventFilter(0, Long.MAX_VALUE, Set.of(), List.of(), EventFilter.Bounds.NONE, Set.of(), Set.of(),
                Set.of(), actions, types, Set.of(), RollbackState.ANY);
    }

    /** Where a row happened, as far as pairing goes (a shard's world ids are its own). */
    private record Place(int world, long position) {

        private static @NotNull Place of(@NotNull EventRow row) {
            return new Place(row.world(), row.position());
        }
    }

    /**
     * What a segment visit did.
     *
     * @param retry whether the segment changed meanwhile and is read again on the next run
     * @param named the kills named
     */
    private record Visit(boolean retry, int named) {
    }
}
