package gg.moonrise.hawkeye.core.repository.archive;

import java.io.Serial;
import java.sql.SQLException;

/** A segment was deleted or replaced after it was listed, so its body cannot be read any more. */
public final class SegmentGoneException extends SQLException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * A segment that no longer exists.
     *
     * @param segment the segment id
     */
    public SegmentGoneException(long segment) {
        super("segment " + segment + " does not exist");
    }
}
