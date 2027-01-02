package gg.moonrise.hawkeye.command.registry;

import gg.moonrise.engine.commands.paper.PaperCommandManager;
import gg.moonrise.hawkeye.util.compat.ConditionalOnApi;
import gg.moonrise.hawkeye.util.compat.NewerApi;
import gg.moonrise.moss.spring.SpringComponent;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.execution.ExecutionCoordinator;
import org.jetbrains.annotations.NotNull;

/** {@link CommandManagers} on Paper 1.21.8 and later: the plugin-engine's {@link PaperCommandManager}. */
@SpringComponent
@ConditionalOnApi(NewerApi.BLOCK_PREDICATE_ARGUMENT)
public final class EngineCommandManagers implements CommandManagers {

    @Override
    public @NotNull CommandManager<CommandSourceStack> create(@NotNull JavaPlugin plugin) {
        return PaperCommandManager.builder()
                .executionCoordinator(ExecutionCoordinator.simpleCoordinator())
                .buildOnEnable(plugin);
    }
}
