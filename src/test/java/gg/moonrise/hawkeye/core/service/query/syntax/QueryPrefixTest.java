package gg.moonrise.hawkeye.core.service.query.syntax;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

public class QueryPrefixTest {

    /** Every name a prefix can be written as, the parser's aliases before the enum existed. */
    private static final Map<QueryPrefix, List<String>> NAMES = Map.ofEntries(
            Map.entry(QueryPrefix.USER, List.of("u", "user", "users", "p", "player")),
            Map.entry(QueryPrefix.TIME, List.of("t", "time")),
            Map.entry(QueryPrefix.RADIUS, List.of("r", "radius")),
            Map.entry(QueryPrefix.ACTION, List.of("a", "action", "actions")),
            Map.entry(QueryPrefix.INCLUDE, List.of("i", "include", "b", "block", "blocks")),
            Map.entry(QueryPrefix.EXCLUDE, List.of("e", "exclude")),
            Map.entry(QueryPrefix.SERVER, List.of("s", "server", "servers")),
            Map.entry(QueryPrefix.NAME, List.of("name", "n", "itemname")),
            Map.entry(QueryPrefix.LORE, List.of("lore", "l")),
            Map.entry(QueryPrefix.WORLD, List.of("w", "world", "worlds")),
            Map.entry(QueryPrefix.TEXT, List.of("text", "content", "message", "msg")),
            Map.entry(QueryPrefix.ENCHANT, List.of("ench", "enchant", "enchantment", "enchantments")),
            Map.entry(QueryPrefix.DATA, List.of("data", "customdata", "itag", "itags")),
            Map.entry(QueryPrefix.CUSTOM, List.of("custom", "cu")),
            Map.entry(QueryPrefix.CONTAINER, List.of("ct", "container", "containers")),
            Map.entry(QueryPrefix.AT, List.of("at", "pos", "position")),
            Map.entry(QueryPrefix.BOX, List.of("box", "cuboid")),
            Map.entry(QueryPrefix.CHUNKS, List.of("cr", "chunkradius", "chunks")));

    @Test
    public void everyAliasResolvesInAnyCaseAndAnUnknownNameIsEmpty() {
        assertEquals(QueryPrefix.values().length, NAMES.size());
        NAMES.forEach((prefix, names) -> {
            for (String name : names) {
                assertEquals(prefix, QueryPrefix.of(name).orElseThrow(), name);
                assertEquals(prefix, QueryPrefix.of(name.toUpperCase(Locale.ROOT)).orElseThrow(), name);
                String mixed = Character.toUpperCase(name.charAt(0)) + name.substring(1);
                assertEquals(prefix, QueryPrefix.of(mixed).orElseThrow(), mixed);
            }
        });
        assertTrue(QueryPrefix.of("x").isEmpty(), "an unknown name is empty");
        assertTrue(QueryPrefix.of("").isEmpty());
        assertTrue(QueryPrefix.of("u:").isEmpty());
        assertTrue(QueryPrefix.of("users2").isEmpty());
    }
}
