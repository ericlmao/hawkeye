package gg.moonrise.hawkeye.command;

import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import gg.moonrise.engine.paper.command.PaperCommand;
import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.support.TestCommandManager;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.ui.lookup.AwaitReplies;
import gg.moonrise.moss.paper.MossPaper;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;
import org.bukkit.permissions.PermissionAttachment;
import org.incendo.cloud.annotations.Command;
import org.incendo.cloud.exception.NoPermissionException;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Every command path refuses a player without its permission, and only that permission lets them through. */
public class CommandPermissionsTest {

    /** Each declared command (its {@code @Command} syntax): a line that runs it and the permission it needs. */
    private static final Map<String, Row> COMMANDS = Map.ofEntries(
            entry("hawkeye", new Row("hawkeye", Permissions.HELP)),
            entry("hawkeye help", new Row("hawkeye help", Permissions.HELP)),
            entry("hawkeye reload", new Row("hawkeye reload", Permissions.ADMIN)),
            entry("hawkeye status", new Row("hawkeye status", Permissions.ADMIN)),
            entry("hawkeye inspect", new Row("hawkeye inspect", Permissions.INSPECT)),
            entry("hawkeye lookup [parameters]", new Row("hawkeye lookup u:nobody", Permissions.LOOKUP)),
            entry("hawkeye near [radius]", new Row("hawkeye near 3", Permissions.LOOKUP)),
            entry("hawkeye page <page>", new Row("hawkeye page 2", Permissions.LOOKUP)),
            entry("hawkeye tp <world> <x> <y> <z>", new Row("hawkeye tp nowhere 0 64 0", Permissions.TELEPORT)),
            entry("hawkeye give <event> [server]", new Row("hawkeye give 1", Permissions.GIVE)),
            entry("hawkeye rollback [parameters]", new Row("hawkeye rollback t:1h r:5", Permissions.ROLLBACK)),
            entry("hawkeye restore [parameters]", new Row("hawkeye restore t:1h r:5", Permissions.ROLLBACK)),
            entry("hawkeye confirm", new Row("hawkeye confirm", Permissions.ROLLBACK)),
            entry("hawkeye apply", new Row("hawkeye apply", Permissions.ROLLBACK)),
            entry("hawkeye cancel", new Row("hawkeye cancel", Permissions.ROLLBACK)),
            entry("hawkeye undo", new Row("hawkeye undo", Permissions.ROLLBACK)),
            entry("hawkeye purge <parameters>", new Row("hawkeye purge t:30d", Permissions.PURGE)),
            entry("hawkeye import coreprotect [source]",
                    new Row("hawkeye import coreprotect missing.db", Permissions.IMPORT)),
            entry("hawkeye import status", new Row("hawkeye import status", Permissions.IMPORT)),
            entry("hawkeye import cancel", new Row("hawkeye import cancel", Permissions.IMPORT)),
            entry("hawkeye network", new Row("hawkeye network", Permissions.NETWORK)),
            entry("hawkeye errors", new Row("hawkeye errors", Permissions.ERRORS)),
            entry("hawkeye errors reviewed", new Row("hawkeye errors reviewed", Permissions.ERRORS)),
            entry("hawkeye settings", new Row("hawkeye settings", Permissions.SETTINGS)),
            entry("hawkeye dev generate <count> [days]", new Row("hawkeye dev generate 10", Permissions.DEV)),
            entry("hawkeye dev status", new Row("hawkeye dev status", Permissions.DEV)),
            entry("hawkeye dev cancel", new Row("hawkeye dev cancel", Permissions.DEV)));

    private ServerMock server;
    private TestHawkeyePlugin plugin;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        TestPlugins.awaitStorage();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void everyCommandPathRefusesAPlayerWithoutItsPermission() {
        TestCommandManager commands = RollbackTestSupport.commands();
        assertEquals(COMMANDS.keySet(), declaredCommands(), "every declared command has a row");
        commands.commands().forEach(command -> assertFalse(command.commandPermission().permissionString().isEmpty(),
                "open to everyone: " + command));
        PlayerMock steve = server.addPlayer("Steve");

        COMMANDS.forEach((syntax, row) -> {
            CompletionException refused = assertThrows(CompletionException.class,
                    () -> commands.run(steve, row.input()), syntax);
            assertInstanceOf(NoPermissionException.class, refused.getCause(), syntax);

            PermissionAttachment granted = steve.addAttachment(plugin, row.permission(), true);
            try {
                commands.run(steve, row.input());
            } catch (CompletionException failed) {
                assertFalse(failed.getCause() instanceof NoPermissionException,
                        syntax + " needs only " + row.permission() + ": " + failed.getCause());
            } finally {
                steve.removeAttachment(granted);
            }
        });
        AwaitReplies.quiet(server, steve);
    }

    private static @NotNull Set<String> declaredCommands() {
        return MossPaper.CONTEXT.getBeansOfType(PaperCommand.class).values().stream()
                .flatMap(bean -> Arrays.stream(bean.getClass().getMethods()))
                .map(method -> method.getAnnotation(Command.class))
                .filter(Objects::nonNull)
                .map(Command::value)
                .collect(Collectors.toSet());
    }

    /**
     * One command.
     *
     * @param input      a command line that runs it
     * @param permission the permission it needs
     */
    private record Row(@NotNull String input, @NotNull String permission) {
    }
}
