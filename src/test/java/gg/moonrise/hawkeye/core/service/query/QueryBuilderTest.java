package gg.moonrise.hawkeye.core.service.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import gg.moonrise.hawkeye.core.service.query.catalog.FakeTypeCatalog;
import gg.moonrise.hawkeye.core.service.query.syntax.ParseResult;
import gg.moonrise.hawkeye.core.service.query.syntax.QueryError;
import gg.moonrise.hawkeye.core.service.query.syntax.QueryParameters;
import gg.moonrise.hawkeye.core.service.query.syntax.QuerySyntax;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupOrder;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

public class QueryBuilderTest {

    private static final long NOW = 1_800_000_000_000L;
    private static final QueryContext.SenderPosition HERE = new QueryContext.SenderPosition("world", 100, 64, -50);

    private final QuerySyntax syntax = new QuerySyntax(new FakeTypeCatalog());
    private final QueryBuilder builder = new QueryBuilder(Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));

    @Test
    public void aRadiusIsABoxAroundTheSender() {
        LookupQuery query = built("r:10x3", player(0, 0));
        assertEquals(new Area.Box("world", 90, 61, -60, 110, 67, -40), query.area());
        LookupQuery fullHeight = built("r:5", player(0, 0));
        assertEquals(new Area.Box("world", 95, BlockPositions.MIN_Y, -55, 105, BlockPositions.MAX_Y, -45),
                fullHeight.area());
    }

    @Test
    public void withoutARadiusTheCommandDefaultAppliesOnlyWhenNoActorIsNamed() {
        assertEquals(new Area.Box("world", 90, BlockPositions.MIN_Y, -60, 110, BlockPositions.MAX_Y, -40),
                built("t:1h e:steve", player(10, 0)).area());
        assertEquals(new Area.Everywhere(), built("u:alex", player(10, 0)).area());
        assertEquals(new Area.Everywhere(), built("t:1h", player(0, 0)).area());
        assertEquals(new Area.Everywhere(), built("t:1h", console()).area());
        assertEquals(new Area.World("world"), built("w:world", player(10, 0)).area(), "w: names the area");
    }

    @Test
    public void worldsNarrowTheArea() {
        assertEquals(new Area.Worlds(Set.of("world", "nether")), built("w:world,nether", console()).area());
        assertEquals(new Area.Worlds(Set.of("world", "nether")), built("r:all w:world,nether", console()).area());
        assertEquals(new Area.World("nether"), built("r:#nether w:world,nether", console()).area());
        assertEquals(new Area.Box("world", 95, BlockPositions.MIN_Y, -55, 105, BlockPositions.MAX_Y, -45),
                built("r:5 w:world,nether", network()).area());
        assertError("r:5 w:nether", network(), QueryError.Kind.AREA_OUTSIDE_WORLDS);
        assertError("r:#end w:world", console(), QueryError.Kind.AREA_OUTSIDE_WORLDS);
        assertError("w:world,nowhere", player(0, 0), QueryError.Kind.UNKNOWN_WORLD);
        assertEquals(new Area.World("elsewhere"),
                built("s:creative w:elsewhere", new QueryContext(HERE, true, 0, 0, world -> false)).area(),
                "other servers' worlds are not checked here");
    }

    @Test
    public void agesBecomeATimeWindow() {
        assertEquals(new TimeWindow(NOW - 3_600_000, NOW), built("t:1h", console()).time());
        assertEquals(new TimeWindow(NOW - 7_200_000, NOW - 3_600_000), built("t:2h-1h", console()).time());
        assertEquals(TimeWindow.ALL, built("", console()).time());
    }

    @Test
    public void serversNeedThePermissionAndNoRadius() {
        assertEquals(new ServerScope.Network(), built("s:#network", network()).servers());
        assertError("s:#network", player(0, 0), QueryError.Kind.NETWORK_NOT_ALLOWED);
        assertError("s:creative r:10", network(), QueryError.Kind.AREA_WITH_SERVERS);
        assertEquals(new Area.Everywhere(), built("s:creative", new QueryContext(HERE, true, 10, 0, w -> true)).area());
    }

    @Test
    public void refusesWhatTheSenderCannotDo() {
        assertError("r:500", player(0, 100), QueryError.Kind.RADIUS_TOO_LARGE);
        assertError("r:5", console(), QueryError.Kind.RADIUS_NEEDS_POSITION);
        assertError("r:#nowhere", player(0, 0), QueryError.Kind.UNKNOWN_WORLD);
    }

    @Test
    public void coordinatesPlaceAPointABoxOrChunksInTheSendersOrTheNamedWorld() {
        assertEquals(new Area.Block("world", 1, 2, 3), built("at:1,2,3", player(10, 0)).area(),
                "a point, not the default radius");
        assertEquals(new Area.Box("world", -15, 62, 5, 5, 66, 25), built("r:10x2@-5,64,15", player(0, 0)).area());
        assertEquals(new Area.Box("nether", -10, 0, -10, 10, 70, 10),
                built("box:10,70,-10,-10,0,10 w:nether", console()).area(), "any corner order; the console with w:");
        assertEquals(new Area.Box("world", 80, BlockPositions.MIN_Y, -80, 127, BlockPositions.MAX_Y, -33),
                built("cr:1", player(0, 0)).area(), "whole chunks around the sender's chunk (6, -4)");
        assertEquals(new Area.Box("world", -32, BlockPositions.MIN_Y, -16, 15, BlockPositions.MAX_Y, 31),
                built("cr:1 at:-1,0,0", player(0, 0)).area());
        assertError("at:1,2,3", console(), QueryError.Kind.COORDINATES_NEED_WORLD);
        assertError("box:0,0,0,1,1,1 w:world,nether", console(), QueryError.Kind.COORDINATES_NEED_WORLD);
        assertError("at:1,2,3 w:nether", player(0, 0), QueryError.Kind.UNKNOWN_WORLD);
        assertError("cr:1", console(), QueryError.Kind.RADIUS_NEEDS_POSITION);
        assertError("at:1,2,3 s:creative", network(), QueryError.Kind.AREA_WITH_SERVERS);
    }

    @Test
    public void everyAreaKeepsToTheSendersLargestRadius() {
        assertEquals(new Area.Box("world", 0, -64, 0, 20, 300, 20),
                built("box:0,-64,0,20,300,20", player(0, 10)).area(), "a side of 2 * 10 + 1, any height");
        assertError("box:0,0,0,21,0,0", player(0, 10), QueryError.Kind.RADIUS_TOO_LARGE);
        assertError("cr:1", player(0, 10), QueryError.Kind.RADIUS_TOO_LARGE);
        assertError("r:11@0,0,0", player(0, 10), QueryError.Kind.RADIUS_TOO_LARGE);
        assertError("#we", selecting(new WorldSelection.Cuboid("world", 0, 0, 0, 40, 10, 0)),
                QueryError.Kind.RADIUS_TOO_LARGE);
    }

    @Test
    public void aWorldEditSelectionIsReadOnlyAsACuboid() {
        assertEquals(new Area.Box("world", -3, 10, 4, 3, 20, 9),
                built("#worldedit", selecting(new WorldSelection.Cuboid("world", -3, 10, 4, 3, 20, 9))).area());
        assertError("#we", player(0, 0), QueryError.Kind.WORLDEDIT_MISSING);
        assertError("#we", selecting(new WorldSelection.None()), QueryError.Kind.NO_SELECTION);
        assertError("#we", selecting(new WorldSelection.NotCuboid("polygon")), QueryError.Kind.SELECTION_NOT_CUBOID);
        assertError("#we w:nether", selecting(new WorldSelection.Cuboid("world", 0, 0, 0, 1, 1, 1)),
                QueryError.Kind.AREA_OUTSIDE_WORLDS);
    }

    @Test
    public void exclusionsAndTypedSearchesNarrowTheActionsAndNeverLeaveNone() {
        assertEquals(Set.of(), built("u:alex", console()).actions(), "no narrowing keeps every action");
        Set<Action> withoutChat = EnumSet.allOf(Action.class);
        withoutChat.remove(Action.CHAT);
        assertEquals(withoutChat, built("a:!chat", console()).actions());
        assertEquals(Set.of(Action.COMMAND), built("text:spawn a:!chat", console()).actions());
        assertEquals(Set.of(Action.CONTAINER_WITHDRAW), built("ct:chest a:-container", console()).actions());
        assertEquals(Set.of(Action.CONTAINER_DEPOSIT, Action.CONTAINER_WITHDRAW),
                built("ct:chest", console()).actions());
        assertError("a:chat,!chat", console(), QueryError.Kind.NO_ACTIONS_LEFT);
        assertError("text:hi a:-block", console(), QueryError.Kind.NO_ACTIONS_LEFT);
        assertError("ct:chest a:chat", console(), QueryError.Kind.NO_ACTIONS_LEFT);
        assertError("custom:no a:chat", console(), QueryError.Kind.NO_ACTIONS_LEFT);
        assertEquals(LookupOrder.NEWEST_FIRST, built("", console()).order());
        assertEquals(LookupOrder.OLDEST_FIRST, built("#oldest", console()).order());
    }

    private static QueryContext selecting(WorldSelection selection) {
        return new QueryContext(HERE, false, 0, 10, world -> true, () -> selection);
    }

    private static QueryContext player(int defaultRadius, int maxRadius) {
        return new QueryContext(HERE, false, defaultRadius, maxRadius, world -> world.equals("world"));
    }

    private static QueryContext console() {
        return new QueryContext(null, true, 0, 0, world -> true);
    }

    private static QueryContext network() {
        return new QueryContext(HERE, true, 0, 0, world -> true);
    }

    private LookupQuery built(String input, QueryContext context) {
        QueryParameters parameters = assertInstanceOf(ParseResult.Parsed.class, syntax.parse(input)).parameters();
        return assertInstanceOf(BuildResult.Built.class, builder.build(parameters, context)).query();
    }

    private void assertError(String input, QueryContext context, QueryError.Kind kind) {
        QueryParameters parameters = assertInstanceOf(ParseResult.Parsed.class, syntax.parse(input)).parameters();
        BuildResult.Invalid invalid = assertInstanceOf(BuildResult.Invalid.class, builder.build(parameters, context));
        assertEquals(kind, invalid.error().kind());
    }
}
