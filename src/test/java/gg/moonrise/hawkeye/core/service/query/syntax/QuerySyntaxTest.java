package gg.moonrise.hawkeye.core.service.query.syntax;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.query.catalog.FakeTypeCatalog;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.TextSearch;
import java.util.List;
import java.util.Optional;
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

        QueryParameters written = parsed("USER:alex time:1d-2h radius:#world_nether server:#network");
        assertEquals(Set.of("alex"), written.actors(), "long prefixes, in any case");
        assertEquals(new QueryParameters.TimeSpec.Between(7_200_000, 86_400_000), written.time());
        assertEquals(new QueryParameters.RadiusSpec.World("world_nether"), written.radius());
        assertEquals(new QueryParameters.ServerSpec.Network(), written.servers());
        assertEquals(new QueryParameters.RadiusSpec.Global(), parsed("r:#GLOBAL").radius());
        assertEquals(new QueryParameters.RadiusSpec.Global(), parsed("radius:ALL").radius());
    }

    @Test
    public void readsBedrockPlayerNamesWithAnyFloodgatePrefix() {
        QueryParameters p = parsed("u:*Agadr_kral,.Alex,+Steve,BE-Kim e:*Agadr_kral,*Mond,.Stone,stone");
        assertEquals(Set.of("*agadr_kral", ".alex", "+steve", "be-kim"), p.actors());
        assertEquals(Set.of("*agadr_kral", "*mond", ".stone"), p.excludedActors(),
                "the end of diamond is a name, no type");
        assertEquals(Set.of("minecraft:stone"), p.excludedTypes());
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
        assertError("u:alex,#", QueryError.Kind.INVALID_PLAYER, "#");
        assertError("u:*", QueryError.Kind.INVALID_PLAYER, "*");
        assertError("u:Seventeen_letters", QueryError.Kind.INVALID_PLAYER, "Seventeen_letters");
        for (String type : List.of("diamond*", "*_ore", "*ore", "*Stone", "!stonee", "diamond-oree")) {
            assertError("e:" + type, QueryError.Kind.UNKNOWN_TYPE, type);
        }
        assertError("e:minecraft:stonee", QueryError.Kind.UNKNOWN_TYPE, "minecraft:stonee");
        assertError("w:world,#", QueryError.Kind.EMPTY_VALUE, "#");
        assertError("s:Not!Valid", QueryError.Kind.INVALID_SERVER, "Not!Valid");
        assertError("text:/(unclosed/", QueryError.Kind.INVALID_PATTERN, "(unclosed");
        assertError("text:/" + "a".repeat(TextSearch.MAX_PATTERN + 1) + "/", QueryError.Kind.INVALID_PATTERN,
                "a".repeat(TextSearch.MAX_PATTERN + 1));
        assertError("text://", QueryError.Kind.EMPTY_VALUE, "//");
        assertError("text:/a(?=b)/", QueryError.Kind.INVALID_PATTERN, "a(?=b)");
        assertError("text:/(?P<w>a)/ text:/(?P<w>b)/", QueryError.Kind.INVALID_PATTERN, "(?:(?P<w>a))|(?:(?P<w>b))");
        assertError("data:\u00a7c", QueryError.Kind.EMPTY_VALUE, "\u00a7c");
        assertError("text:a,\u00a7a\u00a7l", QueryError.Kind.EMPTY_VALUE, "a,\u00a7a\u00a7l");
        assertError("at:40000000,64,0", QueryError.Kind.INVALID_COORDINATES, "40000000,64,0");
        assertError("box:0,0,0,0,5000,0", QueryError.Kind.INVALID_COORDINATES, "0,0,0,0,5000,0");
        assertError("ench:unbreaking", QueryError.Kind.INVALID_ENCHANTMENT, "unbreaking");
        assertError("ench:sharpness>5", QueryError.Kind.INVALID_ENCHANTMENT, "sharpness>5");
        assertError("custom:maybe", QueryError.Kind.INVALID_CUSTOM, "maybe");
        assertError("ct:chestt", QueryError.Kind.UNKNOWN_TYPE, "chestt");
        assertError("at:1,2", QueryError.Kind.INVALID_COORDINATES, "1,2");
        assertError("r:5@1,2,x", QueryError.Kind.INVALID_COORDINATES, "1,2,x");
        assertError("box:1,2,3,4,5", QueryError.Kind.INVALID_COORDINATES, "1,2,3,4,5");
        assertError("cr:-1", QueryError.Kind.INVALID_CHUNK_RADIUS, "-1");
        assertError("a:!dance", QueryError.Kind.UNKNOWN_ACTION, "!dance");
    }

    @Test
    public void refusesParametersThatContradictEachOther() {
        assertError("r:5 box:0,0,0,1,1,1", QueryError.Kind.CONFLICTING_PARAMETERS, "r: box:");
        assertError("cr:1 r:5", QueryError.Kind.CONFLICTING_PARAMETERS, "cr: r:");
        assertError("#worldedit r:5", QueryError.Kind.CONFLICTING_PARAMETERS, "#worldedit r:");
        assertError("at:1,2,3 #we", QueryError.Kind.CONFLICTING_PARAMETERS, "at: #worldedit");
        assertError("at:1,2,3 r:#world", QueryError.Kind.CONFLICTING_PARAMETERS, "at: r:");
        assertError("r:5@1,2,3 at:4,5,6", QueryError.Kind.CONFLICTING_PARAMETERS, "r: at:");
        assertError("text:hi name:sword", QueryError.Kind.CONFLICTING_PARAMETERS, "text: name:");
        assertError("text:hi custom:yes", QueryError.Kind.CONFLICTING_PARAMETERS, "text: custom:");
        assertError("custom:no ench:mending", QueryError.Kind.CONFLICTING_PARAMETERS, "custom:no ench:");
        assertEquals(new QueryParameters.RadiusSpec.Blocks(3, -1), parsed("r:5 r:3").radius(), "a repeat replaces");
    }

    @Test
    public void readsTextSearchesWithPhrasesAndExplicitPatterns() {
        assertEquals(new TextSearch(Set.of("hello", "good  game"), ""),
                parsed("text:Hello,\"Good  Game\"").text(), "lower case, a quoted phrase keeps its spaces");
        assertEquals(new TextSearch(Set.of(), "Diamonds?\\d"), parsed("msg:/Diamonds?\\d/").text(),
                "a pattern keeps its case and escapes");
        assertEquals("(?:a b)|(?:c)", parsed("text:\"/a b/\" text:/c/").text().pattern(),
                "a quoted pattern may hold spaces; patterns add up as alternatives");
        assertTrue(parsed("u:alex").text().isEmpty());
    }

    @Test
    public void readsEnchantmentsCustomDataAndContainers() {
        QueryParameters p = parsed("ench:sharpness,mending>=1,minecraft:sharpness=5,sharpness<=2 "
                + "data:\"Soul Bound\",tier custom:yes ct:chest,barrel i:diamond");
        assertEquals(Set.of(ItemSearch.Enchantment.any("minecraft:sharpness"),
                new ItemSearch.Enchantment("minecraft:mending", 1, Integer.MAX_VALUE),
                new ItemSearch.Enchantment("minecraft:sharpness", 5, 5),
                new ItemSearch.Enchantment("minecraft:sharpness", Integer.MIN_VALUE, 2)), p.items().enchantments());
        assertEquals(Set.of("soul bound", "tier"), p.items().data());
        assertEquals(ItemSearch.Custom.WITH, p.items().custom());
        assertEquals(Set.of("minecraft:chest", "minecraft:barrel"), p.containers(), "where the item moved");
        assertEquals(Set.of("minecraft:diamond"), p.includedTypes(), "what moved, as before");
        assertEquals(ItemSearch.Custom.WITHOUT, parsed("custom:NO").items().custom());
        assertEquals(ItemSearch.Custom.ANY, parsed("u:alex").items().custom());
    }

    @Test
    public void readsAreasActionsAndFlags() {
        QueryParameters around = parsed("a:!chat,!-block #oldest #we");
        assertEquals(new QueryParameters.RadiusSpec.Selection(), around.radius());
        QueryParameters centred = parsed("r:10x2@-5,64,+7");
        assertEquals(new QueryParameters.RadiusSpec.Blocks(10, 2), centred.radius());
        assertEquals(Optional.of(new QueryParameters.Coordinates(-5, 64, 7)), centred.anchor());
        assertEquals(new QueryParameters.RadiusSpec.Unspecified(), parsed("pos:1,2,3").radius());
        assertEquals(Optional.of(new QueryParameters.Coordinates(1, 2, 3)), parsed("at:1,2,3").anchor());
        assertEquals(new QueryParameters.RadiusSpec.Corners(new QueryParameters.Coordinates(10, 0, -10),
                new QueryParameters.Coordinates(-10, 70, 10)), parsed("box:10,0,-10,-10,70,10").radius());
        assertEquals(new QueryParameters.RadiusSpec.Chunks(2), parsed("cr:2").radius());

        QueryParameters excluded = parsed("a:-block,!#chat,!command");
        assertEquals(Set.of(Action.BLOCK_BREAK), excluded.actions(), "a:-block still means breaks");
        assertEquals(Set.of(Action.CHAT, Action.COMMAND), excluded.excludedActions());
        assertTrue(parsed("#asc").has(QueryFlag.OLDEST));
        assertTrue(parsed("#WorldEdit").has(QueryFlag.WORLDEDIT));
        QueryParameters synonyms = parsed("a:broke,#placed,LOGIN #sum");
        assertEquals(Set.of(Action.BLOCK_BREAK, Action.BLOCK_PLACE, Action.JOIN), synonyms.actions(),
                "CoreProtect's words");
        assertTrue(synonyms.has(QueryFlag.COUNT));
        assertTrue(parsed("#SUM").has(QueryFlag.COUNT));
        assertEquals("#count", QueryFlag.COUNT.token());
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
