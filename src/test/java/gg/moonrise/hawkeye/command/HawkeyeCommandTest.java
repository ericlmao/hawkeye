package gg.moonrise.hawkeye.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.command.registry.BrigadierCommandManager;
import gg.moonrise.hawkeye.command.registry.HawkeyeCommandRegistry;
import gg.moonrise.hawkeye.config.message.DevMessages;
import gg.moonrise.hawkeye.config.message.GeneralMessages;
import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.config.provider.ReloadResult;
import gg.moonrise.hawkeye.core.diagnostic.ConsoleLines;
import gg.moonrise.hawkeye.core.queue.event.EventWriter;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.disk.DiskMonitor;
import gg.moonrise.hawkeye.core.service.network.NetworkJobService;
import gg.moonrise.hawkeye.core.service.purge.PurgeEvents;
import gg.moonrise.hawkeye.core.service.settings.ConfigReloadService;
import gg.moonrise.hawkeye.core.service.status.StatusService;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archiver;
import gg.moonrise.hawkeye.core.storage.archive.SpaceReclaimer;
import gg.moonrise.hawkeye.support.HeldEnvironment;
import gg.moonrise.hawkeye.support.RefusedWrites;
import gg.moonrise.hawkeye.support.TestCommandManager;
import gg.moonrise.hawkeye.support.TestCommandSource;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.ui.disk.DiskNotices;
import gg.moonrise.hawkeye.ui.lookup.AwaitReplies;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;
import org.bukkit.command.RemoteConsoleCommandSender;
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
        assertEquals(List.of("Hawkeye configuration reloaded."), AwaitReplies.reply(server, console));

        TestPlugins.writeConfig(plugin, "server:\n  name: other\n");
        TestPlugins.writeFile(plugin, "commands.yml", "root-aliases: [co]\n");
        commands.run(console, "hawkeye reload");
        List<String> restart = AwaitReplies.reply(server, console);
        assertEquals(2, restart.size(), restart.toString());
        assertTrue(restart.get(1).contains("server"), restart.get(1));
        assertEquals(TestPlugins.awaitStorage().node().scope(),
                TestPlugins.bean(HawkeyeConfigProvider.class).get().server().effectiveWorldScope(),
                "queued events must stay in the registered scope until restart");
        assertTrue(restart.get(1).contains("commands.yml"), restart.get(1));

        TestPlugins.writeConfig(plugin, "server:\n  name: 'Not Valid!'\n");
        commands.run(console, "hawkeye reload");
        List<String> replies = AwaitReplies.reply(server, console);
        assertEquals(1, replies.size());
        assertTrue(replies.getFirst().startsWith("The configuration could not be reloaded"), replies.getFirst());
        assertTrue(replies.getFirst().contains("server.name"), replies.getFirst());

        TestPlugins.writeConfig(plugin, valid);
        TestPlugins.writeFile(plugin, "commands.yml", "root-aliases: ['core protect']\n");
        commands.run(console, "hawkeye reload");
        List<String> alias = AwaitReplies.reply(server, console);
        assertEquals(1, alias.size(), alias.toString());
        assertTrue(alias.getFirst().contains("commands.yml: root-aliases: 'core protect'"), alias.getFirst());
    }

    @Test
    public void aReloadHeldUpByTheDiskLeavesTheServerThreadFreeAndAnswersThereOnceTheValuesAreActive()
            throws Exception {
        HeldEnvironment disk = new HeldEnvironment();
        HawkeyeConfigProvider config = new HawkeyeConfigProvider(plugin, disk);
        ConfigReloadService reloads = new ConfigReloadService(config);
        HawkeyeCommand command = new HawkeyeCommand(plugin, config, reloads, TestPlugins.bean(StatusService.class),
                TestPlugins.bean(ServerThreads.class), TestPlugins.bean(DiskNotices.class));
        TestPlugins.writeConfig(plugin, HeldEnvironment.CONFIG);
        config.load();
        TestPlugins.writeConfig(plugin, HeldEnvironment.CONFIG + "lookup:\n  page-size: 20\n");
        String logger = HawkeyeCommand.class.getName();
        Level level = LogManager.getLogger(logger).getLevel();
        Configurator.setLevel(logger, Level.INFO);
        try (ConsoleLines log = ConsoleLines.attach()) {
            disk.hold();
            command.reload(new TestCommandSource(console));
            disk.awaitHeld();
            server.getScheduler().performOneTick();
            assertEquals(List.of(), TestPlugins.drain(console), "answered before the values are active");
            disk.release();
            awaitEarlier(reloads);
            assertEquals(List.of(), TestPlugins.drain(console), "answered off the sender's thread");
            assertEquals(20, config.get().lookup().pageSize());
            assertEquals(List.of("Hawkeye configuration reloaded."), AwaitReplies.reply(server, console));

            List<String> remote = new CopyOnWriteArrayList<>();
            disk.hold();
            command.reload(new TestCommandSource(rcon(remote)));
            List<String> started = List.of("Reloading the configuration; the server log says how it went.");
            assertEquals(started, remote);
            disk.awaitHeld();
            disk.release();
            awaitEarlier(reloads);
            server.getScheduler().performOneTick();
            assertEquals(started, remote, "a late reply answers the next RCON command");

            reloads.shutdown();
            command.reload(new TestCommandSource(rcon(remote)));
            assertEquals(2, remote.size(), remote.toString());
            assertTrue(remote.getLast().startsWith("The configuration could not be reloaded"), "nothing was started");
            assertEquals(List.of("INFO Reload requested by Rcon done",
                    "INFO Reload requested by Rcon not done: the plugin is shutting down"), log.of(logger).stream()
                    .map(event -> event.getLevel() + " " + event.getMessage().getFormattedMessage()).toList(),
                    "a warning when the server stops would become an error report");
        } finally {
            Configurator.setLevel(logger, level);
            disk.close();
            reloads.shutdown();
        }
    }

    /** Reloads once more: by then the ones before are through, and their answers wait for the sender's thread. */
    private static void awaitEarlier(@NotNull ConfigReloadService reloads) throws Exception {
        assertInstanceOf(ReloadResult.Reloaded.class, reloads.reload().get(20, TimeUnit.SECONDS));
    }

    @Test
    public void statusShowsEveryFigureAndWhyEventsAreNotSavedAlsoWhenNoneIsWaiting() throws Exception {
        Database database = TestPlugins.awaitStorage().home().database();
        TestPlugins.flush();
        List<String> healthy = status();
        assertTrue(healthy.stream().anyMatch(line -> line.endsWith("on SQLITE: connected")), healthy.toString());
        assertTrue(healthy.stream().anyMatch(line -> line.contains("Server: server")), healthy.toString());
        assertTrue(healthy.stream().anyMatch(line -> line.contains("Queue:")), healthy.toString());
        assertTrue(healthy.stream().anyMatch(line -> line.contains("Archive: 0 event(s) in 0 segment(s), 0 B")),
                healthy.toString());
        assertTrue(healthy.stream().anyMatch(line -> line.startsWith("Database file: ") && line.contains("free pages")),
                healthy.toString());
        assertTrue(healthy.contains("Archiving: oldest waiting event none waiting; last successful run not since "
                + "start"), healthy.toString());
        assertTrue(healthy.stream().noneMatch(line -> line.contains("Archiving failed")), healthy.toString());

        EventWriter writer = TestPlugins.bean(EventWriter.class);
        try (RefusedWrites refused = RefusedWrites.ofHeartbeats(database)) {
            stillConnecting().status(new TestCommandSource(console));
            List<String> connecting = statusReply();
            assertTrue(connecting.contains("Server: server (node 0) on SQLITE: connecting"), connecting.toString());
            assertTrue(connecting.stream().anyMatch(line -> line.startsWith("Archive: ? event(s) in ? segment(s), ?;")),
                    connecting.toString());
            assertTrue(connecting.stream().noneMatch(line -> line.startsWith("Database file:")),
                    connecting.toString());
            assertTrue(connecting.contains("Archiving: oldest waiting event ?; last successful run not since start"),
                    connecting.toString());
            assertTrue(writer.stats().failure().isEmpty(), "a save cannot end before there is a database");

            List<String> replies = status();
            assertTrue(replies.stream().anyMatch(line -> line.contains("connected, but events are not being saved (")
                    && line.contains(RefusedWrites.REASON)), replies.toString());
            assertTrue(replies.stream().anyMatch(line -> line.startsWith("Not saving since ")
                    && line.contains("0 event(s) wait, 0 of them on disk.")), replies.toString());
        }
        // The writer tries again by itself; asked right after a failed attempt, it would still tell about that one.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (writer.stats().failure().isPresent() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        PurgeEvents.write(Duration.ofDays(40), "world", 1);
        List<String> recovered = status();
        assertTrue(recovered.stream().anyMatch(line -> line.endsWith("on SQLITE: connected")), recovered.toString());
        assertTrue(recovered.stream().anyMatch(line -> line.startsWith("Archiving: oldest waiting event 5w5d ago;")),
                recovered.toString());
    }

    private @NotNull List<String> status() {
        commands.run(console, "hawkeye status");
        return statusReply();
    }

    private @NotNull List<String> statusReply() {
        return AwaitReplies.until(server, console,
                received -> received.stream().anyMatch(line -> line.contains("Archive:"))
                        && received.stream().anyMatch(line -> line.contains("Archiving:")));
    }

    /** The command as it is before the server has reached its database. */
    private @NotNull HawkeyeCommand stillConnecting() {
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        StatusService status = new StatusService(TestPlugins.stillConnecting(plugin, config),
                TestPlugins.bean(EventWriter.class), config, TestPlugins.bean(Archive.class),
                TestPlugins.bean(NetworkJobService.class), TestPlugins.bean(HawkeyeExecutors.class),
                TestPlugins.bean(Archiver.class), TestPlugins.bean(SpaceReclaimer.class),
                TestPlugins.bean(DiskMonitor.class));
        return new HawkeyeCommand(plugin, config, TestPlugins.bean(ConfigReloadService.class), status,
                TestPlugins.bean(ServerThreads.class), TestPlugins.bean(DiskNotices.class));
    }

    /** MockBukkit has no remote console sender; this one has a name and keeps what it is told. */
    private static @NotNull RemoteConsoleCommandSender rcon(@NotNull List<String> told) {
        return (RemoteConsoleCommandSender) Proxy.newProxyInstance(HawkeyeCommandTest.class.getClassLoader(),
                new Class<?>[] {RemoteConsoleCommandSender.class}, (proxy, method, args) -> {
                    if (method.getName().equals("sendMessage")) {
                        told.add(PlainTextComponentSerializer.plainText().serialize((Component) args[0]));
                    }
                    return method.getName().equals("getName") ? "Rcon" : null;
                });
    }
}
