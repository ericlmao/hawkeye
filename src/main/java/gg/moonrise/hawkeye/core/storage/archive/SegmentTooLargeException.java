package gg.moonrise.hawkeye.core.storage.archive;

import java.io.Serial;

/** An encoded segment that the database server does not take in one statement: fewer events have to share one. */
final class SegmentTooLargeException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    SegmentTooLargeException(int events, long bytes, long limit) {
        super("a segment of " + events + " event(s) takes a statement of " + bytes + " bytes, and the server's "
                + "max_allowed_packet of " + limit + " has no room for it");
    }
}
