package gg.moonrise.hawkeye.util.position;

import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Chest;
import org.jetbrains.annotations.NotNull;

/** Where the halves of a double chest stand, worked out from the block data of one of them. */
public final class DoubleChests {

    private DoubleChests() {
    }

    /**
     * Where a half's other half stands: clockwise of the side it faces for a left one, else counter-clockwise.
     *
     * @param half the block data of a left or right half
     * @return the side of it the other half is on
     */
    public static @NotNull BlockFace otherHalf(@NotNull Chest half) {
        boolean left = half.getType() == Chest.Type.LEFT;
        return switch (half.getFacing()) {
            case NORTH -> left ? BlockFace.EAST : BlockFace.WEST;
            case EAST -> left ? BlockFace.SOUTH : BlockFace.NORTH;
            case SOUTH -> left ? BlockFace.WEST : BlockFace.EAST;
            default -> left ? BlockFace.NORTH : BlockFace.SOUTH;
        };
    }
}
