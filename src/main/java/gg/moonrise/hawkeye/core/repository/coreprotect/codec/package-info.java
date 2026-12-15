/**
 * The segment codec of the {@code ericlmao/CoreProtect} fork (its SQLite "packed" storage layout), copied
 * from the fork at commit {@code 3ad67ab} (2026-11-14) with only the package line changed:
 * {@code ColdSegmentCodec}, {@code SegmentFilter} and {@code ColdSegmentReadCounter} are the fork's files
 * and keep its style. They read every segment format the fork itself still reads (codec versions 1 to 4).
 * {@link gg.moonrise.hawkeye.core.repository.coreprotect.codec.SegmentFrames} and
 * {@code BlobCompression} are Hawkeye's. Used by {@code core.repository.coreprotect.packed}.
 */
package gg.moonrise.hawkeye.core.repository.coreprotect.codec;
