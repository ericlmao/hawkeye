package gg.moonrise.hawkeye.core.repository.index;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A pack that touches many busy chunks must not write a statement MySQL and MariaDB refuse as too large a packet. */
public class UpsertSizeTest {

    /** A tenth of what a statement may hold: fewer rows than the row limit are too many. */
    private static final int BODY = UpsertBatches.BYTES / 10;

    @TempDir
    private Path folder;

    @Test
    public void largeRowsAreSpreadOverStatementsAndAllStored() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            Sql sql = harness.database().sql();
            List<Long> statements = new ArrayList<>();
            PlaceIndexRepository places = new PlaceIndexRepository();
            ActorIndexRepository actors = new ActorIndexRepository();
            harness.database().transaction(connection -> {
                Connection measured = measured(connection, statements);
                places.write(measured, sql, PlaceIndexRepository.Kind.CHUNK, 1, IntStream.range(0, 25)
                        .mapToObj(key -> new PlaceIndexRepository.Row(key, 7, body(key))).toList());
                actors.write(measured, sql, IntStream.range(0, 25)
                        .mapToObj(key -> new ActorIndexRepository.Row(key, 7, body(key))).toList());
                return null;
            });

            assertEquals(6, statements.size(), "ten rows, ten and five, for each table");
            assertTrue(statements.stream().allMatch(bytes -> bytes <= UpsertBatches.BYTES), statements::toString);
            Map<Long, byte[]> stored = harness.database().read(connection -> places.read(connection, sql,
                    PlaceIndexRepository.Kind.CHUNK, 1, IntStream.range(0, 25).mapToObj(Long::valueOf).toList()));
            assertEquals(25, stored.size());
            stored.forEach((key, body) -> assertArrayEquals(body(key.intValue()), body));
        }
    }

    private static byte[] body(int key) {
        byte[] body = new byte[BODY];
        body[key] = 1;
        return body;
    }

    /** The connection, noting the bytes bound to each statement it executes. */
    private static Connection measured(Connection connection, List<Long> statements) {
        return proxy(Connection.class, connection, (method, arguments, result) ->
                !(result instanceof PreparedStatement statement) ? result : proxy(PreparedStatement.class, statement,
                        new Watch() {
                            private long bytes;

                            @Override
                            public Object after(String called, Object[] given, Object answer) {
                                if (called.equals("setBytes")) {
                                    bytes += ((byte[]) given[1]).length;
                                } else if (called.equals("executeUpdate")) {
                                    statements.add(bytes);
                                }
                                return answer;
                            }
                        }));
    }

    private static <T> T proxy(Class<T> type, T target, Watch watch) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, arguments) -> {
                    try {
                        return watch.after(method.getName(), arguments, method.invoke(target, arguments));
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                }));
    }

    /** Sees each call after it returned. */
    @FunctionalInterface
    private interface Watch {

        Object after(String method, Object[] arguments, Object result);
    }
}
