package gg.moonrise.hawkeye.command.registry;

import gg.moonrise.engine.commands.bukkit.internal.BukkitHelper;
import io.papermc.paper.command.brigadier.CommandRegistrationFlag;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.SenderMapper;
import org.incendo.cloud.brigadier.CloudBrigadierCommand;
import org.incendo.cloud.brigadier.CloudBrigadierManager;
import org.incendo.cloud.execution.ExecutionCoordinator;
import org.incendo.cloud.internal.CommandNode;
import org.incendo.cloud.internal.CommandRegistrationHandler;
import org.jetbrains.annotations.NotNull;

/**
 * Cloud's command manager on Paper's own Brigadier API for servers before Paper 1.21.8, running handlers on the
 * calling thread.
 *
 * <p>The plugin-engine's {@code PaperCommandManager} cannot be created there: it maps parsers Hawkeye never uses to
 * argument types those servers lack. This manager uses only the Paper API that 1.21.1 has and no server class:
 * Hawkeye's arguments are words, numbers and text, which Brigadier knows itself. It registers no Bukkit parsers
 * (worlds, items, selectors), so a command must not use one while these servers are supported; an argument that needs
 * one brings its own {@code CloudArgument}.
 */
@Slf4j
public final class BrigadierCommandManager extends CommandManager<CommandSourceStack> {

    private final @NotNull PluginMeta plugin;
    private final @NotNull CloudBrigadierManager<CommandSourceStack, CommandSourceStack> brigadier;

    /**
     * Creates a manager without commands.
     *
     * @param plugin the plugin that owns the commands
     */
    public BrigadierCommandManager(@NotNull PluginMeta plugin) {
        super(ExecutionCoordinator.simpleCoordinator(), CommandRegistrationHandler.nullCommandRegistrationHandler());
        this.plugin = plugin;
        this.brigadier = new CloudBrigadierManager<>(this, SenderMapper.identity());
        registerDefaultExceptionHandlers(
                message -> message.first().sender().getSender().sendMessage(Component.text(
                        message.first().formatCaption(message.second(), message.third()), NamedTextColor.RED)),
                failure -> log.error(failure.first(), failure.second()));
    }

    @Override
    public boolean hasPermission(@NotNull CommandSourceStack sender, @NotNull String permission) {
        return sender.getSender().hasPermission(permission);
    }

    /**
     * Gives every command to the server. Paper asks again whenever it rebuilds its commands (a datapack reload), so
     * this runs more than once; no command can be added after the first time.
     *
     * @param registrar the server's commands, from {@code LifecycleEvents.COMMANDS}
     */
    public void publish(@NotNull Commands registrar) {
        lockRegistration();
        for (CommandNode<CommandSourceStack> root : commandTree().rootNodes()) {
            // Flattened: every alias gets the whole tree instead of a redirect, as Cloud registers them.
            registrar.registerWithFlags(plugin,
                    brigadier.literalBrigadierNodeFactory().createNode(root.component().name(), root,
                            new CloudBrigadierCommand<>(this, brigadier,
                                    input -> BukkitHelper.stripNamespace(plugin.getName(), input)),
                            (sender, permission) -> testPermission(sender, permission).allowed()),
                    description(root).orElse(null),
                    List.copyOf(root.component().alternativeAliases()),
                    Set.of(CommandRegistrationFlag.FLATTEN_ALIASES));
        }
    }

    /** The description of the first command at or below {@code node}, which the server's help shows for the root. */
    private static @NotNull Optional<String> description(@NotNull CommandNode<CommandSourceStack> node) {
        if (node.command() != null) {
            return Optional.of(BukkitHelper.description(node.command()));
        }
        return node.children().stream()
                .map(BrigadierCommandManager::description)
                .flatMap(Optional::stream)
                .findFirst();
    }
}
