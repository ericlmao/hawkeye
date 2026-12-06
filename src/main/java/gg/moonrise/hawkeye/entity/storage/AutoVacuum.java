package gg.moonrise.hawkeye.entity.storage;

/**
 * SQLite's {@code auto_vacuum} mode: whether a database gives the pages its deletes free back to the file
 * system.
 */
public enum AutoVacuum {

    /** 0: free pages stay in the file (reused by later writes) until a {@code VACUUM}. */
    NONE,

    /** 1: every commit moves free pages to the end of the file and truncates it. */
    FULL,

    /** 2: free pages are kept until {@code PRAGMA incremental_vacuum} releases them. */
    INCREMENTAL;

    /**
     * The mode of a {@code PRAGMA auto_vacuum} value.
     *
     * @param value 0, 1 or 2
     * @return the mode; {@link #NONE} for anything unknown
     */
    public static AutoVacuum of(int value) {
        return switch (value) {
            case 1 -> FULL;
            case 2 -> INCREMENTAL;
            default -> NONE;
        };
    }
}
