package gg.moonrise.hawkeye.core.service.rollback.apply;

import gg.moonrise.hawkeye.core.service.rollback.plan.ItemBlocks;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;

/**
 * Answers {@link ItemBlocks} from the block types of this server: a detached default state of the material
 * tells whether {@link BlockInventories} would find items in it. Asked once per material, from any thread.
 */
@SpringComponent
public final class HolderBlocks implements ItemBlocks {

    private final Map<Material, Boolean> known = new ConcurrentHashMap<>();

    @Override
    public boolean holdsItems(@NotNull String state) {
        int properties = state.indexOf('[');
        Material material = Material.matchMaterial(properties < 0 ? state : state.substring(0, properties));
        return material != null && holdsItems(material);
    }

    /**
     * Whether blocks of a type hold items.
     *
     * @param material the type
     * @return {@code false} for a block without an inventory and for anything that is no block
     */
    public boolean holdsItems(@NotNull Material material) {
        return known.computeIfAbsent(material, type -> type.isBlock()
                && BlockInventories.holdsItems(type.createBlockData().createBlockState()));
    }
}
