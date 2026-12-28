package gg.moonrise.hawkeye.support;

import gg.moonrise.hawkeye.core.sql.Database;
import java.sql.SQLException;
import java.sql.Statement;
import org.jetbrains.annotations.NotNull;

/** Makes the test database refuse writes, as a full disk does, until it is closed. */
public final class RefusedWrites implements AutoCloseable {

    /** What the database says. */
    public static final String REASON = "database or disk is full";

    private static final String TRIGGER = "refused_writes";

    private final @NotNull Database database;

    private RefusedWrites(@NotNull Database database) {
        this.database = database;
    }

    /**
     * Refuses new events; everything else can still be written.
     *
     * @param database the SQLite database
     * @return ends it when closed
     * @throws SQLException when the database already refuses the trigger
     */
    public static @NotNull RefusedWrites ofEvents(@NotNull Database database) throws SQLException {
        return refuse(database, "INSERT ON " + database.sql().tables().event());
    }

    /**
     * Refuses this server's heartbeat, the write that is made when there is no event to store.
     *
     * @param database the SQLite database
     * @return ends it when closed
     * @throws SQLException when the database already refuses the trigger
     */
    public static @NotNull RefusedWrites ofHeartbeats(@NotNull Database database) throws SQLException {
        return refuse(database, "UPDATE ON " + database.sql().tables().server());
    }

    /**
     * Refuses the renewal and the taking over of leases.
     *
     * @param database the SQLite database
     * @return ends it when closed
     * @throws SQLException when the database already refuses the trigger
     */
    public static @NotNull RefusedWrites ofLeases(@NotNull Database database) throws SQLException {
        return refuse(database, "UPDATE ON " + database.sql().tables().lease());
    }

    @Override
    public void close() throws SQLException {
        execute(database, "DROP TRIGGER " + TRIGGER);
    }

    private static @NotNull RefusedWrites refuse(@NotNull Database database, @NotNull String write)
            throws SQLException {
        execute(database, "CREATE TRIGGER " + TRIGGER + " BEFORE " + write + " BEGIN SELECT RAISE(ABORT, '" + REASON
                + "'); END");
        return new RefusedWrites(database);
    }

    private static void execute(@NotNull Database database, @NotNull String statementSql) throws SQLException {
        database.transaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                return statement.execute(statementSql);
            }
        });
    }
}
