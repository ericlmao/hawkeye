package gg.moonrise.hawkeye.core.service.query;

import gg.moonrise.hawkeye.core.service.query.syntax.QueryError;
import gg.moonrise.hawkeye.core.service.query.syntax.QueryFlag;
import gg.moonrise.hawkeye.core.service.query.syntax.QueryParameters;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.action.ActionFamily;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.LookupOrder;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.moss.spring.SpringComponent;
import java.time.Clock;
import java.util.EnumSet;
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
 *
 * <p>Coordinates ({@code at:}, {@code r:N@x,y,z}, {@code box:}) lie in the one world of {@code w:}, else in the
 * sender's; the console must name one. {@code cr:} is whole chunks, top to bottom, and {@code #worldedit} the
 * sender's cuboid selection. Every box but {@code r:} (which has its own check) is refused when a horizontal side
 * is longer than the side of {@code r:} at the sender's largest radius. The actions read are {@code a:} less
 * {@code a:!...}, kept to what {@code text:}, {@code ct:} and {@code custom:no} can match; a filter that leaves
 * none is refused, never widened.
 */
@SpringComponent
@RequiredArgsConstructor
public final class QueryBuilder {

    /** What a text search can match: chat messages and commands. */
    private static final Set<Action> TEXT_ACTIONS = EnumSet.of(Action.CHAT, Action.COMMAND);

    /** What a container type can match: transactions at container blocks. */
    private static final Set<Action> CONTAINER_ACTIONS = EnumSet.of(Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW);

    /** What a search for plain items can match: the actions that move one item (a plain stack has no payload). */
    private static final Set<Action> ITEM_MOVES = itemMoves();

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
        Optional<QueryParameters.Coordinates> anchor = parameters.anchor();
        if (radius instanceof QueryParameters.RadiusSpec.Unspecified && anchor.isEmpty()) {
            boolean aroundTheSender = context.defaultRadius() > 0 && servers instanceof ServerScope.Local
                    && parameters.actors().isEmpty() && worlds.isEmpty();
            radius = aroundTheSender
                    ? new QueryParameters.RadiusSpec.Blocks(context.defaultRadius(), -1)
                    : new QueryParameters.RadiusSpec.Global();
        }
        AreaResult area = switch (radius) {
            case QueryParameters.RadiusSpec.World world -> {
                if (servers instanceof ServerScope.Local && !context.worldExists().test(world.world())) {
                    yield refused(QueryError.Kind.UNKNOWN_WORLD, world.world());
                }
                if (!worlds.isEmpty() && !worlds.contains(world.world())) {
                    yield refused(QueryError.Kind.AREA_OUTSIDE_WORLDS, world.world());
                }
                yield placed(new Area.World(world.world()));
            }
            case QueryParameters.RadiusSpec.Global global -> placed(everywhere(worlds));
            default -> !(servers instanceof ServerScope.Local)
                    ? refused(QueryError.Kind.AREA_WITH_SERVERS, areaToken(radius, anchor))
                    : localArea(radius, anchor, worlds, context);
        };
        if (area instanceof AreaResult.Refused refused) {
            return new BuildResult.Invalid(refused.error());
        }
        AreaResult.Placed placed = (AreaResult.Placed) area;
        Actions actions = actions(parameters);
        if (!actions.emptiedBy().isEmpty()) {
            return invalid(QueryError.Kind.NO_ACTIONS_LEFT, actions.emptiedBy());
        }
        long now = clock.millis();
        TimeWindow time = switch (parameters.time()) {
            case QueryParameters.TimeSpec.Any any -> TimeWindow.ALL;
            case QueryParameters.TimeSpec.Within within -> TimeWindow.last(now, within.millis());
            case QueryParameters.TimeSpec.Between between ->
                    new TimeWindow(now - between.olderMillis(), now - between.newerMillis());
        };
        LookupOrder order = parameters.has(QueryFlag.OLDEST) ? LookupOrder.OLDEST_FIRST : LookupOrder.NEWEST_FIRST;
        LookupQuery query = new LookupQuery(servers, placed.area(), time, parameters.actors(),
                parameters.excludedActors(), actions.kept(), parameters.includedTypes(), parameters.excludedTypes(),
                RollbackState.ANY, parameters.items(), parameters.text(), parameters.containers(), order);
        return new BuildResult.Built(query, parameters);
    }

    /**
     * An area on this server around the sender, at coordinates, or from a selection: refused beyond the sender's
     * limit, without a world to put coordinates in, or outside {@code w:}.
     */
    private static @NotNull AreaResult localArea(@NotNull QueryParameters.RadiusSpec radius,
            @NotNull Optional<QueryParameters.Coordinates> anchor, @NotNull Set<String> worlds,
            @NotNull QueryContext context) {
        int limit = context.maxRadius();
        if (radius instanceof QueryParameters.RadiusSpec.Selection) {
            return switch (context.selection().get()) {
                case WorldSelection.Unavailable unavailable -> refused(QueryError.Kind.WORLDEDIT_MISSING,
                        QueryFlag.WORLDEDIT.token());
                case WorldSelection.None none -> refused(QueryError.Kind.NO_SELECTION, QueryFlag.WORLDEDIT.token());
                case WorldSelection.NotCuboid shape -> refused(QueryError.Kind.SELECTION_NOT_CUBOID, shape.shape());
                case WorldSelection.Cuboid cuboid -> within(new Area.Box(cuboid.world(), cuboid.minX(), cuboid.minY(),
                        cuboid.minZ(), cuboid.maxX(), cuboid.maxY(), cuboid.maxZ()), worlds, limit);
            };
        }
        QueryContext.SenderPosition position = context.position();
        String name;
        if (anchor.isEmpty() && !(radius instanceof QueryParameters.RadiusSpec.Corners)) {
            // Around the sender.
            if (position == null) {
                return refused(QueryError.Kind.RADIUS_NEEDS_POSITION, areaToken(radius, anchor));
            }
            anchor = Optional.of(new QueryParameters.Coordinates(position.x(), position.y(), position.z()));
            name = position.world();
        } else {
            // At coordinates: in the one world of w:, else the sender's.
            Optional<String> world = worlds.size() == 1 ? Optional.of(worlds.iterator().next())
                    : Optional.ofNullable(position).map(QueryContext.SenderPosition::world);
            if (world.isEmpty()) {
                return refused(QueryError.Kind.COORDINATES_NEED_WORLD, areaToken(radius, anchor));
            }
            name = world.get();
        }
        if (!worlds.isEmpty() && !worlds.contains(name)) {
            return refused(QueryError.Kind.AREA_OUTSIDE_WORLDS, name);
        }
        if (!context.worldExists().test(name)) {
            return refused(QueryError.Kind.UNKNOWN_WORLD, name);
        }
        return switch (radius) {
            case QueryParameters.RadiusSpec.Blocks blocks -> {
                if (limit > 0 && (blocks.horizontal() > limit || blocks.vertical() > limit)) {
                    yield refused(QueryError.Kind.RADIUS_TOO_LARGE, Integer.toString(limit));
                }
                yield placed(box(name, anchor.orElseThrow(), blocks));
            }
            case QueryParameters.RadiusSpec.Chunks chunks -> {
                QueryParameters.Coordinates centre = anchor.orElseThrow();
                int chunkX = centre.x() >> 4;
                int chunkZ = centre.z() >> 4;
                Area.Box box = new Area.Box(name, (chunkX - chunks.chunks()) << 4, BlockPositions.MIN_Y,
                        (chunkZ - chunks.chunks()) << 4, ((chunkX + chunks.chunks()) << 4) + 15, BlockPositions.MAX_Y,
                        ((chunkZ + chunks.chunks()) << 4) + 15);
                yield within(box, worlds, limit);
            }
            case QueryParameters.RadiusSpec.Corners corners -> within(new Area.Box(name,
                    Math.min(corners.from().x(), corners.to().x()), Math.min(corners.from().y(), corners.to().y()),
                    Math.min(corners.from().z(), corners.to().z()), Math.max(corners.from().x(), corners.to().x()),
                    Math.max(corners.from().y(), corners.to().y()), Math.max(corners.from().z(), corners.to().z())),
                    worlds, limit);
            case QueryParameters.RadiusSpec.Unspecified unspecified -> {
                QueryParameters.Coordinates point = anchor.orElseThrow();
                yield placed(new Area.Block(name, point.x(), point.y(), point.z()));
            }
            case QueryParameters.RadiusSpec.World world1 -> throw new IllegalStateException("not a local area");
            case QueryParameters.RadiusSpec.Global global -> throw new IllegalStateException("not a local area");
            case QueryParameters.RadiusSpec.Selection selection -> throw new IllegalStateException("read above");
        };
    }

    private static @NotNull Set<Action> itemMoves() {
        Set<Action> moves = EnumSet.noneOf(Action.class);
        moves.addAll(Set.of(Action.of(ActionFamily.CONTAINER)));
        moves.addAll(Set.of(Action.of(ActionFamily.ITEM)));
        return moves;
    }

    /** Every world, or only the worlds of {@code w:}. */
    private static @NotNull Area everywhere(@NotNull Set<String> worlds) {
        return switch (worlds.size()) {
            case 0 -> new Area.Everywhere();
            case 1 -> new Area.World(worlds.iterator().next());
            default -> new Area.Worlds(worlds);
        };
    }

    private static @NotNull Area.Box box(@NotNull String world, @NotNull QueryParameters.Coordinates centre,
            @NotNull QueryParameters.RadiusSpec.Blocks blocks) {
        int r = blocks.horizontal();
        int minY = blocks.vertical() < 0 ? BlockPositions.MIN_Y : centre.y() - blocks.vertical();
        int maxY = blocks.vertical() < 0 ? BlockPositions.MAX_Y : centre.y() + blocks.vertical();
        return new Area.Box(world, centre.x() - r, minY, centre.z() - r, centre.x() + r, maxY, centre.z() + r);
    }

    /**
     * A box from coordinates, a chunk radius or a selection: refused when a horizontal side is longer than the
     * sender's largest radius allows ({@code 2 * limit + 1}, the side of {@code r:limit}) or its world is outside
     * {@code w:}. Its height is not limited, as {@code r:N} reaches from the bottom of the world to the top.
     */
    private static @NotNull AreaResult within(@NotNull Area.Box box, @NotNull Set<String> worlds, int limit) {
        long side = 2L * limit + 1;
        if (limit > 0 && ((long) box.maxX() - box.minX() + 1 > side || (long) box.maxZ() - box.minZ() + 1 > side)) {
            return refused(QueryError.Kind.RADIUS_TOO_LARGE, Integer.toString(limit));
        }
        if (!worlds.isEmpty() && !worlds.contains(box.world())) {
            return refused(QueryError.Kind.AREA_OUTSIDE_WORLDS, box.world());
        }
        return placed(box);
    }

    /** The parameter that set an area, for messages: {@code r:10}, {@code cr:2}, {@code box:} ... */
    private static @NotNull String areaToken(@NotNull QueryParameters.RadiusSpec radius,
            @NotNull Optional<QueryParameters.Coordinates> anchor) {
        return switch (radius) {
            case QueryParameters.RadiusSpec.Blocks blocks -> "r:" + blocks.horizontal();
            case QueryParameters.RadiusSpec.Chunks chunks -> "cr:" + chunks.chunks();
            case QueryParameters.RadiusSpec.Corners corners -> "box:";
            case QueryParameters.RadiusSpec.Selection selection -> QueryFlag.WORLDEDIT.token();
            case QueryParameters.RadiusSpec.World world -> "r:#" + world.world();
            case QueryParameters.RadiusSpec.Global global -> "r:all";
            case QueryParameters.RadiusSpec.Unspecified unspecified -> anchor.isPresent() ? "at:" : "r:";
        };
    }

    /**
     * The actions to read: {@code a:} (all when empty) less {@code a:!...}, kept to what {@code text:} (chat and
     * commands), {@code ct:} (container transactions) and {@code custom:no} (moved items) can match. Without any
     * of those the {@code a:} set is kept as it is, so an empty one still means every action.
     */
    private static @NotNull Actions actions(@NotNull QueryParameters parameters) {
        boolean textSearch = !parameters.text().isEmpty();
        boolean containerTypes = !parameters.containers().isEmpty();
        boolean plainItems = parameters.items().custom() == ItemSearch.Custom.WITHOUT;
        if (parameters.excludedActions().isEmpty() && !textSearch && !containerTypes && !plainItems) {
            return new Actions(parameters.actions(), "");
        }
        Set<Action> kept = parameters.actions().isEmpty() ? EnumSet.allOf(Action.class)
                : EnumSet.copyOf(parameters.actions());
        kept.removeAll(parameters.excludedActions());
        if (kept.isEmpty()) {
            return new Actions(kept, "a:");
        }
        if (textSearch && !narrow(kept, TEXT_ACTIONS)) {
            return new Actions(kept, "text:");
        }
        if (containerTypes && !narrow(kept, CONTAINER_ACTIONS)) {
            return new Actions(kept, "ct:");
        }
        if (plainItems && !narrow(kept, ITEM_MOVES)) {
            return new Actions(kept, "custom:no");
        }
        return new Actions(kept, "");
    }

    /** Keeps only the allowed actions; {@code false} when none is left. */
    private static boolean narrow(@NotNull Set<Action> actions, @NotNull Set<Action> allowed) {
        actions.retainAll(allowed);
        return !actions.isEmpty();
    }

    private static @NotNull AreaResult placed(@NotNull Area area) {
        return new AreaResult.Placed(area);
    }

    private static @NotNull AreaResult refused(@NotNull QueryError.Kind kind, @NotNull String value) {
        return new AreaResult.Refused(new QueryError(kind, value));
    }

    private static @NotNull BuildResult invalid(@NotNull QueryError.Kind kind, @NotNull String value) {
        return new BuildResult.Invalid(new QueryError(kind, value));
    }

    /**
     * The actions a query reads.
     *
     * @param kept      the actions (empty for every action when nothing narrowed them)
     * @param emptiedBy the parameter that left no action, or {@code ""}
     */
    private record Actions(@NotNull Set<Action> kept, @NotNull String emptiedBy) {
    }

    /** Where a query reads, or why the sender cannot read there. */
    private sealed interface AreaResult {

        /**
         * The area.
         *
         * @param area where
         */
        record Placed(@NotNull Area area) implements AreaResult {
        }

        /**
         * Refused.
         *
         * @param error why
         */
        record Refused(@NotNull QueryError error) implements AreaResult {
        }
    }
}
