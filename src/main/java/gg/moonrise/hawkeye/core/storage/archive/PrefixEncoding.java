package gg.moonrise.hawkeye.core.storage.archive;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * Encodes the longest prefix of an archiving pass's rows that encodes at all. When encoding throws (a row that
 * fails validation, a payload frame above the frame limit, a segment the server cannot store), the first half is
 * tried, and so on down to one row; a single row that still fails is reported, so the pass can leave it in the hot
 * table and go on after it instead of failing the same way on every run.
 */
public final class PrefixEncoding {

    private PrefixEncoding() {
    }

    /**
     * Encodes the longest prefix (halving) of the rows that encodes.
     *
     * @param rows    the rows, oldest first, at least one
     * @param encoder encodes a list of rows
     * @return the encoded segment of a prefix, or the first row when even it alone fails
     * @throws SQLException when the encoder's own database read fails (never retried)
     */
    public static @NotNull Result encode(@NotNull List<EventRow> rows, @NotNull Encoder encoder) throws SQLException {
        List<EventRow> tried = rows;
        while (true) {
            try {
                return new Result.Encoded(encoder.encode(tried));
            } catch (RuntimeException e) {
                if (tried.size() == 1) {
                    return new Result.Poisoned(tried.getFirst(),
                            Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName()));
                }
                tried = tried.subList(0, tried.size() / 2);
            }
        }
    }

    /** Encodes rows as one segment. */
    @FunctionalInterface
    public interface Encoder {

        /**
         * Encodes.
         *
         * @param rows the rows
         * @return the segment
         * @throws SQLException when a database read fails
         */
        @NotNull PreparedSegment encode(@NotNull List<EventRow> rows) throws SQLException;
    }

    /** What {@link #encode} gave. */
    public sealed interface Result {

        /**
         * A prefix encoded.
         *
         * @param segment the segment (its rows are the prefix)
         */
        record Encoded(@NotNull PreparedSegment segment) implements Result {
        }

        /**
         * The first row cannot be encoded even alone.
         *
         * @param row    the row
         * @param reason why
         */
        record Poisoned(@NotNull EventRow row, @NotNull String reason) implements Result {
        }
    }
}
