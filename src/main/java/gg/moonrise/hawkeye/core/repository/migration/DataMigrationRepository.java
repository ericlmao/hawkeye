package gg.moonrise.hawkeye.core.repository.migration;

import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.entity.storage.MigrationProgress;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * The {@code data_migration} table: one row per migration that rewrites stored events in the background,
 * created with its first state by the schema version that introduces the migration.
 */
@SpringComponent
public final class DataMigrationRepository {

    /**
     * A migration's progress.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param name       the migration
     * @return its progress, or empty when the database has no row for it
     * @throws SQLException when the query fails
     */
    public @NotNull Optional<MigrationProgress> find(@NotNull Connection connection, @NotNull Sql sql,
            @NotNull String name) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT phase, bound, next_segment FROM "
                + sql.tables().dataMigration() + " WHERE name = ?")) {
            statement.setString(1, name);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(new MigrationProgress(MigrationProgress.Phase.of(rows.getInt(1)), rows.getLong(2),
                        rows.getLong(3)));
            }
        }
    }

    /**
     * Stores a migration's progress.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param name       the migration, whose row exists
     * @param progress   how far it got
     * @throws SQLException when the statement fails
     */
    public void save(@NotNull Connection connection, @NotNull Sql sql, @NotNull String name,
            @NotNull MigrationProgress progress) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("UPDATE " + sql.tables().dataMigration()
                + " SET phase = ?, bound = ?, next_segment = ? WHERE name = ?")) {
            statement.setInt(1, progress.phase().code());
            statement.setLong(2, progress.bound());
            statement.setLong(3, progress.nextSegment());
            statement.setString(4, name);
            statement.executeUpdate();
        }
    }
}
