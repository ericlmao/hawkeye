package gg.moonrise.hawkeye.entity.query;

/** The order a lookup lists its events in. Rollbacks, restores and counts ignore it. */
public enum LookupOrder {

    /** The newest event first: the default. */
    NEWEST_FIRST,
    /** The oldest event first ({@code #oldest}). */
    OLDEST_FIRST;

    /**
     * Whether this is {@link #NEWEST_FIRST}.
     *
     * @return {@code true} for newest first
     */
    public boolean newestFirst() {
        return this == NEWEST_FIRST;
    }
}
