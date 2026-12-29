package gg.moonrise.hawkeye.core.sql;

import java.sql.SQLException;

/**
 * How a read of many statements is cancelled: a lookup past its timeout interrupts its thread
 * ({@code Future.cancel(true)}), and the read asks here before its next statement. No statement is cancelled from
 * another thread, so none that a later user of the pooled connection runs can be hit.
 */
public final class Interruption {

    private Interruption() {
    }

    /**
     * Ends the read when its thread was interrupted; the thread stays interrupted.
     *
     * @throws SQLException when it was (SQL state {@code 70100}, a cancelled statement)
     */
    public static void check() throws SQLException {
        if (Thread.currentThread().isInterrupted()) {
            throw new SQLException("cancelled: the reading thread was interrupted", "70100");
        }
    }
}
