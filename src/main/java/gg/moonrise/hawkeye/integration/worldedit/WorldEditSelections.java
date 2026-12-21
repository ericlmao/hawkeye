package gg.moonrise.hawkeye.integration.worldedit;

import gg.moonrise.hawkeye.core.service.query.Selections;
import gg.moonrise.hawkeye.core.service.query.WorldSelection;
import gg.moonrise.moss.spring.SpringComponent;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * {@link Selections} over WorldEdit (or FastAsyncWorldEdit, which has the same API), an optional integration: the
 * plugin is looked up when {@code #worldedit} is used and called through reflection, so Hawkeye neither depends on
 * it at build time nor needs it installed. Its classes are loaded from its own plugin's class loader (a Paper
 * plugin cannot see another plugin's classes otherwise). The calls are WorldEdit 7's stable API:
 * {@code BukkitAdapter.adapt(Player)}, {@code WorldEdit.getInstance().getSessionManager().get(actor)},
 * {@code LocalSession.getSelectionWorld()} and {@code getSelection(World)}, then the region's minimum and maximum
 * points. Anything that fails (an incomplete selection, a changed API) reads as no selection.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class WorldEditSelections implements Selections {

    private static final String[] PLUGIN_NAMES = {"WorldEdit", "FastAsyncWorldEdit"};
    private static final String CUBOID = "com.sk89q.worldedit.regions.CuboidRegion";

    private final @NotNull JavaPlugin plugin;

    @Override
    public @NotNull WorldSelection of(@NotNull CommandSender sender) {
        Plugin worldEdit = worldEdit();
        if (worldEdit == null) {
            return new WorldSelection.Unavailable();
        }
        if (!(sender instanceof Player player)) {
            return new WorldSelection.None();
        }
        try {
            ClassLoader loader = worldEdit.getClass().getClassLoader();
            Class<?> adapter = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter", true, loader);
            Object actor = adapter.getMethod("adapt", Player.class).invoke(null, player);
            Class<?> worldEditClass = Class.forName("com.sk89q.worldedit.WorldEdit", true, loader);
            Object instance = worldEditClass.getMethod("getInstance").invoke(null);
            Object manager = call(instance, "getSessionManager");
            Method get = find(manager.getClass(), "get", Class.forName("com.sk89q.worldedit.session.SessionOwner",
                    true, loader));
            Object session = get.invoke(manager, actor);
            Object world = call(session, "getSelectionWorld");
            if (world == null) {
                return new WorldSelection.None();
            }
            Method selection = find(session.getClass(), "getSelection",
                    Class.forName("com.sk89q.worldedit.world.World", true, loader));
            Object region = selection.invoke(session, world);
            if (!Class.forName(CUBOID, true, loader).isInstance(region)) {
                return new WorldSelection.NotCuboid(region.getClass().getSimpleName());
            }
            Object min = call(region, "getMinimumPoint");
            Object max = call(region, "getMaximumPoint");
            String name = (String) call(world, "getName");
            return new WorldSelection.Cuboid(name, axis(min, "x"), axis(min, "y"), axis(min, "z"), axis(max, "x"),
                    axis(max, "y"), axis(max, "z"));
        } catch (InvocationTargetException e) {
            // IncompleteRegionException and the like: the player has not selected both corners.
            return new WorldSelection.None();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            log.debug("Could not read the WorldEdit selection of {}: {}", sender.getName(), e.toString());
            return new WorldSelection.None();
        }
    }

    private @Nullable Plugin worldEdit() {
        for (String name : PLUGIN_NAMES) {
            Plugin found = plugin.getServer().getPluginManager().getPlugin(name);
            if (found != null && found.isEnabled()) {
                return found;
            }
        }
        return null;
    }

    private static @Nullable Object call(@NotNull Object target, @NotNull String method)
            throws ReflectiveOperationException {
        return find(target.getClass(), method).invoke(target);
    }

    /** A public method by name and parameter types, from the class or the public types it implements. */
    private static @NotNull Method find(@NotNull Class<?> type, @NotNull String name, @NotNull Class<?>... parameters)
            throws NoSuchMethodException {
        Method method = type.getMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    /** A {@code BlockVector3} coordinate: {@code x()} from WorldEdit 7.3, {@code getX()} before. */
    private static int axis(@NotNull Object vector, @NotNull String axis) throws ReflectiveOperationException {
        String upper = axis.toUpperCase(Locale.ROOT);
        for (String name : new String[] {axis, "get" + upper, "getBlock" + upper}) {
            try {
                return ((Number) find(vector.getClass(), name).invoke(vector)).intValue();
            } catch (NoSuchMethodException e) {
                // Try the older name.
            }
        }
        throw new NoSuchMethodException(vector.getClass().getName() + "." + axis + "()");
    }
}
