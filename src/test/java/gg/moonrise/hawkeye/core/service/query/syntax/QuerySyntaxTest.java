package gg.moonrise.hawkeye.core.service.query.syntax;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.query.catalog.FakeTypeCatalog;
import gg.moonrise.hawkeye.entity.action.Action;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

public class QuerySyntaxTest {

    private final QuerySyntax syntax = new QuerySyntax(new FakeTypeCatalog());

    @Test
    public void readsEveryParameter() {
        QueryParameters p = parsed("u:Alex,#TNT t:2h r:10x5 a:-block,+container i:stone e:diamond_ore,Steve "
                + "s:Survival w:world,#World_Nether worlds:end #preview");
        assertEquals(Set.of("alex", "#tnt"), p.actors());
        assertEquals(new QueryParameters.TimeSpec.Within(7_200_000), p.time());
        assertEquals(new QueryParameters.RadiusSpec.Blocks(10, 5), p.radius());
        assertEquals(Set.of(Action.BLOCK_BREAK, Action.CONTAINER_DEPOSIT, Action.VIRTUAL_DEPOSIT), p.actions());
        assertEquals(Set.of("minecraft:stone"), p.includedTypes());
        assertEquals(Set.of("minecraft:diamond_ore"), p.excludedTypes());
        assertEquals(Set.of("steve"), p.excludedActors());
        assertEquals(new QueryParameters.ServerSpec.Named(Set.of("survival")), p.servers());
        assertEquals(Set.of("world", "World_Nether", "end"), p.worlds(), "case kept, # dropped, repeats add up");
        assertTrue(p.has(QueryFlag.PREVIEW));
    }

    @Test
    public void readsLongPrefixesRangesAndSpecialRadii() {
        QueryParameters p = parsed("USER:alex time:1d-2h radius:#world_nether server:#network");
        assertEquals(new QueryParameters.TimeSpec.Between(7_200_000, 86_400_000), p.time());
        assertEquals(new QueryParameters.RadiusSpec.World("world_nether"), p.radius());
        assertEquals(new QueryParameters.ServerSpec.Network(), p.servers());
        assertEquals(new QueryParameters.RadiusSpec.Global(), parsed("r:#GLOBAL").radius());
        assertEquals(new QueryParameters.RadiusSpec.Global(), parsed("radius:ALL").radius());
    }

    @Test
    public void readsCoreProtectActionSynonymsAndTheSumFlag() {
        QueryParameters p = parsed("a:broke,#placed,LOGIN #sum");
        assertEquals(Set.of(Action.BLOCK_BREAK, Action.BLOCK_PLACE, Action.JOIN), p.actions());
        assertTrue(p.has(QueryFlag.COUNT));
        assertTrue(parsed("#SUM").has(QueryFlag.COUNT));
        assertEquals("#count", QueryFlag.COUNT.token());
    }

    @Test
    public void namesTheFirstInvalidToken() {
        assertError("x:1", QueryError.Kind.UNKNOWN_PARAMETER, "x:1");
        assertError("hello", QueryError.Kind.UNKNOWN_PARAMETER, "hello");
        assertError("t:yesterday", QueryError.Kind.INVALID_TIME, "yesterday");
        assertError("r:far", QueryError.Kind.INVALID_RADIUS, "far");
        assertError("a:dance", QueryError.Kind.UNKNOWN_ACTION, "dance");
        assertError("i:stonee", QueryError.Kind.UNKNOWN_TYPE, "stonee");
        assertError("u:", QueryError.Kind.EMPTY_VALUE, "u:");
        assertError("w:world,#", QueryError.Kind.EMPTY_VALUE, "#");
        assertError("s:Not!Valid", QueryError.Kind.INVALID_SERVER, "Not!Valid");
    }

    @Test
    public void readsItemNamesAndLoreWithQuotesKeepingSpacesAndCommas() {
        QueryParameters p = parsed("u:alex name:Excalibur,\"King's  Blade\" lore:\"soul, bound\" a:+container");
        assertEquals(Set.of("alex"), p.actors());
        assertEquals(Set.of("excalibur", "king's  blade"), p.items().names(), "lower case, inner spaces kept");
        assertEquals(Set.of("soul, bound"), p.items().lore(), "a comma inside quotes is part of the text");
        assertEquals(Set.of(Action.CONTAINER_DEPOSIT, Action.VIRTUAL_DEPOSIT), p.actions());
        assertEquals(Set.of("redblade"), parsed("itemname:\u00a7cRed\u00a7lBlade").items().names(),
                "legacy colour codes are dropped");
        assertEquals(Set.of("blade"), parsed("n:\"blade").items().names(), "an unclosed quote runs to the end");
        assertEquals(Set.of("a", "b"), parsed("l:a,b").items().lore());
        assertTrue(parsed("u:alex").items().isEmpty());

        assertError("name:\"\"", QueryError.Kind.EMPTY_VALUE, "\"\"");
        assertError("lore:\"  \"", QueryError.Kind.EMPTY_VALUE, "\"  \"");
        assertEquals(Set.of(","), parsed("lore:\" , \"").items().lore(), "a quoted comma is text");
        assertEquals(List.of("u:a", "name:\"x  y\"", "t:1h"),
                QuerySyntax.tokens("  u:a   name:\"x  y\"\tt:1h "), "tokens split only outside quotes");
        assertEquals(List.of("x", "y", "z"), QuerySyntax.quotedValues(" x ,\"y\",, z"));
    }

    private QueryParameters parsed(String input) {
        return assertInstanceOf(ParseResult.Parsed.class, syntax.parse(input)).parameters();
    }

    private void assertError(String input, QueryError.Kind kind, String value) {
        ParseResult.Invalid invalid = assertInstanceOf(ParseResult.Invalid.class, syntax.parse(input), input);
        assertEquals(new QueryError(kind, value), invalid.error());
    }
}
