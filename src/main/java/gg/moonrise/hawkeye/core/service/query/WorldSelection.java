package gg.moonrise.hawkeye.core.service.query;

import org.jetbrains.annotations.NotNull;

/** What {@code #worldedit} finds for a sender: their WorldEdit selection, or why there is none to use. */
public sealed interface WorldSelection {

    /** Neither WorldEdit nor FastAsyncWorldEdit is installed. */
    record Unavailable() implements WorldSelection {
    }

    /** The sender has no complete selection (the console never has one). */
    record None() implements WorldSelection {
    }

    /**
     * A selection of another shape (a polygon, a sphere ...): only a cuboid is used, never its bounding box, so a
     * rollback cannot reach beyond what was selected.
     *
     * @param shape the selection's kind, as WorldEdit names its region class
     */
    record NotCuboid(@NotNull String shape) implements WorldSelection {
    }

    /**
     * A cuboid selection, bounds inclusive.
     *
     * @param world the world name
     * @param minX  smallest x
     * @param minY  smallest y
     * @param minZ  smallest z
     * @param maxX  largest x
     * @param maxY  largest y
     * @param maxZ  largest z
     */
    record Cuboid(@NotNull String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ)
            implements WorldSelection {
    }
}
