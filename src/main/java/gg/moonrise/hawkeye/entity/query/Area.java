package gg.moonrise.hawkeye.entity.query;

import java.util.Set;
import org.jetbrains.annotations.NotNull;

/** Where a lookup, rollback or purge applies. */
public sealed interface Area {

    /** Every world of the selected servers. */
    record Everywhere() implements Area {
    }

    /**
     * One whole world.
     *
     * @param world the world name
     */
    record World(@NotNull String world) implements Area {
    }

    /**
     * Several whole worlds ({@code w:a,b}); a single world is a {@link World}, so each area has one form.
     *
     * @param worlds the world names, at least two
     */
    record Worlds(@NotNull Set<String> worlds) implements Area {

        /**
         * Copies the names.
         *
         * @param worlds the world names, at least two
         */
        public Worlds {
            worlds = Set.copyOf(worlds);
            if (worlds.size() < 2) {
                throw new IllegalArgumentException("one world is an Area.World");
            }
        }
    }

    /**
     * An axis-aligned box of blocks (a radius is a box centred on the sender), bounds inclusive.
     *
     * @param world the world name
     * @param minX  smallest x
     * @param minY  smallest y
     * @param minZ  smallest z
     * @param maxX  largest x
     * @param maxY  largest y
     * @param maxZ  largest z
     */
    record Box(@NotNull String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) implements Area {

        /**
         * Validates the bounds.
         *
         * @param world the world name
         * @param minX  smallest x
         * @param minY  smallest y
         * @param minZ  smallest z
         * @param maxX  largest x
         * @param maxY  largest y
         * @param maxZ  largest z
         */
        public Box {
            if (minX > maxX || minY > maxY || minZ > maxZ) {
                throw new IllegalArgumentException("box bounds are inverted");
            }
        }

        /**
         * Whether a block lies inside.
         *
         * @param x block x
         * @param y block y
         * @param z block z
         * @return {@code true} when inside the box
         */
        public boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        /**
         * Whether the box is two blocks side by side, as the inspector asks for a double chest.
         *
         * @return {@code true} for such a pair
         */
        public boolean isPair() {
            return minY == maxY && (long) maxX - minX + maxZ - minZ == 1;
        }
    }

    /**
     * Exactly one block (the inspector, which asks for a {@link Box} of both halves of a double chest).
     *
     * @param world the world name
     * @param x     block x
     * @param y     block y
     * @param z     block z
     */
    record Block(@NotNull String world, int x, int y, int z) implements Area {
    }
}
