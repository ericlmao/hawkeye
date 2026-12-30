package gg.moonrise.hawkeye.core.sql;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

/**
 * One shard's connection pool with its dialect and table names. Borrow connections only through
 * {@link #read} and {@link #transaction}, which always return them. On SQLite every transaction takes
 * the database's write lock when it begins ({@code BEGIN IMMEDIATE}), so a transaction that reads before
 * it writes can never find its snapshot stale; the server engines lock rows with {@code FOR UPDATE}.
 *
 * <p>A gate lets one piece of work have the database to itself ({@link #exclusive}, a SQLite
 * {@code VACUUM}): {@link #read} and {@link #transaction} pass it shared, before they borrow a connection,
 * and wait while exclusive work runs or is waiting to run. A thread may nest them (shared passes are
 * re-entrant, also inside exclusive work).
 */
@Slf4j
public final class Database implements AutoCloseable {

    /** What a transaction on PostgreSQL begins with when it reads after it waited ({@link #lockingTransaction}). */
    static final String READ_COMMITTED = "SET TRANSACTION ISOLATION LEVEL READ COMMITTED";

    private static final Duration HOUSEKEEPING_ANSWER = Duration.ofSeconds(60);

    private final @NotNull String name;
    private final @NotNull Dialect dialect;
    private final @NotNull Tables tables;
    private final @NotNull HikariDataSource dataSource;
    private final @NotNull AutoCloseable closer;
    private final ReentrantReadWriteLock gate;
    /** The longest silence of the server before a connection is given up, in milliseconds; 0 for no limit. */
    private final int answerMillis;
    /** Whether work in auto-commit mode is a transaction on PostgreSQL, where only those can be limited. */
    private final boolean brief;
    /** {@link Sql#ownPrepareThreshold}. */
    private final boolean ownPrepareThreshold;

    /**
     * Wraps a pool.
     *
     * @param name       the shard name
     * @param dialect    the engine
     * @param tables     the table names
     * @param dataSource the pool
     * @param closer     closes the pool
     */
    public Database(@NotNull String name, @NotNull Dialect dialect, @NotNull Tables tables,
            @NotNull HikariDataSource dataSource, @NotNull AutoCloseable closer) {
        this(name, dialect, tables, dataSource, closer, false);
    }

    /** Wraps a pool whose parameters may say when PostgreSQL prepares a statement for good. */
    Database(@NotNull String name, @NotNull Dialect dialect, @NotNull Tables tables,
            @NotNull HikariDataSource dataSource, @NotNull AutoCloseable closer, boolean ownPrepareThreshold) {
        this(name, dialect, tables, dataSource, closer, new ReentrantReadWriteLock(), 0, false, ownPrepareThreshold);
    }

    private Database(@NotNull String name, @NotNull Dialect dialect, @NotNull Tables tables,
            @NotNull HikariDataSource dataSource, @NotNull AutoCloseable closer, @NotNull ReentrantReadWriteLock gate,
            int answerMillis, boolean brief, boolean ownPrepareThreshold) {
        this.name = name;
        this.dialect = dialect;
        this.tables = tables;
        this.dataSource = dataSource;
        this.closer = closer;
        this.gate = gate;
        this.answerMillis = answerMillis;
        this.brief = brief;
        this.ownPrepareThreshold = ownPrepareThreshold;
    }

    /**
     * This database, for work that must not wait for ever on a connection that is dead: after a network failure
     * nothing tells the driver so, and it would wait until the system gives the connection up, a quarter of an hour or
     * more. A connection on which the server is silent for longer fails and is closed. It shares the pool and
     * {@link #exclusive}. SQLite has no such connection and is not limited.
     *
     * <p>PostgreSQL and MySQL do not notice that a client is gone while its statement waits for a lock: every one given
     * up would keep a connection of the server until the lock is free. So the server ends such a statement before the
     * limit is reached. On MySQL and MariaDB the session's lock timeouts do that for a {@link #read} and a
     * {@link #transaction}; they are set back afterwards, and a stricter timeout stays as it is. On PostgreSQL a
     * {@link #transaction} has a limit of its own. A {@link #read} there has none: nothing outside a transaction can be
     * limited without changing the session, which a connection pooler hands to others.
     *
     * <p>The limit counts while an answer is waited for. A statement that is still being sent into a dead connection
     * fails only when the system gives up.
     *
     * @param limit the longest silence
     * @return the limited view; closing it closes the pool
     */
    public @NotNull Database answeringWithin(@NotNull Duration limit) {
        return new Database(name, dialect, tables, dataSource, closer, gate, Math.toIntExact(limit.toMillis()), false,
                ownPrepareThreshold);
    }

    /**
     * This database for the small statements of the maintenance thread: many jobs share that thread, so none may hold
     * it for as long as a dead connection lasts.
     *
     * @return {@link #housekeeping(Duration)} within a minute
     */
    public @NotNull Database housekeeping() {
        return housekeeping(HOUSEKEEPING_ANSWER);
    }

    /**
     * {@link #answeringWithin} for a few small statements. A {@link #read} is one transaction on PostgreSQL, so the
     * server ends its statements there too: given up every minute, they would take all its connections while a table is
     * locked. Each statement sees what was committed before it ({@link #lockingTransaction}). Not for work whose
     * statements have to be committed one by one.
     *
     * @param limit the longest silence
     * @return the limited view; closing it closes the pool
     */
    public @NotNull Database housekeeping(@NotNull Duration limit) {
        return new Database(name, dialect, tables, dataSource, closer, gate, Math.toIntExact(limit.toMillis()), true,
                ownPrepareThreshold);
    }

    /** Whether the other one uses the same pool: a view of a database with a time limit is that database. */
    @Override
    public boolean equals(Object other) {
        return other instanceof Database database && database.dataSource == dataSource;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(dataSource);
    }

    /**
     * The shard name.
     *
     * @return {@code home} or the configured remote shard name
     */
    public @NotNull String name() {
        return name;
    }

    /**
     * The engine.
     *
     * @return the dialect
     */
    public @NotNull Dialect dialect() {
        return dialect;
    }

    /**
     * The table names.
     *
     * @return the tables
     */
    public @NotNull Tables tables() {
        return tables;
    }

    /**
     * The dialect and table names together, as repositories take them.
     *
     * @return the SQL context
     */
    public @NotNull Sql sql() {
        return new Sql(dialect, tables, ownPrepareThreshold);
    }

    /**
     * Runs work on a connection in auto-commit mode (but see {@link #housekeeping(Duration)}).
     *
     * @param work the work
     * @param <T>  the result type
     * @return the work's result
     * @throws SQLException when borrowing or the work fails
     */
    public <T> T read(@NotNull SqlWork<T> work) throws SQLException {
        Lock shared = gate.readLock();
        shared.lock();
        try (Connection connection = connect()) {
            if (brief && dialect == Dialect.POSTGRESQL) {
                // Its statements see what others commit in between, as they would in auto-commit mode.
                return jdbc(connection, begins(work, true));
            }
            return endsLockWaits() ? endingLockWaits(connection, work) : work.run(connection);
        } finally {
            shared.unlock();
        }
    }

    /**
     * Runs work in one transaction: committed when it returns, rolled back when it throws anything (an
     * {@link Error} too). The connection goes back to the pool in auto-commit mode either way.
     *
     * <p>On SQLite the transaction begins with {@code BEGIN IMMEDIATE}: it waits (under the busy timeout)
     * for the write lock and takes its snapshot only once it holds it. A plain deferred {@code BEGIN}
     * would read from a snapshot first and, in WAL mode, fail its first write with
     * {@code SQLITE_BUSY_SNAPSHOT} at once whenever another connection committed meanwhile; the busy
     * timeout does not help there and a retry of the same transaction cannot succeed. The JDBC connection
     * stays in auto-commit mode around the explicit statements: sqlite-jdbc's {@code commit()} and
     * {@code rollback()} begin the next transaction straight away, which with an immediate transaction
     * mode would take the write lock again after every one. The other engines use JDBC's transaction
     * calls and roll back before auto-commit is restored (under JDBC restoring it commits an open
     * transaction).
     *
     * @param work the work
     * @param <T>  the result type
     * @return the work's result
     * @throws SQLException when borrowing, beginning (on SQLite: the write lock not free within the busy
     *                      timeout), the work or the commit fails
     */
    public <T> T transaction(@NotNull SqlWork<T> work) throws SQLException {
        return transaction(work, false);
    }

    /**
     * {@link #transaction} for work that waits for a lock and then reads what its holder changed. On PostgreSQL that
     * needs {@code READ COMMITTED}, where every statement sees what was committed before it. It is the default there,
     * but an operator can set another one for the server, the database or the role: the transaction then keeps the view
     * of its first statement, and misses what was committed while that one waited. It is asked for in the transaction,
     * so neither the session nor the pool changes. MySQL and MariaDB take their view at the first plain read, so the
     * work must lock before it. On SQLite every transaction holds the write lock from the start.
     *
     * @param work the work
     * @param <T>  the result type
     * @return the work's result
     * @throws SQLException when borrowing, beginning, the work or the commit fails
     */
    public <T> T lockingTransaction(@NotNull SqlWork<T> work) throws SQLException {
        return transaction(work, true);
    }

    private <T> T transaction(@NotNull SqlWork<T> work, boolean locking) throws SQLException {
        Lock shared = gate.readLock();
        shared.lock();
        try (Connection connection = connect()) {
            return switch (dialect) {
                case SQLITE -> immediate(connection, work);
                case POSTGRESQL -> jdbc(connection, begins(work, locking));
                case MYSQL -> endsLockWaits() ? endingLockWaits(connection, limited -> jdbc(limited, work))
                        : jdbc(connection, work);
            };
        } finally {
            shared.unlock();
        }
    }

    /**
     * Runs work on a connection in auto-commit mode while no other {@link #read}, {@link #transaction} or
     * exclusive work of this database is in flight; work that arrives meanwhile waits until it returns. The
     * gate is waited for at most {@code wait} (a timed try, so two threads that wait for each other cannot
     * stay stuck: the exclusive side gives up); new shared work waits behind a waiting exclusive request.
     *
     * @param wait how long to wait for the work in flight to end
     * @param work the work; it must return a value, not {@code null}
     * @param <T>  the result type
     * @return the work's result; empty when the gate did not come free in time (or the thread was
     *         interrupted while waiting)
     * @throws SQLException when borrowing or the work fails
     */
    public <T> @NotNull Optional<T> exclusive(@NotNull Duration wait, @NotNull SqlWork<T> work) throws SQLException {
        Lock exclusive = gate.writeLock();
        try {
            if (!exclusive.tryLock(wait.toMillis(), TimeUnit.MILLISECONDS)) {
                return Optional.empty();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        try (Connection connection = dataSource.getConnection()) {
            return Optional.of(work.run(connection));
        } finally {
            exclusive.unlock();
        }
    }

    /** Closes the pool; a failure is logged, not thrown, so shutdown continues. */
    @Override
    public void close() {
        try {
            closer.close();
        } catch (Exception e) {
            log.warn("Could not close the {} pool", name, e);
        }
    }

    /**
     * The work of a transaction on PostgreSQL: what it needs is set first, in one round trip, and nothing when it needs
     * nothing. The server then ends a statement before {@link #answerMillis} are over.
     */
    private <T> @NotNull SqlWork<T> begins(@NotNull SqlWork<T> work, boolean locking) {
        List<String> settings = new ArrayList<>();
        if (locking) {
            settings.add(READ_COMMITTED);
        }
        if (answerMillis > 0) {
            settings.add("SET LOCAL statement_timeout = " + answerMillis * 3L / 4);
        }
        if (settings.isEmpty()) {
            return work;
        }
        return connection -> {
            execute(connection, String.join("; ", settings));
            return work.run(connection);
        };
    }

    private boolean endsLockWaits() {
        return dialect == Dialect.MYSQL && answerMillis > 0;
    }

    /**
     * Runs work on MySQL or MariaDB in which a wait for a lock ends before {@link #answerMillis} are over. There is no
     * such limit for one transaction, so the session's are lowered around it: the one for metadata locks (a table
     * another client locked or alters, a year by default in MySQL) and the one for row locks. A commit is inside,
     * because a server that is locked for a backup makes it wait too.
     */
    private <T> T endingLockWaits(@NotNull Connection connection, @NotNull SqlWork<T> work) throws SQLException {
        // Both are whole seconds, and 0 would mean not to wait at all.
        long most = Math.max(1, answerMillis * 3L / 4 / 1000);
        try {
            // The session remembers its own values, which saves asking for them first: this is around every batch.
            // The cast keeps LEAST an integer; of a signed and an unsigned number MySQL makes a decimal, and refuses it.
            String limit = "CAST(" + most + " AS UNSIGNED)";
            execute(connection, "SET @hawkeye_metadata = @@SESSION.lock_wait_timeout, "
                    + "@hawkeye_row = @@SESSION.innodb_lock_wait_timeout, "
                    + "SESSION lock_wait_timeout = LEAST(@@SESSION.lock_wait_timeout, " + limit + "), "
                    + "SESSION innodb_lock_wait_timeout = LEAST(@@SESSION.innodb_lock_wait_timeout, " + limit + ")");
            return work.run(connection);
        } finally {
            restoreLockTimeouts(connection);
        }
    }

    /**
     * Sets the lock timeouts back. When that fails the pool drops the connection, so nobody gets a session with the
     * lowered ones. The outcome of the transaction stands either way: it may be committed.
     */
    private void restoreLockTimeouts(@NotNull Connection connection) throws SQLException {
        try {
            execute(connection, "SET SESSION lock_wait_timeout = @hawkeye_metadata, SESSION innodb_lock_wait_timeout = "
                    + "@hawkeye_row, @hawkeye_metadata = NULL, @hawkeye_row = NULL");
        } catch (SQLException e) {
            // Closed: the pool dropped it already, because the network failed or the server did not answer.
            if (!connection.isClosed()) {
                log.debug("Could not set the lock timeouts of a {} connection back; the pool drops it", name, e);
                // The idle ones go too. Evicting only this one makes HikariCP 7 fail when it is given back.
                dataSource.getHikariPoolMXBean().softEvictConnections();
            }
        }
    }

    private @NotNull Connection connect() throws SQLException {
        Connection connection = dataSource.getConnection();
        if (answerMillis > 0 && dialect != Dialect.SQLITE) {
            try {
                // The pool sets it back when the connection is returned.
                connection.setNetworkTimeout(Runnable::run, answerMillis);
            } catch (SQLException | RuntimeException e) {
                connection.close();
                throw e;
            }
        }
        return connection;
    }

    /** A SQLite transaction by explicit statements on a connection left in auto-commit mode. */
    private static <T> T immediate(@NotNull Connection connection, @NotNull SqlWork<T> work) throws SQLException {
        execute(connection, "BEGIN IMMEDIATE");
        try {
            T result = work.run(connection);
            execute(connection, "COMMIT");
            return result;
        } catch (Throwable e) {
            try {
                execute(connection, "ROLLBACK");
            } catch (SQLException rollback) {
                e.addSuppressed(rollback);
            }
            throw e;
        }
    }

    static <T> T jdbc(@NotNull Connection connection, @NotNull SqlWork<T> work) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            T result = work.run(connection);
            connection.commit();
            return result;
        } catch (Throwable e) {
            rollbackQuietly(connection, e);
            throw e;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    private static void execute(@NotNull Connection connection, @NotNull String statementSql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(statementSql);
        }
    }

    private static void rollbackQuietly(@NotNull Connection connection, @NotNull Throwable cause) {
        try {
            connection.rollback();
        } catch (SQLException rollback) {
            cause.addSuppressed(rollback);
        }
    }
}
