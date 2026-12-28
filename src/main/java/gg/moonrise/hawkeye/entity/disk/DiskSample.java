package gg.moonrise.hawkeye.entity.disk;

/**
 * The free space of the disk at one time, what the trend is worked out from.
 *
 * @param millis    when it was measured, Unix milliseconds
 * @param freeBytes the free bytes then
 */
public record DiskSample(long millis, long freeBytes) {
}
