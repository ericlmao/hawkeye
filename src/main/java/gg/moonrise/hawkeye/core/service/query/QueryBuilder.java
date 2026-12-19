package gg.moonrise.hawkeye.core.service.query;

import gg.moonrise.hawkeye.core.service.query.syntax.QueryError;
import gg.moonrise.hawkeye.core.service.query.syntax.QueryParameters;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.moss.spring.SpringComponent;
import java.time.Clock;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * Turns parsed parameters into a {@link LookupQuery} for one sender: a radius becomes a box around
 * them, ages become a time window, {@code s:} is checked against their permission, and without
 * {@code r:} the area is every world, or the command's default radius around the sender when the list
 * names no actor either. {@code w:} narrows the area to its worlds: alone it is those whole worlds, and a
 * radius or {@code r:#world} outside all of them is refused rather than matching nothing.
 */
@SpringComponent
@RequiredArgsConstructor
public final class QueryBuilder {

    private final @NotNull Clock clock;

    /**
     * Builds a query.
     *
     * @param parameters the parsed parameters
     * @param context    the sender and the command's defaults
     * @return the query, or why it cannot be built
     */
    public @NotNull BuildResult build(@NotNull QueryParameters parameters, @NotNull QueryContext context) {
        ServerScope servers = switch (parameters.servers()) {
            case QueryParameters.ServerSpec.Local local -> new ServerScope.Local();
            case QueryParameters.ServerSpec.Named named -> new ServerScope.Named(named.names());
            case QueryParameters.ServerSpec.Network network -> new ServerScope.Network();
        };
        if (!(servers instanceof ServerScope.Local) && !context.networkAllowed()) {
            return invalid(QueryError.Kind.NETWORK_NOT_ALLOWED, "s:");
        }
        Set<String> worlds = parameters.worlds();
        if (servers instanceof ServerScope.Local) {
            Optional<String> unknown = worlds.stream().sorted()
                    .filter(world -> !context.worldExists().test(world))
                    .findFirst();
            if (unknown.isPresent()) {
                return invalid(QueryError.Kind.UNKNOWN_WORLD, unknown.get());
            }
        }
        QueryParameters.RadiusSpec radius = parameters.radius();
        if (radius instanceof QueryParameters.RadiusSpec.Unspecified) {
            boolean aroundTheSender = context.defaultRadius() > 0 && servers instanceof ServerScope.Local
                    && parameters.actors().isEmpty() && worlds.isEmpty();
            radius = aroundTheSender
                    ? new QueryParameters.RadiusSpec.Blocks(context.defaultRadius(), -1)
                    : new QueryParameters.RadiusSpec.Global();
        }
        Area area;
        switch (radius) {
            case QueryParameters.RadiusSpec.Blocks blocks -> {
                if (!(servers instanceof ServerScope.Local)) {
                    return invalid(QueryError.Kind.AREA_WITH_SERVERS, "r:" + blocks.horizontal());
                }
                QueryContext.SenderPosition position = context.position();
                if (position == null) {
                    return invalid(QueryError.Kind.RADIUS_NEEDS_POSITION, "r:" + blocks.horizontal());
                }
                int limit = context.maxRadius();
                if (limit > 0 && (blocks.horizontal() > limit || blocks.vertical() > limit)) {
                    return invalid(QueryError.Kind.RADIUS_TOO_LARGE, Integer.toString(limit));
                }
                if (!worlds.isEmpty() && !worlds.contains(position.world())) {
                    return invalid(QueryError.Kind.AREA_OUTSIDE_WORLDS, position.world());
                }
                area = box(position, blocks);
            }
            case QueryParameters.RadiusSpec.World world -> {
                if (servers instanceof ServerScope.Local && !context.worldExists().test(world.world())) {
                    return invalid(QueryError.Kind.UNKNOWN_WORLD, world.world());
                }
                if (!worlds.isEmpty() && !worlds.contains(world.world())) {
                    return invalid(QueryError.Kind.AREA_OUTSIDE_WORLDS, world.world());
                }
                area = new Area.World(world.world());
            }
            case QueryParameters.RadiusSpec.Global global -> area = everywhere(worlds);
            case QueryParameters.RadiusSpec.Unspecified unspecified -> throw new IllegalStateException("resolved above");
        }
        long now = clock.millis();
        TimeWindow time = switch (parameters.time()) {
            case QueryParameters.TimeSpec.Any any -> TimeWindow.ALL;
            case QueryParameters.TimeSpec.Within within -> TimeWindow.last(now, within.millis());
            case QueryParameters.TimeSpec.Between between ->
                    new TimeWindow(now - between.olderMillis(), now - between.newerMillis());
        };
        LookupQuery query = new LookupQuery(servers, area, time, parameters.actors(), parameters.excludedActors(),
                parameters.actions(), parameters.includedTypes(), parameters.excludedTypes(), RollbackState.ANY,
                parameters.items());
        return new BuildResult.Built(query, parameters);
    }

    /** Every world, or only the worlds of {@code w:}. */
    private static @NotNull Area everywhere(@NotNull Set<String> worlds) {
        return switch (worlds.size()) {
            case 0 -> new Area.Everywhere();
            case 1 -> new Area.World(worlds.iterator().next());
            default -> new Area.Worlds(worlds);
        };
    }

    private static @NotNull Area.Box box(@NotNull QueryContext.SenderPosition position,
            @NotNull QueryParameters.RadiusSpec.Blocks blocks) {
        int r = blocks.horizontal();
        int minY = blocks.vertical() < 0 ? BlockPositions.MIN_Y : position.y() - blocks.vertical();
        int maxY = blocks.vertical() < 0 ? BlockPositions.MAX_Y : position.y() + blocks.vertical();
        return new Area.Box(position.world(), position.x() - r, minY, position.z() - r, position.x() + r, maxY,
                position.z() + r);
    }

    private static @NotNull BuildResult invalid(@NotNull QueryError.Kind kind, @NotNull String value) {
        return new BuildResult.Invalid(new QueryError(kind, value));
    }
}
