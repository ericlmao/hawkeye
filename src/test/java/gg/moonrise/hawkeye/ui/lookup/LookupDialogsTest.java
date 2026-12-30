package gg.moonrise.hawkeye.ui.lookup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.command.query.QueryInput;
import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.lookup.LookupCursor;
import gg.moonrise.hawkeye.core.service.lookup.LookupFixtures;
import gg.moonrise.hawkeye.core.service.lookup.LookupService;
import gg.moonrise.hawkeye.core.service.lookup.LookupTotal;
import gg.moonrise.hawkeye.core.service.lookup.page.LookupPager;
import gg.moonrise.hawkeye.core.service.lookup.page.LookupSession;
import gg.moonrise.hawkeye.core.service.lookup.page.LookupSessions;
import gg.moonrise.hawkeye.core.service.query.BuildResult;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.support.TestCommandManager;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.support.dialog.DialogPlayer;
import gg.moonrise.hawkeye.support.dialog.ShownDialog;
import gg.moonrise.hawkeye.ui.dialog.DialogScreen;
import gg.moonrise.hawkeye.ui.dialog.DialogScreens;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** {@code /hawkeye lookup} and {@code near} as a dialog, end to end on a mocked server with the switch on. */
public class LookupDialogsTest {

    private static final String INVALID_SOON = "soon is not a time; use e.g. t:2h, t:3d12h or t:1h-2d.";

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private TestCommandManager commands;
    private World world;
    private DialogPlayer alex;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        // Only the events each test records: no join events for the players added below.
        TestPlugins.writeConfig(plugin, "logging:\n  sessions: false\n  join-snapshots: false\n"
                + "experimental:\n  dialog-lookup: true\n");
        TestPlugins.reload();
        TestPlugins.awaitStorage();
        commands = TestPlugins.commands();
        world = server.addSimpleWorld("world");
        alex = new DialogPlayer(server, "Alex");
        server.addPlayer(alex);
        alex.setOp(true);
        alex.setLocation(new Location(world, 0, 64, 0));
        TestPlugins.drain(alex);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aLookupShowsTheResultsDialogInsteadOfChatLines() {
        LookupFixtures.breaks(Actors.of(alex), world, 3);

        commands.run(alex, "hawkeye lookup");
        ShownDialog results = alex.awaitDialog(server);

        assertFalse(results.isChoice());
        assertEquals("Hawkeye results", EventLinesTest.plain(results.title()));
        List<String> body = results.plainBody();
        assertEquals(4, body.size(), body.toString());
        assertEquals("Page 1/1, 3 events", body.getFirst().strip());
        assertTrue(body.subList(1, 4).stream().allMatch(line -> line.contains("Alex broke stone")), body.toString());
        assertEquals(List.of("/hawkeye tp world 2 64 0"), EventLinesTest.commands(results.body().get(1)));
        assertEquals(List.of("Filters"), results.buttons());
        assertEquals("Close", results.exit());
        assertTrue(AwaitReplies.quiet(server, alex).isEmpty());
        assertEquals(1, alex.dialogCount());

        TestPlugins.writeConfig(plugin, """
                experimental:
                  dialog-lookup: true
                lookup:
                  teleport-command: '/tppos {x} {y} {z} {world}'
                """);
        TestPlugins.reload();
        commands.run(alex, "hawkeye lookup");
        assertEquals(List.of("/tppos 2.5 64 0.5 world"), EventLinesTest.commands(alex.awaitDialog(server).body().get(1)));
        alex.setOp(false);
        alex.addAttachment(plugin, "hawkeye.lookup", true);
        commands.run(alex, "hawkeye lookup");
        assertTrue(EventLinesTest.commands(alex.awaitDialog(server).body().get(1)).isEmpty());
    }

    @Test
    public void theButtonsTurnPagesAndATypedPageCommandStillAnswersInChat() {
        LookupFixtures.breaks(Actors.NATURE, world, 20);

        commands.run(alex, "hawkeye lookup");
        ShownDialog first = alex.awaitDialog(server);
        assertEquals(List.of("Next >", "Filters"), first.buttons());
        assertTrue(first.plainBody().getFirst().startsWith("Page 1/3, 20 events"), first.plainBody().getFirst());

        ShownDialog second = press(first, "Next >", Map.of(), Map.of());
        assertEquals(List.of("< Previous", "Next >", "Filters"), second.buttons());
        assertTrue(second.plainBody().getFirst().startsWith("Page 2/3"), second.plainBody().getFirst());
        assertTrue(second.plainBody().get(1).endsWith("(11/64/0/world)"), second.plainBody().get(1));

        ShownDialog third = press(second, "Next >", Map.of(), Map.of());
        assertEquals(List.of("< Previous", "Filters"), third.buttons());
        assertEquals(5, third.plainBody().size(), third.plainBody().toString());

        ShownDialog back = press(press(third, "< Previous", Map.of(), Map.of()), "< Previous", Map.of(), Map.of());
        assertEquals(List.of("Next >", "Filters"), back.buttons());
        assertTrue(back.plainBody().getFirst().startsWith("Page 1/3"), back.plainBody().getFirst());
        assertTrue(back.plainBody().get(1).endsWith("(19/64/0/world)"), back.plainBody().get(1));

        int shown = alex.dialogCount();
        commands.run(alex, "hawkeye page 2");
        List<String> chat = AwaitReplies.reply(server, alex);
        assertEquals("Page 2 of 3 (20 events) [< Prev] [Next page >] or /hawkeye page 3", chat.getLast());
        assertEquals(shown, alex.dialogCount());
    }

    /** The dialog waits for the player's thread, and a page of the earlier lookup must not cover the newer one. */
    @Test
    public void aPageOfALookupThatWasReplacedBeforeItCouldBeShownIsNotShown() throws InterruptedException {
        LookupFixtures.breaks(Actors.NATURE, world, 12);
        TestPlugins.flush();
        LookupSessions sessions = TestPlugins.bean(LookupSessions.class);

        commands.run(alex, "hawkeye lookup");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (sessions.get(alex).isEmpty()) {
            assertTrue(System.nanoTime() < deadline, "the lookup ends");
            Thread.sleep(5);
        }
        LookupSession newer = new LookupSession(LookupQuery.at(new Area.Everywhere()), 9, new LookupTotal.Unknown(),
                List.of(new LookupCursor(0)));
        sessions.put(alex, newer);
        assertTrue(AwaitReplies.quiet(server, alex).isEmpty());
        assertEquals(0, alex.dialogCount());

        commands.run(alex, "hawkeye lookup");
        ShownDialog results = alex.awaitDialog(server);
        assertEquals(9, results.plainBody().size());

        // Its buttons turn its own pages: they would show those of the newer lookup under its filters.
        sessions.put(alex, newer);
        results.press("Next >", Map.of(), Map.of());
        assertTrue(AwaitReplies.quiet(server, alex).isEmpty());
        assertEquals(1, alex.dialogCount());
        sessions.clear(alex);
        assertEquals("You have no recent lookup to page through.",
                press(results, "Next >", Map.of(), Map.of()).plainBody().getFirst());
    }

    @Test
    public void theFiltersButtonOpensTheFormAndSearchShowsTheResultsForTheTypedFields() {
        PlayerMock steve = server.addPlayer("Steve");
        LookupFixtures.breaks(Actors.of(alex), world, 2);
        LookupFixtures.breaks(Actors.of(steve), world, 3);

        commands.run(alex, "hawkeye lookup u:alex t:1h");
        ShownDialog form = press(alex.awaitDialog(server), "Filters", Map.of(), Map.of());
        assertTrue(form.isChoice());
        assertEquals("Hawkeye filters", EventLinesTest.plain(form.title()));
        assertEquals(List.of("Search"), form.buttons());
        assertEquals("Close", form.exit());
        assertEquals("alex", form.textInitials().get(LookupFilters.PLAYERS));
        assertEquals("1h", form.textInitials().get(LookupFilters.TIME));
        assertEquals("", form.textInitials().get(LookupFilters.RADIUS));
        assertTrue(form.textInitials().containsKey(LookupFilters.SERVERS), "an operator may search the network");
        assertEquals(Map.of(LookupFilters.COUNT, false), form.toggleInitials());
        assertEquals(List.of("Leave a field empty to not filter by it. Separate several values with commas or "
                + "spaces."), form.plainBody());
        ShownDialog results = press(form, "Search", fields(Map.of(LookupFilters.PLAYERS, "Steve")),
                Map.of(LookupFilters.COUNT, false));

        assertFalse(results.isChoice());
        List<String> body = results.plainBody();
        assertEquals(4, body.size(), body.toString());
        assertTrue(body.subList(1, 4).stream().allMatch(line -> line.contains("Steve broke stone")), body.toString());
        assertTrue(body.getFirst().contains("u:Steve"), body.getFirst());

        ShownDialog filled = press(results, "Filters", Map.of(), Map.of());
        assertEquals("Steve", filled.textInitials().get(LookupFilters.PLAYERS));
    }

    @Test
    public void nothingFoundOrAnInvalidSearchShowsTheFormWithTheReplyAndAnInvalidCommandLineAnswersInChat() {
        commands.run(alex, "hawkeye lookup t:soon");
        assertEquals(List.of(INVALID_SOON), TestPlugins.drain(alex));
        assertEquals(0, alex.dialogCount());

        commands.run(alex, "hawkeye lookup u:nobody");
        ShownDialog form = alex.awaitDialog(server);
        assertTrue(form.isChoice());
        assertEquals("No results found.", form.plainBody().getFirst());
        assertEquals("nobody", form.textInitials().get(LookupFilters.PLAYERS));
        assertTrue(TestPlugins.drain(alex).isEmpty());

        ShownDialog again = press(form, "Search", fields(Map.of(LookupFilters.PLAYERS, "alex",
                LookupFilters.TIME, "soon")), Map.of(LookupFilters.COUNT, true));

        assertTrue(again.isChoice());
        assertEquals(INVALID_SOON, again.plainBody().getFirst());
        assertEquals("alex", again.textInitials().get(LookupFilters.PLAYERS));
        assertEquals("soon", again.textInitials().get(LookupFilters.TIME));
        assertEquals(Map.of(LookupFilters.COUNT, true), again.toggleInitials());
        assertTrue(TestPlugins.drain(alex).isEmpty());
    }

    @Test
    public void aCountShowsTheFormWithTheCount() {
        LookupFixtures.breaks(Actors.of(alex), world, 3);
        LookupFixtures.breaks(Actors.FIRE, world, 2);

        commands.run(alex, "hawkeye lookup #count");
        ShownDialog counted = alex.awaitDialog(server);
        assertTrue(counted.isChoice());
        assertEquals("Matching events: 5", counted.plainBody().getFirst());
        assertEquals(Map.of(LookupFilters.COUNT, true), counted.toggleInitials());

        ShownDialog byAlex = press(counted, "Search", fields(Map.of(LookupFilters.PLAYERS, "alex")),
                Map.of(LookupFilters.COUNT, true));
        assertTrue(byAlex.isChoice());
        assertEquals("Matching events: 3", byAlex.plainBody().getFirst());
        assertTrue(TestPlugins.drain(alex).isEmpty());
    }

    @Test
    public void nearFillsTheRadius() {
        LookupFixtures.breaks(Actors.NATURE, world, 5);

        commands.run(alex, "hawkeye near 3");
        ShownDialog results = alex.awaitDialog(server);
        assertEquals(5, results.plainBody().size(), results.plainBody().toString());

        ShownDialog form = press(results, "Filters", Map.of(), Map.of());
        assertEquals("3", form.textInitials().get(LookupFilters.RADIUS));
    }

    @Test
    public void aPressAfterThePermissionWasTakenDoesNothing() {
        LookupFixtures.breaks(Actors.NATURE, world, 20);
        commands.run(alex, "hawkeye lookup");
        ShownDialog first = alex.awaitDialog(server);
        int shown = alex.dialogCount();

        alex.setOp(false);
        first.press("Next >", Map.of(), Map.of());
        first.press("Filters", Map.of(), Map.of());

        assertTrue(AwaitReplies.quiet(server, alex).isEmpty());
        assertEquals(shown, alex.dialogCount());
    }

    @Test
    public void theOtherPagesOfANetworkLookupNeedItsPermissionStill() {
        LookupFixtures.breaks(Actors.NATURE, world, 20);
        alex.setOp(false);
        alex.addAttachment(plugin, Permissions.LOOKUP, true);
        PermissionAttachment network = alex.addAttachment(plugin, Permissions.NETWORK, true);
        commands.run(alex, "hawkeye lookup s:#network");
        ShownDialog first = alex.awaitDialog(server);
        assertTrue(first.plainBody().getFirst().startsWith("Page 1/3, 20 events"), first.plainBody().getFirst());
        alex.removeAttachment(network);

        String refusal = "You may not read or change other servers (s:).";
        ShownDialog refused = press(first, "Next >", Map.of(), Map.of());
        assertEquals(refusal, refused.plainBody().getFirst());
        assertFalse(refused.textInitials().containsKey(LookupFilters.SERVERS));
        for (int page : List.of(1, 2, 9)) {
            commands.run(alex, "hawkeye page " + page);
            assertEquals(List.of(refusal), AwaitReplies.reply(server, alex));
        }

        commands.run(alex, "hawkeye lookup");
        ShownDialog second = press(alex.awaitDialog(server), "Next >", Map.of(), Map.of());
        assertTrue(second.plainBody().getFirst().startsWith("Page 2/3"), "this server's own pages still turn");
    }

    @Test
    public void aDialogThatCannotBeShownOrTheConsoleGetsChat() {
        LookupFixtures.breaks(Actors.of(alex), world, 3);
        LookupDialogs dialogs = new LookupDialogs(TestPlugins.bean(QueryInput.class),
                TestPlugins.bean(LookupPager.class), TestPlugins.bean(LookupService.class),
                TestPlugins.bean(LookupReplies.class), TestPlugins.bean(HawkeyeConfigProvider.class),
                TestPlugins.bean(ServerThreads.class), new RefusingScreens());
        assertTrue(dialogs.opensFor(alex));
        assertFalse(dialogs.opensFor(server.getConsoleSender()), "the console never gets a dialog");
        BuildResult.Built built = assertInstanceOf(BuildResult.Built.class,
                TestPlugins.bean(QueryInput.class).build(alex, "u:alex", 0, 250));

        dialogs.open(alex, built, LookupFilters.of("u:alex"));
        List<String> chat = AwaitReplies.reply(server, alex);

        assertEquals(4, chat.size(), chat.toString());
        assertEquals("----- Hawkeye results -----", chat.getFirst());
        assertTrue(chat.subList(1, 4).stream().allMatch(line -> line.contains("Alex broke stone")), chat.toString());

        dialogs.open(alex, assertInstanceOf(BuildResult.Built.class,
                TestPlugins.bean(QueryInput.class).build(alex, "u:alex #count", 0, 250)), LookupFilters.of("u:alex"));
        assertEquals(List.of("Matching events: 3"), AwaitReplies.reply(server, alex));
        assertEquals(0, alex.dialogCount());
    }

    /** Presses a button and waits for the dialog it leads to. */
    private @NotNull ShownDialog press(@NotNull ShownDialog dialog, @NotNull String label,
            @NotNull Map<String, String> texts, @NotNull Map<String, Boolean> toggles) {
        dialog.press(label, texts, toggles);
        return alex.awaitDialog(server);
    }

    /** What a client sends for the form: every text field, empty unless given. */
    private static @NotNull Map<String, String> fields(@NotNull Map<String, String> typed) {
        Map<String, String> texts = new HashMap<>();
        for (String key : List.of(LookupFilters.PLAYERS, LookupFilters.TIME, LookupFilters.RADIUS,
                LookupFilters.ACTIONS, LookupFilters.INCLUDE, LookupFilters.EXCLUDE, LookupFilters.SERVERS)) {
            texts.put(key, typed.getOrDefault(key, ""));
        }
        return texts;
    }

    /** A server that can show dialogs but refuses this one. */
    private static final class RefusingScreens implements DialogScreens {

        @Override
        public boolean supported() {
            return true;
        }

        @Override
        public boolean show(@NotNull Player player, @NotNull DialogScreen screen) {
            return false;
        }
    }
}
