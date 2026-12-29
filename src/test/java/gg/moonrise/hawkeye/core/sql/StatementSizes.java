package gg.moonrise.hawkeye.core.sql;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;

/** Notes how many bytes each statement carries: MySQL and MariaDB refuse one above their packet size. */
public final class StatementSizes {

    private StatementSizes() {
    }

    /**
     * Watches a connection.
     *
     * @param connection the connection to use
     * @param statements gets the sum of the byte arrays bound, per {@code executeUpdate}
     * @return the watched connection
     */
    public static Connection measured(Connection connection, List<Long> statements) {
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
