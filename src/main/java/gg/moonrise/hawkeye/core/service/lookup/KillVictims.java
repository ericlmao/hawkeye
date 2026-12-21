package gg.moonrise.hawkeye.core.service.lookup;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.actor.ActorKind;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.DeathPairs;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * Names the victims of player kills logged before kills kept them. Such a kill holds only the type
 * {@code minecraft:player}, but the same death wrote a {@link Action#SNAPSHOT_DEATH} whose actor is the
 * player who died, at the same block and within the same moment ({@code logging.death-snapshots}, on by
 * default). For each such kill on a page this looks up the death snapshots at its block within
 * {@link DeathPairs#WINDOW_MILLIS} and gives the kill the nearest one's player as a {@link Payload.EntityInfo}, for
 * showing only: nothing is written back. A snapshot names at most one kill. A kill without a match, or whose
 * lookup failed, is shown as it was. The data migration of schema version 7 ({@code KillVictimMigration}) writes
 * these victims into the stored kills; this covers the kills it has not reached yet and those whose death it could
 * not see (in another segment).
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class KillVictims {

    /** The subject of a kill whose victim was a player. */
    public static final String PLAYER = "minecraft:player";

    /** The most death snapshots read for one kill: players dying together on one block. */
    public static final int CANDIDATES = 8;

    private final @NotNull LookupService lookupService;

    /**
     * Gives the unnamed player kills among events their victims, where a death snapshot tells.
     *
     * @param servers the servers the events were looked up on
     * @param events  the events of a page, newest first
     * @return the same events in the same order, the matched kills with a victim payload; never fails
     */
    public @NotNull CompletableFuture<List<StoredEvent>> name(@NotNull ServerScope servers,
            @NotNull List<StoredEvent> events) {
        Map<StoredEvent, CompletableFuture<List<StoredEvent>>> deaths = new LinkedHashMap<>();
        for (StoredEvent event : events) {
            if (unnamed(event)) {
                deaths.put(event, deathsNear(servers, event));
            }
        }
        if (deaths.isEmpty()) {
            return CompletableFuture.completedFuture(events);
        }
        return CompletableFuture.allOf(deaths.values().toArray(new CompletableFuture<?>[0]))
                .thenApply(done -> {
                    Map<Long, List<StoredEvent>> found = new LinkedHashMap<>();
                    deaths.forEach((kill, future) -> found.computeIfAbsent(kill.id(), ignored -> new ArrayList<>())
                            .addAll(future.join()));
                    return match(events, found);
                });
    }

    /**
     * Pairs kills with death snapshots ({@link DeathPairs}): each kill, in page order, takes the player's death
     * snapshot at its block on its server nearest in time that no earlier kill took.
     *
     * @param events the events of a page
     * @param deaths per kill id, the death snapshots found near it
     * @return the events, the matched kills with a victim payload
     */
    public static @NotNull List<StoredEvent> match(@NotNull List<StoredEvent> events,
            @NotNull Map<Long, List<StoredEvent>> deaths) {
        // The same numeric kill or snapshot id may occur once per shard.
        Map<String, List<StoredEvent>> groups = new LinkedHashMap<>();
        for (StoredEvent event : events) {
            if (unnamed(event) && deaths.containsKey(event.id())) {
                groups.computeIfAbsent(event.server(), ignored -> new ArrayList<>()).add(event);
            }
        }
        Map<StoredEvent, StoredEvent> named = new HashMap<>();
        groups.forEach((server, kills) -> {
            Map<Long, StoredEvent> byId = new HashMap<>();
            List<DeathPairs.Moment<Place>> candidates = new ArrayList<>();
            kills.stream().flatMap(kill -> deaths.get(kill.id()).stream())
                    .filter(death -> server.equals(death.server()) && death.action() == Action.SNAPSHOT_DEATH
                            && death.actor().kind() == ActorKind.PLAYER)
                    .filter(death -> byId.putIfAbsent(death.id(), death) == null)
                    .forEach(death -> candidates.add(new DeathPairs.Moment<>(death.id(), Place.of(death))));
            Map<Long, Long> pairs = DeathPairs.pair(kills.stream()
                    .map(kill -> new DeathPairs.Moment<>(kill.id(), Place.of(kill))).toList(), candidates);
            for (StoredEvent kill : kills) {
                Optional.ofNullable(pairs.get(kill.id()))
                        .ifPresent(id -> named.put(kill, withVictim(kill, byId.get(id).actor())));
            }
        });
        return events.stream().map(event -> named.getOrDefault(event, event)).toList();
    }

    /**
     * Whether an event is a player kill that does not say who died.
     *
     * @param event the event
     * @return {@code true} for a player kill without a payload
     */
    public static boolean unnamed(@NotNull StoredEvent event) {
        return event.action() == Action.ENTITY_KILL && event.subject().equals(PLAYER) && event.data() == null;
    }

    private @NotNull CompletableFuture<List<StoredEvent>> deathsNear(@NotNull ServerScope servers,
            @NotNull StoredEvent kill) {
        long at = kill.epochMillis();
        LookupQuery query = new LookupQuery(servers, new Area.Block(kill.world(), kill.x(), kill.y(), kill.z()),
                new TimeWindow(at - DeathPairs.WINDOW_MILLIS, at + DeathPairs.WINDOW_MILLIS), Set.of(), Set.of(),
                Set.of(Action.SNAPSHOT_DEATH), Set.of(), Set.of(), RollbackState.ANY);
        return lookupService.page(query, 0, CANDIDATES).handle((outcome, error) -> {
            if (outcome instanceof LookupOutcome.Page page) {
                return page.events();
            }
            log.debug("Could not look up the death snapshots of kill {}: {}", kill.id(), error != null ? error
                    : outcome);
            return List.of();
        });
    }

    /** Where an event happened, as far as pairing goes: the server, the world and the block. */
    private record Place(@NotNull String server, @NotNull String world, long position) {

        private static @NotNull Place of(@NotNull StoredEvent event) {
            return new Place(event.server(), event.world(), event.position());
        }
    }

    private static @NotNull StoredEvent withVictim(@NotNull StoredEvent kill, @NotNull Actor victim) {
        byte[] data = PayloadCodec.encode(new Payload.EntityInfo(victim.uuid().orElseThrow(), victim.name(), 0));
        return new StoredEvent(kill.id(), kill.server(), kill.world(), kill.position(), kill.actor(), kill.action(),
                kill.subject(), kill.secondary(), kill.amount(), kill.rolledBack(), data);
    }
}
