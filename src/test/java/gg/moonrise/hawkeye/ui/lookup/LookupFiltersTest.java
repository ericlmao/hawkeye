package gg.moonrise.hawkeye.ui.lookup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.ui.dialog.DialogAnswers;
import java.util.Map;
import org.junit.jupiter.api.Test;

public class LookupFiltersTest {

    private static final LookupFilters FILLED = new LookupFilters("Alex,Steve", "1h-3d", "10x5", "world,nether",
            "-block,kill", "stone,dirt", "#tnt", "survival", true, "", "");

    @Test
    public void listFieldsAreJoinedByCommasAndTimeAndRadiusLoseTheirSpaces() {
        LookupFilters filters = new LookupFilters(" alex,  steve bob ", "1h - 3d", " 10 x 5 ", ", -block ,, kill",
                "\tstone\n", "", " survival , creative", false);
        assertEquals("alex,steve,bob", filters.players());
        assertEquals("1h-3d", filters.time());
        assertEquals("10x5", filters.radius());
        assertEquals("-block,kill", filters.actions());
        assertEquals("stone", filters.include());
        assertEquals("", filters.exclude());
        assertEquals("survival,creative", filters.servers());
    }

    @Test
    public void aFieldCannotAddASecondParameter() {
        LookupFilters filters = new LookupFilters("alex t:1s", "1h r:#global", "", "", "", "", "", false);
        assertEquals("u:alex,t:1s t:1hr:#global", filters.parameters());
        assertFalse(filters.parameters().contains(" t:1s"), filters.parameters());
    }

    @Test
    public void aTypedListOrTheFormsAnswersBecomeTheFields() {
        LookupFilters filters = LookupFilters.of("user:Alex u:steve T:3d r:5 r:10 a:-block #sum #preview");
        assertEquals(new LookupFilters("Alex,steve", "3d", "10", "-block", "", "", "", true), filters);

        LookupFilters prefixed = LookupFilters.of("  p:Alex  include:stone b:dirt exclude:#tnt e:Bob s:a server:b "
                + "action:kill  ");
        assertEquals(new LookupFilters("Alex", "", "", "kill", "stone,dirt", "#tnt,Bob", "b", false), prefixed);

        DialogAnswers answers = new DialogAnswers(Map.of(LookupFilters.PLAYERS, "alex steve",
                LookupFilters.TIME, "1h", LookupFilters.RADIUS, "5", LookupFilters.ACTIONS, "kill",
                LookupFilters.INCLUDE, "zombie", LookupFilters.EXCLUDE, "#fire", LookupFilters.SERVERS, "#network",
                LookupFilters.WORLDS, " world  nether"), Map.of(LookupFilters.COUNT, true));
        assertEquals(new LookupFilters("alex,steve", "1h", "5", "world,nether", "kill", "zombie", "#fire", "#network",
                true, "", ""), LookupFilters.of(answers));
        assertEquals(LookupFilters.NONE, LookupFilters.of(new DialogAnswers(Map.of(), Map.of())));
    }

    @Test
    public void unknownTokensAndOtherFlagsAreIgnored() {
        assertEquals(LookupFilters.NONE, LookupFilters.of("q:stone :x stone #preview u:"));
        assertEquals(LookupFilters.NONE, LookupFilters.of(""));
        assertTrue(LookupFilters.of("#COUNT").count());
    }

    @Test
    public void otherSearchParametersAndLookupFlagsAreKeptSoTheFormNeverWidensTheSearch() {
        LookupFilters typed = LookupFilters.of("u:alex text:\"good game\" ct:chest #oldest ench:mending=1 #preview "
                + "box:0,0,0,9,9,9 #we");
        assertEquals("alex", typed.players());
        assertEquals("text:\"good game\" ct:chest #oldest ench:mending=1 box:0,0,0,9,9,9 #we", typed.more());
        assertEquals("u:alex text:\"good game\" ct:chest #oldest ench:mending=1 box:0,0,0,9,9,9 #we",
                typed.parameters());
        assertEquals(typed, LookupFilters.of(typed.parameters()));
    }

    @Test
    public void theParametersFollowThePrefixOrderLeaveBlanksOutAndReadBackAsTheSameFields() {
        assertEquals(FILLED, LookupFilters.of(FILLED.parameters()));
        assertEquals(LookupFilters.NONE, LookupFilters.of(LookupFilters.NONE.parameters()));

        assertEquals("u:Alex,Steve t:1h-3d r:10x5 w:world,nether a:-block,kill i:stone,dirt e:#tnt s:survival #count",
                FILLED.parameters());

        assertEquals("t:3d", new LookupFilters("", "3d", " ", "", "", "", "", false).parameters());
        assertEquals("u:alex #count", new LookupFilters("alex", "", "", "", "", "", "", true).parameters());
        assertEquals("", LookupFilters.NONE.parameters());
    }

    @Test
    public void itemNamesAndLoreKeepTheirSpacesAndStayOneParameter() {
        LookupFilters typed = LookupFilters.of("u:alex name:\"King's Blade\",excalibur lore:soulbound name:frost");
        assertEquals("\"King's Blade\",excalibur,frost", typed.name());
        assertEquals("soulbound", typed.lore());
        assertEquals(typed, LookupFilters.of(typed.parameters()));
        LookupFilters form = new LookupFilters("", "", "", "", "", "", "", "", false, " King's Blade ", "a \"b\" c");
        assertEquals("name:\"King's Blade\" lore:\"a b c\"", form.parameters());
        LookupFilters sneaky = new LookupFilters("", "", "", "", "", "", "", "", false, "x\" u:steve", "");
        assertEquals("name:\"x u:steve\"", sneaky.parameters(), "an unbalanced quote cannot open a second token");
    }
}
