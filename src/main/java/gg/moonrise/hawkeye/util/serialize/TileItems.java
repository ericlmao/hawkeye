package gg.moonrise.hawkeye.util.serialize;

import com.destroystokyo.paper.profile.PlayerProfile;
import io.papermc.paper.block.TileStateInventoryHolder;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.Nameable;
import org.bukkit.block.Banner;
import org.bukkit.block.Beacon;
import org.bukkit.block.Beehive;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.BrushableBlock;
import org.bukkit.block.Campfire;
import org.bukkit.block.CommandBlock;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.DecoratedPot;
import org.bukkit.block.Jigsaw;
import org.bukkit.block.Jukebox;
import org.bukkit.block.Lockable;
import org.bukkit.block.Skull;
import org.bukkit.block.Structure;
import org.bukkit.block.TileState;
import org.bukkit.block.TrialSpawner;
import org.bukkit.block.Vault;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.loot.Lootable;
import org.jetbrains.annotations.NotNull;

/**
 * A block's own data (a spawner's mob, a head's owner, a banner's patterns, a chest's name or the loot nobody has
 * generated yet, a plugin's persistent data) carried by the item that places the block. Going through an item keeps the
 * data in the form Paper serializes and its data fixers upgrade ({@link ItemBytes}), without touching server internals.
 *
 * <p>Left out on purpose: the items a block holds, which are recorded slot by slot, and the bees of a hive and
 * the food on a campfire, which leave the block when it breaks and would come back twice.
 */
@Slf4j
public final class TileItems {

    private TileItems() {
    }

    /**
     * Reads a block's data. Copies what it takes, so the block may change or go afterwards.
     *
     * @param state the block's state, live or a snapshot
     * @return an item carrying the data, or empty when the block has none worth keeping
     */
    public static @NotNull Optional<ItemStack> of(@NotNull BlockState state) {
        if (!(state instanceof TileState tile) || !hasData(tile)) {
            return Optional.empty();
        }
        ItemStack item = new ItemStack(tile.getBlockData().getPlacementMaterial());
        return item.editMeta(meta -> read(tile, meta)) ? Optional.of(item) : Optional.empty();
    }

    /**
     * Writes data read by {@link #of} to a block of the same kind, keeping its block state. The items the block
     * holds are cleared. Another kind of block is left alone.
     *
     * @param block the block, already set
     * @param item  the item carrying the data
     */
    public static void write(@NotNull Block block, @NotNull ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        switch (block.getState()) {
            case Skull skull when meta instanceof SkullMeta from -> {
                PlayerProfile owner = from.getPlayerProfile();
                if (owner != null) {
                    skull.setPlayerProfile(owner);
                }
                skull.setNoteBlockSound(from.getNoteBlockSound());
                from.getPersistentDataContainer().copyTo(skull.getPersistentDataContainer(), true);
                skull.update(true, false);
            }
            case Banner banner when meta instanceof BannerMeta from -> {
                banner.setPatterns(from.getPatterns());
                banner.customName(from.displayName());
                from.getPersistentDataContainer().copyTo(banner.getPersistentDataContainer(), true);
                banner.update(true, false);
            }
            case TileState tile when meta instanceof BlockStateMeta from -> {
                BlockState placed = from.getBlockState().copy(tile.getLocation());
                placed.setBlockData(tile.getBlockData());
                placed.update(true, false);
            }
            default -> log.debug("No {} at {} to write recorded block data to", item.getType(), block.getLocation());
        }
    }

    private static boolean hasData(@NotNull TileState state) {
        return switch (state) {
            case Beehive hive -> false;
            case Campfire campfire -> false;
            case Jukebox jukebox -> false;
            case CreatureSpawner spawner -> true;
            case TrialSpawner spawner -> true;
            case Vault vault -> true;
            case CommandBlock command -> true;
            case Structure structure -> true;
            case Jigsaw jigsaw -> true;
            case Beacon beacon -> true;
            case BrushableBlock suspicious -> true;
            case DecoratedPot pot -> true;
            case Skull skull -> skull.getPlayerProfile() != null || skull.getNoteBlockSound() != null
                    || isMarked(skull);
            case Banner banner -> !banner.getPatterns().isEmpty() || isMarked(banner);
            default -> isMarked(state) || state instanceof Lootable loot && loot.getLootTable() != null;
        };
    }

    /** Whether a block was named or locked, or a plugin stored something in it. */
    private static boolean isMarked(@NotNull TileState state) {
        return state instanceof Nameable nameable && nameable.customName() != null
                || state instanceof Lockable lockable && lockable.isLocked()
                || !state.getPersistentDataContainer().isEmpty();
    }

    private static void read(@NotNull TileState state, @NotNull ItemMeta meta) {
        switch (state) {
            case Skull skull when meta instanceof SkullMeta to -> {
                to.setPlayerProfile(skull.getPlayerProfile());
                to.setNoteBlockSound(skull.getNoteBlockSound());
                skull.getPersistentDataContainer().copyTo(to.getPersistentDataContainer(), true);
            }
            case Banner banner when meta instanceof BannerMeta to -> {
                to.setPatterns(banner.getPatterns());
                to.displayName(banner.customName());
                banner.getPersistentDataContainer().copyTo(to.getPersistentDataContainer(), true);
            }
            case TileStateInventoryHolder holder when meta instanceof BlockStateMeta to -> {
                TileStateInventoryHolder emptied = (TileStateInventoryHolder) holder.copy();
                emptied.getSnapshotInventory().clear();
                to.setBlockState(emptied);
            }
            default -> {
                if (meta instanceof BlockStateMeta to) {
                    to.setBlockState(state);
                }
            }
        }
    }
}
