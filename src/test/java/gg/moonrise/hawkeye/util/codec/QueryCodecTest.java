package gg.moonrise.hawkeye.util.codec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

public class QueryCodecTest {

    @Test
    public void roundTripsEveryAreaAndFilter() {
        for (Area area : List.of(new Area.Everywhere(), new Area.World("my world:1,2"),
                new Area.Worlds(Set.of("a,b", "c:d", "nether")),
                new Area.Box("w", -10, -64, -5, 10, 320, 5), new Area.Block("w", 1, 2, 3))) {
            LookupQuery query = new LookupQuery(new ServerScope.Network(), area, new TimeWindow(1000, 2000),
                    Set.of("alex", "#tnt"), Set.of("steve"), Set.of(Action.BLOCK_BREAK, Action.CONTAINER_DEPOSIT),
                    Set.of("minecraft:diamond_ore"), Set.of("minecraft:stone"), RollbackState.ACTIVE);
            LookupQuery decoded = QueryCodec.decode(QueryCodec.encode(query));
            assertEquals(new ServerScope.Local(), decoded.servers(), "a job always runs locally");
            assertEquals(area, decoded.area());
            assertEquals(query.time(), decoded.time());
            assertEquals(query.actors(), decoded.actors());
            assertEquals(query.excludedActors(), decoded.excludedActors());
            assertEquals(query.actions(), decoded.actions());
            assertEquals(query.includedTypes(), decoded.includedTypes());
            assertEquals(query.excludedTypes(), decoded.excludedTypes());
            assertEquals(RollbackState.ACTIVE, decoded.rollbackState());
        }
        LookupQuery open = LookupQuery.at(new Area.Everywhere());
        assertEquals(open, QueryCodec.decode(QueryCodec.encode(open)), "an open window and empty filters");
    }

    @Test
    public void anItemSearchRoundTripsUnderVersion2SoOlderServersRefuseIt() {
        LookupQuery query = LookupQuery.at(new Area.World("w")).withActions(Set.of(Action.CONTAINER_WITHDRAW));
        query = new LookupQuery(query.servers(), query.area(), query.time(), query.actors(), query.excludedActors(),
                query.actions(), query.includedTypes(), query.excludedTypes(), query.rollbackState(),
                new ItemSearch(Set.of("king's blade", "a,b=c"), Set.of("soulbound")));
        String text = QueryCodec.encode(query);
        assertTrue(text.startsWith("v=2\n"), text);
        assertEquals(query, QueryCodec.decode(text));
        String zones = "survival:zone2:5:world:7:60000:-40000:0";
        String guarded = QueryCodec.encode(query, zones);
        assertTrue(guarded.startsWith("v=3\n"));
        assertEquals(query, QueryCodec.decode(guarded, zones));
        assertThrows(CodecException.class, () -> QueryCodec.decode(guarded));
        assertThrows(CodecException.class, () -> QueryCodec.decode(guarded, zones + ",new"));
        assertThrows(CodecException.class, () -> QueryCodec.decode(text, zones));
        assertTrue(QueryCodec.encode(LookupQuery.at(new Area.Everywhere())).startsWith("v=1\n"),
                "a query without an item search stays readable by older servers");
    }

    @Test
    public void rejectsOtherVersionsAndGarbage() {
        assertThrows(CodecException.class, () -> QueryCodec.decode("v=9"));
        assertThrows(CodecException.class, () -> QueryCodec.decode("v=1\nfrom=x"));
    }
}
