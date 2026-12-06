package gg.moonrise.hawkeye.util.event;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jetbrains.annotations.NotNull;

/**
 * Pairs player kills that do not say who died with the death snapshots that do. A player's death writes
 * both: the kill (subject {@code minecraft:player}, by the killer) and a {@code SNAPSHOT_DEATH} whose actor
 * is the player who died, at the same block within the same moment. Each kill, in the order given, takes
 * the death at the same place nearest in time within {@link #WINDOW_MILLIS} that no earlier kill took.
 */
public final class DeathPairs {

    /** How far apart in time a kill and its death snapshot may be. */
    public static final long WINDOW_MILLIS = 1_000;

    private DeathPairs() {
    }

    /**
     * An event at a place.
     *
     * @param id    the event id (it holds the time)
     * @param place where it happened: any value that is equal for the same world and block (and server)
     * @param <P>   the place type
     */
    public record Moment<P>(long id, @NotNull P place) {

        private long millis() {
            return EventIds.epochMillis(id);
        }
    }

    /**
     * Pairs kills with deaths.
     *
     * @param kills  the kills to name, in the order they choose
     * @param deaths the death snapshots of players
     * @param <P>    the place type
     * @return kill id to death id, for the kills that found one
     */
    public static <P> @NotNull Map<Long, Long> pair(@NotNull List<Moment<P>> kills, @NotNull List<Moment<P>> deaths) {
        Map<P, List<Moment<P>>> byPlace = new HashMap<>();
        deaths.forEach(death -> byPlace.computeIfAbsent(death.place(), place -> new ArrayList<>()).add(death));
        Set<Long> taken = new HashSet<>();
        Map<Long, Long> pairs = new HashMap<>();
        for (Moment<P> kill : kills) {
            Optional<Moment<P>> death = byPlace.getOrDefault(kill.place(), List.of()).stream()
                    .filter(candidate -> !taken.contains(candidate.id())
                            && Math.abs(candidate.millis() - kill.millis()) <= WINDOW_MILLIS)
                    .min(Comparator.comparingLong(candidate -> Math.abs(candidate.millis() - kill.millis())));
            death.ifPresent(found -> {
                taken.add(found.id());
                pairs.put(kill.id(), found.id());
            });
        }
        return pairs;
    }
}
