package gg.moonrise.hawkeye.core.sql;

import java.sql.SQLException;
import java.sql.Statement;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Lets another thread stop a long statement (a {@code VACUUM}) while it runs. The running thread
 * registers each statement before executing it ({@link #running}); {@link #cancel} cancels the registered
 * one (sqlite-jdbc calls {@code sqlite3_interrupt}, and SQLite rolls the statement back) and makes every
 * later registration throw, so nothing new starts after a cancel.
 */
@Slf4j
public final class StatementCancel {

    private @Nullable Statement statement;
    private boolean cancelled;

    /**
     * Registers the statement about to run.
     *
     * @param next the statement
     * @throws SQLException when {@link #cancel} was called already
     */
    public synchronized void running(@NotNull Statement next) throws SQLException {
        if (cancelled) {
            throw new SQLException("cancelled");
        }
        statement = next;
    }

    /** Forgets the registered statement once it ended. */
    public synchronized void done() {
        statement = null;
    }

    /**
     * Whether a statement is registered now.
     *
     * @return {@code true} while one runs
     */
    public synchronized boolean active() {
        return statement != null;
    }

    /**
     * Whether {@link #cancel} was called.
     *
     * @return {@code true} once cancelled
     */
    public synchronized boolean cancelled() {
        return cancelled;
    }

    /** Cancels the running statement, if any, and every later one. Never throws. */
    public synchronized void cancel() {
        cancelled = true;
        if (statement != null) {
            try {
                statement.cancel();
            } catch (SQLException | RuntimeException e) {
                log.debug("Could not cancel a running statement", e);
            }
        }
    }
}
