package gg.moonrise.hawkeye.command.registry;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.incendo.cloud.CommandManager;
import org.jetbrains.annotations.NotNull;

/**
 * Creates the command manager this server can run: the plugin-engine's from Paper 1.21.8 on
 * ({@code EngineCommandManagers}), Hawkeye's {@link BrigadierCommandManager} before ({@link OlderCommandManagers}).
 * Both run handlers on the calling thread.
 */
public interface CommandManagers {

    /**
     * Creates a manager without commands, which gives the commands registered with it to the server every time Paper
     * asks for them (at startup and when a datapack reload rebuilds them).
     *
     * @param plugin the plugin that owns the commands, while it is being enabled
     * @return the manager
     */
    @NotNull CommandManager<CommandSourceStack> create(@NotNull JavaPlugin plugin);
}
