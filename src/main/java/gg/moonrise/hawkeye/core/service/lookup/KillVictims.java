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
import gg.moonrise.moss.spring.SpringComponent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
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
 * {@link #WINDOW_MILLIS} and gives the kill the nearest one's player as a {@link Payload.EntityInfo}, for
 * showing only: nothing is written back. A snapshot names at most one kill. A kill without a match, or whose
 * lookup failed, is shown as it was.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class KillVictims {

    /** The subject of a kill whose victim was a player. */
    public static final String PLAYER = "minecraft:player";

    /** How far apart in time a kill and its death snapshot may be. */
    public static final long WINDOW_MILLIS = 1_000;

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
        Map<Long, CompletableFuture<List<StoredEvent>>> deaths = new LinkedHashMap<>();
        for (StoredEvent event : events) {
            if (unnamed(event)) {
                deaths.put(event.id(), deathsNear(servers, event));
            }
        }
        if (deaths.isEmpty()) {
            return CompletableFuture.completedFuture(events);
        }
        return CompletableFuture.allOf(deaths.values().toArray(new CompletableFuture<?>[0]))
                .thenApply(done -> {
                    Map<Long, List<StoredEvent>> found = new LinkedHashMap<>();
                    deaths.forEach((id, future) -> found.put(id, future.join()));
                    return match(events, found);
                });
    }

    /**
     * Pairs kills with death snapshots: each kill, in page order, takes the snapshot nearest in time that no
     * earlier kill took.
     *
     * @param events the events of a page
     * @param deaths per kill id, the death snapshots found near it
     * @return the events, the matched kills with a victim payload
     */
    public static @NotNull List<StoredEvent> match(@NotNull List<StoredEvent> events,
            @NotNull Map<Long, List<StoredEvent>> deaths) {
        Set<Long> taken = new HashSet<>();
        List<StoredEvent> named = new ArrayList<>(events.size());
        for (StoredEvent event : events) {
            Optional<StoredEvent> death = deaths.getOrDefault(event.id(), List.of()).stream()
                    .filter(candidate -> !taken.contains(candidate.id()) && belongsTo(event, candidate))
                    .min(Comparator.comparingLong(candidate -> Math.abs(candidate.epochMillis()
                            - event.epochMillis())));
            death.ifPresent(found -> taken.add(found.id()));
            named.add(death.map(found -> withVictim(event, found.actor())).orElse(event));
        }
        return named;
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
                new TimeWindow(at - WINDOW_MILLIS, at + WINDOW_MILLIS), Set.of(), Set.of(),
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

    private static boolean belongsTo(@NotNull StoredEvent kill, @NotNull StoredEvent death) {
        return death.action() == Action.SNAPSHOT_DEATH && death.actor().kind() == ActorKind.PLAYER
                && death.server().equals(kill.server()) && death.world().equals(kill.world())
                && death.position() == kill.position()
                && Math.abs(death.epochMillis() - kill.epochMillis()) <= WINDOW_MILLIS;
    }

    private static @NotNull StoredEvent withVictim(@NotNull StoredEvent kill, @NotNull Actor victim) {
        byte[] data = PayloadCodec.encode(new Payload.EntityInfo(victim.uuid().orElseThrow(), victim.name(), 0));
        return new StoredEvent(kill.id(), kill.server(), kill.world(), kill.position(), kill.actor(), kill.action(),
                kill.subject(), kill.secondary(), kill.amount(), kill.rolledBack(), data);
    }
}
