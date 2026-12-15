package gg.moonrise.hawkeye.core.repository.coreprotect.codec;

import org.jetbrains.annotations.NotNull;

/**
 * What the packed reader needs from {@link ColdSegmentCodec} beyond its public methods, so the vendored
 * file stays as the fork wrote it.
 */
public final class SegmentFrames {

    private SegmentFrames() {
    }

    /**
     * Where each unit's share of the payload frame starts, for a segment that keeps its payload beside its
     * units instead of in one frame.
     *
     * @param directory the segment's scalar frame (a directory)
     * @return the start of each unit's share, by unit number
     * @throws IllegalArgumentException when the directory cannot be read
     */
    public static int @NotNull [] payloadStarts(byte @NotNull [] directory) {
        return ColdSegmentCodec.unitPayloadStarts(directory);
    }
}
