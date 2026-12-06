package gg.moonrise.hawkeye.entity.storage;

import org.jetbrains.annotations.NotNull;

/**
 * How a SQLite database file is used, from {@code PRAGMA page_size}, {@code page_count},
 * {@code freelist_count} and {@code auto_vacuum}. Cheap to read: four header values, never a scan.
 *
 * @param pageSize   bytes per page
 * @param pageCount  pages in the database (the main file's size once checkpointed)
 * @param freePages  pages on the free list (unused, kept in the file)
 * @param autoVacuum the auto-vacuum mode
 */
public record SqliteUsage(long pageSize, long pageCount, long freePages, @NotNull AutoVacuum autoVacuum) {

    /**
     * The database's size.
     *
     * @return page count times page size, in bytes
     */
    public long fileBytes() {
        return pageCount * pageSize;
    }

    /**
     * The bytes of free pages.
     *
     * @return free pages times page size
     */
    public long freeBytes() {
        return freePages * pageSize;
    }

    /**
     * The bytes in use: the file without its free pages, about what a {@code VACUUM} would leave.
     *
     * @return file bytes minus free bytes
     */
    public long liveBytes() {
        return fileBytes() - freeBytes();
    }
}
