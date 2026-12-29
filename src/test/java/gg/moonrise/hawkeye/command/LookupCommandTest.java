package gg.moonrise.hawkeye.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.engine.paper.command.PaperCommand;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.lookup.LookupCursor;
import gg.moonrise.hawkeye.core.service.lookup.LookupFixtures;
import gg.moonrise.hawkeye.core.service.lookup.LookupTotal;
import gg.moonrise.hawkeye.core.service.lookup.page.LookupSession;
import gg.moonrise.hawkeye.core.service.lookup.page.LookupSessions;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.support.TestCommandManager;
import gg.moonrise.hawkeye.support.TestCommandSource;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.ui.lookup.AwaitReplies;
import gg.moonrise.moss.paper.MossPaper;
import java.util.List;
import java.util.Optional;
import org.bukkit.Location;
import org.bukkit.World;
import org.incendo.cloud.suggestion.Suggestion;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** {@code /hawkeye lookup}, {@code near} and {@code page} end to end on a mocked server. */
public class LookupCommandTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private TestCommandManager commands;
    private ConsoleCommandSenderMock console;
    private World world;
    private PlayerMock alex;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        // Only the events each test records: no join events for the player added below.
        TestPlugins.writeConfig(plugin, "logging:\n  sessions: false\n  join-snapshots: false\n");
        TestPlugins.reload();
        TestPlugins.awaitStorage();
        commands = TestPlugins.commands();
        console = server.getConsoleSender();
        world = server.addSimpleWorld("world");
        alex = server.addPlayer("Alex");
        alex.setOp(true);
        alex.setLocation(new Location(world, 0, 64, 0));
        TestPlugins.drain(alex);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aLookupListsTheMatchingEventsAndACountRepliesWithTheTotal() {
        LookupFixtures.breaks(Actors.of(alex), world, 3);
        LookupFixtures.breaks(Actors.FIRE, world, 2);

        commands.run(console, "hawkeye lookup u:alex");
        List<String> reply = AwaitReplies.reply(server, console);

        assertEquals(4, reply.size(), reply.toString());
        assertEquals("----- Hawkeye results -----", reply.getFirst());
        assertTrue(reply.subList(1, 4).stream().allMatch(line -> line.contains("Alex broke stone")), reply.toString());
        assertTrue(reply.get(1).endsWith("(2/64/0/world)"), reply.get(1));

        commands.run(console, "hawkeye lookup u:alex #count");
        assertEquals(List.of("Matching events: 3"), AwaitReplies.reply(server, console));

        commands.run(console, "hawkeye lookup q:stone");
        assertEquals(List.of("Unknown parameter q:stone. Use u: t: r: w: a: i: e: s: name: lore: ench: data: custom: "
                + "text: ct: at: box: cr:."),
                TestPlugins.drain(console), "an invalid parameter is explained");
    }

    @Test
    public void pagesTurnWithThePageCommandAfterALookup() {
        commands.run(alex, "hawkeye page 2");
        assertEquals(List.of("You have no recent lookup to page through."), AwaitReplies.reply(server, alex));
        LookupFixtures.breaks(Actors.NATURE, world, 20);

        commands.run(console, "hawkeye lookup");
        List<String> first = AwaitReplies.reply(server, console);
        assertEquals(10, first.size(), first.toString());
        assertEquals("Page 1 of 3 (20 events) [Next page >] or /hawkeye page 2", first.getLast());

        commands.run(console, "hawkeye page 2");
        List<String> second = AwaitReplies.reply(server, console);
        assertEquals("Page 2 of 3 (20 events) [< Prev] [Next page >] or /hawkeye page 3", second.getLast());
        assertTrue(second.get(1).endsWith("(11/64/0/world)"), second.get(1));

        commands.run(console, "hawkeye page 3");
        List<String> third = AwaitReplies.reply(server, console);
        assertEquals(6, third.size(), third.toString());
        assertEquals("Page 3 of 3 (20 events) [< Prev] ", third.getLast());

        commands.run(console, "hawkeye page 9");
        assertEquals(List.of("There are only 3 page(s)."), AwaitReplies.reply(server, console));

        // Another lookup is opened before the page can be sent: its links would turn the pages of that one.
        AwaitReplies.answered(() -> commands.run(console, "hawkeye page 2"));
        TestPlugins.bean(LookupSessions.class).put(console, new LookupSession(LookupQuery.at(new Area.Everywhere()), 9,
                new LookupTotal.Unknown(), List.of(new LookupCursor(0))));
        assertEquals(List.of(), AwaitReplies.quiet(server, console));
    }

    @Test
    public void nearShowsWhatHappenedAroundThePlayerWithinTheRadiusLimit() {
        commands.run(console, "hawkeye near");
        assertEquals(List.of("Only players can do that."), TestPlugins.drain(console));
        commands.run(alex, "hawkeye near 1000");
        assertEquals(List.of("The largest radius you may use is 250."), TestPlugins.drain(alex));
        LookupFixtures.breaks(Actors.NATURE, world, 20);

        commands.run(alex, "hawkeye near");
        List<String> near = AwaitReplies.reply(server, alex);
        assertEquals(7, near.size(), near.toString());
        assertTrue(near.get(1).endsWith("(5/64/0/world)"), near.get(1));

        commands.run(alex, "hawkeye near 2");
        assertEquals(4, AwaitReplies.reply(server, alex).size());
    }

    @Test
    public void parameterSuggestionsAreRegisteredFirstAndCompleteTheLastToken() {
        // The lookup command declares the suggestions the rollback and purge commands share.
        PaperCommand first = MossPaper.CONTEXT.getBeanProvider(PaperCommand.class).orderedStream().findFirst()
                .orElseThrow();
        assertInstanceOf(LookupCommand.class, first);

        List<String> suggestions = suggestions("t:1h u:Al");
        assertTrue(suggestions.contains("t:1h u:Alex"), suggestions.toString());
    }

    @Test
    public void aNameThatManyOthersContainIsSuggestedBeforeThem() {
        List<String> stones = suggestions("t:1h i:stone");
        assertEquals("t:1h i:stone", stones.getFirst());
        assertEquals(50, stones.size(), stones.toString());
        assertTrue(stones.indexOf("t:1h i:stone_bricks") < stones.indexOf("t:1h i:blackstone"), stones.toString());
        assertTrue(stones.contains("t:1h i:blackstone"), "a match inside the name stays: " + stones);

        // The value after the last comma is matched alone, in any case.
        List<String> excluded = suggestions("t:1h e:Alex,DEEPSLATE_DIAMOND");
        assertEquals(List.of("t:1h e:Alex,deepslate_diamond_ore"), excluded);
        assertEquals(List.of("t:1h i:stone,deepslate_diamond_ore"), suggestions("t:1h i:stone,slate_diamond"));
        assertEquals(List.of("t:1h a:block,!craft"), suggestions("t:1h a:block,!cra"));
        assertTrue(suggestions("t:1h coun").contains("t:1h #count"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "at:12,6               | at:12,64,5",
            "u:Alex,Bo at:4,5      | u:Alex,Bo at:12,64,5",
            "at:12,64,5,           | ",
            "box:12,6              | box:12,64,5",
            "box:0,60,0,           | box:0,60,0,12,64,5",
            "box:12,64,5,4,5       | box:12,64,5,12,64,5",
            "r:25@12,6             | r:25@12,64,5",
            "t:1h,3                | "})
    public void aPositionIsCompletedAsAWholeAndASingleValueIsNoList(String typed, String suggested) {
        alex.teleport(new Location(world, 12.5, 64, 5.5));

        assertEquals(Optional.ofNullable(suggested).stream().toList(), suggestions(typed));
    }

    private @NotNull List<String> suggestions(@NotNull String parameters) {
        return commands.suggestionFactory()
                .suggestImmediately(new TestCommandSource(alex), "hawkeye lookup " + parameters).list().stream()
                .map(Suggestion::suggestion)
                .toList();
    }
}
