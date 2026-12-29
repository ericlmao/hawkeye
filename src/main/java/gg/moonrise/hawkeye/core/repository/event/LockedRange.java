package gg.moonrise.hawkeye.core.repository.event;

/** What {@link EventRepository#lockUnchanged} found in the id range of rows that were read before. */
public enum LockedRange {

    /** One of the rows was deleted or its flags changed. */
    CHANGED,

    /** All rows are as they were read, with others among them that were written later. */
    SHARED,

    /** All rows are as they were read, and nothing else is in their range. */
    ALONE
}
