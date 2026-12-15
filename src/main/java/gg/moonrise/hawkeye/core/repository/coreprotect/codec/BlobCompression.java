package gg.moonrise.hawkeye.core.repository.coreprotect.codec;

/**
 * Stands in for the fork's configuration-bound compression settings, which {@link ColdSegmentCodec}'s
 * encoder asks for. The import only decodes; the encoder is used by tests that build a packed database.
 */
final class BlobCompression {

    private BlobCompression() {
    }

    static boolean isAvailable() {
        return true;
    }

    static int storageLevel() {
        return 3;
    }
}
