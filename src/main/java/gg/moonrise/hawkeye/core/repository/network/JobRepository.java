package gg.moonrise.hawkeye.core.repository.network;

import gg.moonrise.hawkeye.core.sql.Dialect;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.entity.job.EndedJob;
import gg.moonrise.hawkeye.entity.job.JobKind;
import gg.moonrise.hawkeye.entity.job.JobStatus;
import gg.moonrise.hawkeye.entity.job.NetworkJob;
import gg.moonrise.moss.spring.SpringComponent;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * The {@code job} table: network rollbacks and restores. A job is claimed with a conditional update
 * ({@code WHERE status = PENDING}), so exactly one attempt applies it even when the bus and the poller
 * notice it at the same time. A claimed job carries the claim in its {@code result} until it ends: whoever claimed it
 * recognizes it when the answer to the claim was lost, and nobody else ends it.
 */
@SpringComponent
public final class JobRepository {

    private static final String COLUMNS = "id, target, kind, status, issuer_server, issuer, payload, result, created, "
            + "updated";

    /** Ids per {@code IN} list. */
    private static final int IDS_PER_STATEMENT = 500;

    /**
     * Writes a pending job.
     *
     * @param connection   a connection to the target's shard
     * @param sql          the shard's SQL context
     * @param target       the target server name
     * @param kind         rollback or restore
     * @param issuerServer the issuing server's name
     * @param issuer       who asked
     * @param query        the encoded query
     * @param now          the current time
     * @return the new job's id
     * @throws SQLException when the insert fails
     */
    public long insert(@NotNull Connection connection, @NotNull Sql sql, @NotNull String target, @NotNull JobKind kind,
            @NotNull String issuerServer, @NotNull String issuer, @NotNull String query, long now) throws SQLException {
        String insert = "INSERT INTO " + sql.tables().job() + " (target, kind, status, issuer_server, issuer, payload, "
                + "created, updated) VALUES (" + Dialect.placeholders(8) + ")";
        try (PreparedStatement statement = connection.prepareStatement(insert, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, target);
            statement.setInt(2, kind.code());
            statement.setInt(3, JobStatus.PENDING.code());
            statement.setString(4, issuerServer);
            statement.setString(5, issuer);
            statement.setString(6, query);
            statement.setLong(7, now);
            statement.setLong(8, now);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("the job insert returned no id");
                }
                return keys.getLong(1);
            }
        }
    }

    /**
     * The jobs addressed to a server that have not ended, pending or running, oldest first.
     *
     * @param connection a connection to the server's home shard
     * @param sql        the shard's SQL context
     * @param target     the server name
     * @return the jobs; {@link NetworkJob#result} of a running one is the claim it runs under, or null when a build
     *         without claims started it
     * @throws SQLException when the query fails
     */
    public @NotNull List<NetworkJob> open(@NotNull Connection connection, @NotNull Sql sql, @NotNull String target)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + COLUMNS + " FROM "
                + sql.tables().job() + " WHERE target = ? AND status IN (?, ?) ORDER BY id")) {
            statement.setString(1, target);
            statement.setInt(2, JobStatus.PENDING.code());
            statement.setInt(3, JobStatus.RUNNING.code());
            return read(statement);
        }
    }

    /**
     * The results of those of some jobs that have ended. What the others were asked to do stays in the database: an
     * issuer waits for hours for a server that is off, and asks every few seconds.
     *
     * @param connection a connection to the jobs' shard
     * @param sql        the shard's SQL context
     * @param ids        job ids
     * @return the jobs that ended, done or failed
     * @throws SQLException when a query fails
     */
    public @NotNull List<EndedJob> ended(@NotNull Connection connection, @NotNull Sql sql,
            @NotNull Collection<Long> ids) throws SQLException {
        List<Long> all = List.copyOf(ids);
        List<EndedJob> ended = new ArrayList<>();
        for (int from = 0; from < all.size(); from += IDS_PER_STATEMENT) {
            List<Long> some = all.subList(from, Math.min(all.size(), from + IDS_PER_STATEMENT));
            try (PreparedStatement statement = connection.prepareStatement("SELECT id, result FROM "
                    + sql.tables().job() + " WHERE id IN (" + Dialect.placeholders(some.size())
                    + ") AND status IN (?, ?)")) {
                for (int i = 0; i < some.size(); i++) {
                    statement.setLong(i + 1, some.get(i));
                }
                statement.setInt(some.size() + 1, JobStatus.DONE.code());
                statement.setInt(some.size() + 2, JobStatus.FAILED.code());
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        ended.add(new EndedJob(rows.getLong(1), rows.getString(2)));
                    }
                }
            }
        }
        return ended;
    }

    /**
     * Claims a pending job. Repeating it changes nothing: a claim that was taken although the answer was lost, even
     * while this one waited for it, counts as this one.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param id         the job id
     * @param claim      what tells this claim from every other server's, and from those before a restart
     * @param now        the current time
     * @return {@code true} when it runs under this claim, {@code false} when it runs under another one or has ended
     * @throws SQLException when the update fails, or its answer is lost
     */
    public boolean claim(@NotNull Connection connection, @NotNull Sql sql, long id, @NotNull String claim, long now)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("UPDATE " + sql.tables().job()
                + " SET status = ?, result = ?, updated = ? WHERE id = ? "
                + "AND (status = ? OR status = ? AND result = ?)")) {
            statement.setInt(1, JobStatus.RUNNING.code());
            statement.setString(2, claim);
            statement.setLong(3, now);
            statement.setLong(4, id);
            statement.setInt(5, JobStatus.PENDING.code());
            statement.setInt(6, JobStatus.RUNNING.code());
            statement.setString(7, claim);
            return statement.executeUpdate() == 1;
        }
    }

    /**
     * Records the end of a job that still runs under a claim. Repeating it changes nothing.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param id         the job id
     * @param claim      the claim it was started with
     * @param status     {@link JobStatus#DONE} or {@link JobStatus#FAILED}
     * @param result     the counts or the reason
     * @param now        the current time
     * @return {@code false} when the job had ended already, or does not run under this claim
     * @throws SQLException when the update fails
     */
    public boolean finish(@NotNull Connection connection, @NotNull Sql sql, long id, @NotNull String claim,
            @NotNull JobStatus status, @NotNull String result, long now) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("UPDATE " + sql.tables().job()
                + " SET status = ?, result = ?, updated = ? WHERE id = ? AND status = ? AND result = ?")) {
            statement.setInt(1, status.code());
            statement.setString(2, result);
            statement.setLong(3, now);
            statement.setLong(4, id);
            statement.setInt(5, JobStatus.RUNNING.code());
            statement.setString(6, claim);
            return statement.executeUpdate() == 1;
        }
    }

    /**
     * Marks the jobs of a server that run under any other claim than its own as failed: it stopped while applying
     * them. When they were claimed does not matter, because a clock can be set back between two runs.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param target     the server whose jobs to check
     * @param claim      the claim of the server that asks: what runs under it is not abandoned
     * @param reason     the result to store
     * @param now        the current time
     * @return the number of jobs marked
     * @throws SQLException when the update fails
     */
    public int abandon(@NotNull Connection connection, @NotNull Sql sql, @NotNull String target,
            @NotNull String claim, @NotNull String reason, long now) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("UPDATE " + sql.tables().job()
                + " SET status = ?, result = ?, updated = ? WHERE target = ? AND status = ? "
                + "AND (result IS NULL OR result <> ?)")) {
            statement.setInt(1, JobStatus.FAILED.code());
            statement.setString(2, reason);
            statement.setLong(3, now);
            statement.setString(4, target);
            statement.setInt(5, JobStatus.RUNNING.code());
            statement.setString(6, claim);
            return statement.executeUpdate();
        }
    }

    /**
     * Deletes finished jobs older than a time.
     *
     * @param connection a connection
     * @param sql        the shard's SQL context
     * @param before     finished jobs last updated before this are deleted
     * @return the number deleted
     * @throws SQLException when the delete fails
     */
    public int prune(@NotNull Connection connection, @NotNull Sql sql, long before) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("DELETE FROM " + sql.tables().job()
                + " WHERE status IN (?, ?) AND updated < ?")) {
            statement.setInt(1, JobStatus.DONE.code());
            statement.setInt(2, JobStatus.FAILED.code());
            statement.setLong(3, before);
            return statement.executeUpdate();
        }
    }

    private static @NotNull List<NetworkJob> read(@NotNull PreparedStatement statement) throws SQLException {
        List<NetworkJob> jobs = new ArrayList<>();
        try (ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                Optional<JobKind> kind = JobKind.byCode(rows.getInt(3));
                Optional<JobStatus> status = JobStatus.byCode(rows.getInt(4));
                if (kind.isEmpty() || status.isEmpty()) {
                    continue;
                }
                jobs.add(new NetworkJob(rows.getLong(1), rows.getString(2), kind.get(), status.get(), rows.getString(5),
                        rows.getString(6), rows.getString(7), rows.getString(8), rows.getLong(9), rows.getLong(10)));
            }
        }
        return jobs;
    }
}
