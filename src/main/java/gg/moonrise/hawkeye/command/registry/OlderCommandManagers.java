package gg.moonrise.hawkeye.command.registry;

import gg.moonrise.hawkeye.util.compat.ConditionalOnMissingApi;
import gg.moonrise.hawkeye.util.compat.NewerApi;
import gg.moonrise.moss.spring.SpringComponent;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.plugin.java.JavaPlugin;
import org.incendo.cloud.CommandManager;
import org.jetbrains.annotations.NotNull;

/** {@link CommandManagers} before Paper 1.21.8, where the plugin-engine's manager cannot be created. */
@Slf4j
@SpringComponent
@ConditionalOnMissingApi(NewerApi.BLOCK_PREDICATE_ARGUMENT)
public final class OlderCommandManagers implements CommandManagers {

    @Override
    public @NotNull CommandManager<CommandSourceStack> create(@NotNull JavaPlugin plugin) {
        BrigadierCommandManager manager = new BrigadierCommandManager(plugin.getPluginMeta());
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> publish(manager, event.registrar()));
        return manager;
    }

    /** Paper stops the server when a handler of its commands event throws; Hawkeye without commands still records. */
    private static void publish(@NotNull BrigadierCommandManager manager, @NotNull Commands registrar) {
        try {
            manager.publish(registrar);
        } catch (RuntimeException | LinkageError e) {
            log.error("The commands could not be given to the server", e);
        }
    }
}
