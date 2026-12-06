package gg.moonrise.hawkeye.entity.storage;

import org.jetbrains.annotations.NotNull;

/**
 * How far a data migration (a background rewrite of stored events, {@code data_migration}) got.
 *
 * @param phase       the part it works on
 * @param bound       the largest archive segment id it rewrites (fixed when the segments phase begins)
 * @param nextSegment the smallest segment id it has not looked at yet
 */
public record MigrationProgress(@NotNull Phase phase, long bound, long nextSegment) {

    /** The parts of a migration, in order; the codes are stored. */
    public enum Phase {
        /** The hot table. */
        HOT(0),
        /** The archive segments up to the bound. */
        SEGMENTS(1),
        /** Finished. */
        DONE(2);

        private final int code;

        Phase(int code) {
            this.code = code;
        }

        /**
         * The stored code.
         *
         * @return 0 to 2
         */
        public int code() {
            return code;
        }

        /**
         * The phase of a stored code.
         *
         * @param code the code
         * @return the phase; an unknown code is {@link #DONE}, so a newer build's state never makes this one
         *         rewrite anything
         */
        public static @NotNull Phase of(int code) {
            for (Phase phase : values()) {
                if (phase.code == code) {
                    return phase;
                }
            }
            return DONE;
        }
    }

    /**
     * Whether the migration has finished.
     *
     * @return {@code true} once done
     */
    public boolean done() {
        return phase == Phase.DONE;
    }
}
