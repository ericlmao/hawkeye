package gg.moonrise.hawkeye.core.service.rollback.apply;

import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Chest;
import org.jetbrains.annotations.NotNull;

/**
 * Keeps the two halves of a double chest in step. The server turns the half that is left into a single chest when
 * the other one breaks, and joins a chest placed next to it, without a block event for either. A rollback sets
 * blocks without physics, so it has to do the same.
 */
final class ChestHalves {

    private ChestHalves() {
    }

    /**
     * The other half of a double chest.
     *
     * @param block a block
     * @return the half it is joined to, or empty when it is no half of a double chest
     */
    static @NotNull Optional<Block> other(@NotNull Block block) {
        return half(block.getBlockData()).map(chest -> block.getRelative(side(chest)))
                .filter(neighbour -> reachable(neighbour) && joins(neighbour, block));
    }

    /**
     * Fits a block that was just set to the chests beside it.
     *
     * @param block    the block, in its new state
     * @param previous the half that belonged to what stood here before
     */
    static void fit(@NotNull Block block, @NotNull Optional<Block> previous) {
        if (block.getBlockData() instanceof Chest chest) {
            if (chest.getType() == Chest.Type.SINGLE) {
                joinHalf(block, chest);
            } else {
                Block neighbour = block.getRelative(side(chest));
                if (reachable(neighbour) && matches(neighbour.getBlockData(), chest)
                        && neighbour.getBlockData() instanceof Chest single && single.getType() == Chest.Type.SINGLE) {
                    set(neighbour, single, opposite(chest.getType()));
                }
            }
        }
        previous.filter(half -> other(half).isEmpty()).ifPresent(half -> half(half.getBlockData())
                .ifPresent(chest -> set(half, chest, Chest.Type.SINGLE)));
    }

    /** Joins a single chest to a half beside it that is turned towards it. */
    private static void joinHalf(@NotNull Block block, @NotNull Chest chest) {
        for (Chest.Type type : new Chest.Type[] {Chest.Type.LEFT, Chest.Type.RIGHT}) {
            Chest joined = (Chest) chest.clone();
            joined.setType(type);
            Block neighbour = block.getRelative(side(joined));
            if (reachable(neighbour) && half(neighbour.getBlockData()).filter(half -> half.getType() == opposite(type)
                    && matches(half, chest)).isPresent()) {
                block.setBlockData(joined, false);
                return;
            }
        }
    }

    /** Whether a block is the half of a double chest that the other block completes. */
    private static boolean joins(@NotNull Block neighbour, @NotNull Block block) {
        return block.getBlockData() instanceof Chest chest && half(neighbour.getBlockData())
                .filter(half -> half.getType() == opposite(chest.getType()) && matches(half, chest)).isPresent();
    }

    private static @NotNull Optional<Chest> half(@NotNull BlockData data) {
        return data instanceof Chest chest && chest.getType() != Chest.Type.SINGLE ? Optional.of(chest)
                : Optional.empty();
    }

    private static boolean matches(@NotNull BlockData data, @NotNull Chest chest) {
        return data.getMaterial() == chest.getMaterial() && data instanceof Chest other
                && other.getFacing() == chest.getFacing();
    }

    private static void set(@NotNull Block block, @NotNull Chest chest, Chest.@NotNull Type type) {
        chest.setType(type);
        block.setBlockData(chest, false);
    }

    private static Chest.@NotNull Type opposite(Chest.@NotNull Type type) {
        return type == Chest.Type.LEFT ? Chest.Type.RIGHT : Chest.Type.LEFT;
    }

    /** Where a half's other half stands: clockwise of the side it faces for a left one. */
    private static @NotNull BlockFace side(@NotNull Chest chest) {
        boolean left = chest.getType() == Chest.Type.LEFT;
        return switch (chest.getFacing()) {
            case NORTH -> left ? BlockFace.EAST : BlockFace.WEST;
            case EAST -> left ? BlockFace.SOUTH : BlockFace.NORTH;
            case SOUTH -> left ? BlockFace.WEST : BlockFace.EAST;
            default -> left ? BlockFace.NORTH : BlockFace.SOUTH;
        };
    }

    /** Whether this thread may look at a neighbour; its chunk is loaded when it may and is not yet. */
    private static boolean reachable(@NotNull Block block) {
        World world = block.getWorld();
        int chunkX = block.getX() >> 4;
        int chunkZ = block.getZ() >> 4;
        if (world.isChunkLoaded(chunkX, chunkZ)) {
            return true;
        }
        if (!Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ)) {
            return false;
        }
        world.getChunkAt(chunkX, chunkZ);
        return true;
    }
}
