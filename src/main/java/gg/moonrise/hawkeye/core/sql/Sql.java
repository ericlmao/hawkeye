package gg.moonrise.hawkeye.core.sql;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import org.jetbrains.annotations.NotNull;

/**
 * What a repository needs to build statements for a shard.
 *
 * @param dialect             the engine
 * @param tables              the table names
 * @param ownPrepareThreshold whether the operator's parameters say when PostgreSQL prepares a statement for good
 */
public record Sql(@NotNull Dialect dialect, @NotNull Tables tables, boolean ownPrepareThreshold) {

    /**
     * Has PostgreSQL plan a statement for the values it is executed with ({@link Dialect#planForValues}), unless the
     * operator's parameters set {@code prepareThreshold}.
     *
     * @param statement the statement, before it is executed
     * @throws SQLException when the statement is closed
     */
    public void planForValues(@NotNull PreparedStatement statement) throws SQLException {
        if (!ownPrepareThreshold) {
            dialect.planForValues(statement);
        }
    }
}
