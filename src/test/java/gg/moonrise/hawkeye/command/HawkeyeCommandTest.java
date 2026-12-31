package gg.moonrise.hawkeye.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.command.registry.BrigadierCommandManager;
import gg.moonrise.hawkeye.command.registry.HawkeyeCommandRegistry;
import gg.moonrise.hawkeye.config.message.DevMessages;
import gg.moonrise.hawkeye.config.message.GeneralMessages;
import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.event.EventWriter;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.support.RefusedWrites;
import gg.moonrise.hawkeye.support.TestCommandManager;
import gg.moonrise.hawkeye.support.TestCommandSource;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.ui.lookup.AwaitReplies;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.incendo.cloud.internal.CommandNode;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.command.brigadier.PaperCommandsMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class HawkeyeCommandTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private TestCommandManager commands;
    private ConsoleCommandSenderMock console;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        commands = TestPlugins.commands();
        console = server.getConsoleSender();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void theRootShowsTheVersionAndHelpListsTheDevCommandsOnlyInDevModeAndOnlyToThoseWhoMayUseThem() {
        commands.run(console, "hawkeye");
        List<String> info = TestPlugins.drain(console);
        assertEquals(1, info.size());
        assertTrue(info.getFirst().contains(plugin.getPluginMeta().getVersion()), info.getFirst());

        List<String> general = new GeneralMessages().getHelp();
        List<String> dev = new DevMessages().getHelp();
        PlayerMock steve = server.addPlayer("Steve");
        steve.addAttachment(plugin, Permissions.HELP, true);
        TestPlugins.drain(steve);

        commands.run(console, "he help");
        List<String> off = TestPlugins.drain(console);
        assertEquals(general.size(), off.size(), off.toString());
        assertTrue(off.stream().noneMatch(line -> line.contains("/he dev")), off.toString());

        TestPlugins.writeConfig(plugin, "dev-mode:\n  enabled: true\n");
        TestPlugins.reload();
        TestCommandManager reloaded = TestPlugins.commands();

        reloaded.run(console, "he help");
        List<String> on = TestPlugins.drain(console);
        assertEquals(general.size() + dev.size(), on.size(), on.toString());
        assertEquals(off, on.subList(0, general.size()));
        assertEquals(List.of("/he dev generate <count> [days] - dev mode: write fake history",
                "/he dev status - dev mode: how generating goes", "/he dev cancel - dev mode: stop generating"),
                on.subList(general.size(), on.size()));

        reloaded.run(steve, "he help");
        assertEquals(off, TestPlugins.drain(steve), "no hawkeye.dev, no dev lines");

        steve.addAttachment(plugin, Permissions.DEV, true);
        reloaded.run(steve, "he help");
        assertEquals(on, TestPlugins.drain(steve));
    }

    @Test
    public void subcommandAliasesAreLiteralsOfTheirOwnAndCommandsYmlAddsRootAndSubcommandAliases() {
        // Brigadier drops aliases of non-root literals, so each subcommand alias is a literal of its own.
        CommandNode<CommandSourceStack> root = commands.commandTree().getNamedNode(Permissions.ROOT);
        Set<String> names = new HashSet<>();
        for (CommandNode<CommandSourceStack> child : root.children()) {
            String name = child.component().name();
            names.add(name);
            // Cloud adds a literal's own name back as an alias when several commands share it.
            assertTrue(child.component().alternativeAliases().stream().allMatch(name::equals),
                    name + " " + child.component().alternativeAliases());
        }
        assertTrue(names.containsAll(Set.of("inspect", "i", "lookup", "l", "rollback", "rb", "restore", "rs")),
                names.toString());

        TestPlugins.writeFile(plugin, "commands.yml",
                "root-aliases: [he, co]\nsubcommand-aliases:\n  help: [h, commands]\n");
        TestPlugins.reload();
        TestCommandManager aliased = TestPlugins.commands();
        int helpLines = new GeneralMessages().getHelp().size();

        aliased.run(console, "co h");
        assertEquals(helpLines, TestPlugins.drain(console).size());
        aliased.run(console, "he commands");
        assertEquals(helpLines, TestPlugins.drain(console).size());
        aliased.run(console, "hawkeye help");
        assertEquals(helpLines, TestPlugins.drain(console).size());
    }

    @Test
    public void theServerRunsEveryNameOfACommandHidesItWithoutItsPermissionAndRepliesWhenItFails() {
        // MockBukkit has none of Minecraft's classes, so registering must not need any: Cloud's PaperCommandManager
        // did, and Paper 26.4 without ArgumentTypeInfos had no Hawkeye command at all.
        PlayerMock steve = server.addPlayer("Steve");
        steve.addAttachment(plugin, Permissions.HELP, true);
        assertServerCommands(steve);

        // The server got the engine's manager; one before Paper 1.21.8 gets Hawkeye's own, with the same commands.
        BrigadierCommandManager older = new BrigadierCommandManager(plugin.getPluginMeta());
        TestPlugins.bean(HawkeyeCommandRegistry.class).register(older);
        older.command(older.commandBuilder("fail").handler(context -> {
            throw new IllegalStateException("broken");
        }));
        PaperCommandsMock.INSTANCE.newDispatcher();
        PaperCommandsMock.INSTANCE.setCurrentContext(plugin);
        older.publish(PaperCommandsMock.INSTANCE);
        assertServerCommands(steve);
        server.dispatchCommand(console, "fail");
        assertEquals(1, TestPlugins.drain(console).size(), "the sender is told");
    }

    /** Runs commands through the server's own dispatch and checks what {@code helper}, who may only use help, sees. */
    private void assertServerCommands(@NotNull PlayerMock helper) {
        int helpLines = new GeneralMessages().getHelp().size();
        String namespace = plugin.getName().toLowerCase(Locale.ROOT) + ":";
        for (String line : List.of("hawkeye help", "he help", namespace + "hawkeye help", namespace + "he help")) {
            server.dispatchCommand(console, line);
            assertEquals(helpLines, TestPlugins.drain(console).size(), line);
        }
        server.dispatchCommand(console, "he rs w:nowhere");
        assertEquals(List.of("This server has no world called nowhere."), TestPlugins.drain(console));

        CommandSourceStack source = new TestCommandSource(helper);
        com.mojang.brigadier.tree.CommandNode<CommandSourceStack> root =
                PaperCommandsMock.INSTANCE.getDispatcherInternal().getRoot().getChild("he");
        assertTrue(root.getChild("help").canUse(source));
        assertFalse(root.getChild("rollback").canUse(source), "hidden from the client");
    }

    @Test
    public void reloadReportsBothOutcomesNamesRestartOnlySectionsAndTheFileThatFailed() throws IOException {
        String valid = Files.readString(plugin.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE));
        commands.run(console, "hawkeye reload");
        assertEquals(List.of("Hawkeye configuration reloaded."), TestPlugins.drain(console));

        TestPlugins.writeConfig(plugin, "server:\n  name: other\n");
        TestPlugins.writeFile(plugin, "commands.yml", "root-aliases: [co]\n");
        commands.run(console, "hawkeye reload");
        List<String> restart = TestPlugins.drain(console);
        assertEquals(2, restart.size(), restart.toString());
        assertTrue(restart.get(1).contains("server"), restart.get(1));
        assertEquals(TestPlugins.awaitStorage().node().scope(),
                TestPlugins.bean(HawkeyeConfigProvider.class).get().server().effectiveWorldScope(),
                "queued events must stay in the registered scope until restart");
        assertTrue(restart.get(1).contains("commands.yml"), restart.get(1));

        TestPlugins.writeConfig(plugin, "server:\n  name: 'Not Valid!'\n");
        commands.run(console, "hawkeye reload");
        List<String> replies = TestPlugins.drain(console);
        assertEquals(1, replies.size());
        assertTrue(replies.getFirst().startsWith("The configuration could not be reloaded"), replies.getFirst());
        assertTrue(replies.getFirst().contains("server.name"), replies.getFirst());

        TestPlugins.writeConfig(plugin, valid);
        TestPlugins.writeFile(plugin, "commands.yml", "root-aliases: ['core protect']\n");
        commands.run(console, "hawkeye reload");
        List<String> alias = TestPlugins.drain(console);
        assertEquals(1, alias.size(), alias.toString());
        assertTrue(alias.getFirst().contains("commands.yml: root-aliases: 'core protect'"), alias.getFirst());
    }

    @Test
    public void statusShowsTheServerQueueArchiveDatabaseFileAndHowArchivingKeepsUp() {
        TestPlugins.awaitStorage();
        commands.run(console, "hawkeye status");
        List<String> replies = AwaitReplies.until(server, console,
                received -> received.stream().anyMatch(line -> line.contains("Archive:"))
                        && received.stream().anyMatch(line -> line.contains("Archiving:")));
        assertTrue(replies.stream().anyMatch(line -> line.contains("Server: server")), replies.toString());
        assertTrue(replies.stream().anyMatch(line -> line.contains("Queue:")), replies.toString());
        assertTrue(replies.stream().anyMatch(line -> line.contains("Archive: 0 event(s) in 0 segment(s), 0 B")),
                replies.toString());
        assertTrue(replies.stream().anyMatch(line -> line.startsWith("Database file: ") && line.contains("free pages")),
                replies.toString());
        assertTrue(replies.stream().anyMatch(line -> line.contains("Archiving: oldest waiting event")
                && line.contains("last successful run not since start")), replies.toString());
        assertTrue(replies.stream().noneMatch(line -> line.contains("Archiving failed")), replies.toString());
    }

    @Test
    public void statusShowsWhyEventsAreNotSavedAlsoWhenNoneIsWaiting() throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        TestPlugins.flush();
        assertTrue(status().stream().anyMatch(line -> line.endsWith("on SQLITE: connected")));

        try (RefusedWrites refused = RefusedWrites.ofHeartbeats(database)) {
            List<String> replies = status();
            assertTrue(replies.stream().anyMatch(line -> line.contains("connected, but events are not being saved (")
                    && line.contains(RefusedWrites.REASON)), replies.toString());
            assertTrue(replies.stream().anyMatch(line -> line.startsWith("Not saving since ")
                    && line.contains("0 event(s) wait, 0 of them on disk.")), replies.toString());
        }
        // The writer tries again by itself; asked right after a failed attempt, it would still tell about that one.
        EventWriter writer = TestPlugins.bean(EventWriter.class);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (writer.stats().failure().isPresent() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertTrue(status().stream().anyMatch(line -> line.endsWith("on SQLITE: connected")));
    }

    private @NotNull List<String> status() {
        commands.run(console, "hawkeye status");
        return AwaitReplies.until(server, console,
                received -> received.stream().anyMatch(line -> line.contains("Archiving:")));
    }
}
