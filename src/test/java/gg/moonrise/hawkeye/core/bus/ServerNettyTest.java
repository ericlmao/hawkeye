package gg.moonrise.hawkeye.core.bus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Paper ships Netty, and its classes win over those that Hawkeye's libraries bring. The tests' own class path has the
 * version Lettuce asks for, so only class loaders arranged as on a server show whether the Redis client works there:
 * Lettuce 7 needs Netty 4.2 and never connected on Paper 1.21.1 to 1.21.10.
 */
public class ServerNettyTest {

    @ParameterizedTest
    @ValueSource(strings = {"hawkeye.netty.oldest", "hawkeye.netty.newest"})
    public void messagesArriveWithTheNettyOfTheServerAlsoAfterADrop(@NotNull String netty) throws Exception {
        try (FakeRedis redis = new FakeRedis()) {
            assertEquals(List.of("first", "second"), trip(redis, netty, "none"));
        }
    }

    /** A class can be missing at any step. The connection and the threads of the steps before must not stay. */
    @Test
    public void aClassThatIsMissingHalfwayLeavesNothingOpen() throws Exception {
        try (FakeRedis redis = new FakeRedis()) {
            long before = lettuceThreads();
            assertThrows(NoClassDefFoundError.class,
                    () -> trip(redis, "hawkeye.netty.oldest", RedisLink.class.getName() + "$1"));
            assertEquals(1, redis.accepted(), "it failed between the two connections");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (redis.connections() > 0 || lettuceThreads() > before) {
                assertTrue(System.nanoTime() < deadline, redis.connections() + " connection(s) left");
                Thread.sleep(10);
            }
        }
    }

    /** Runs {@link Trip} below the class loaders of a server, without one of the plugin's classes. */
    private static @NotNull Object trip(@NotNull FakeRedis redis, @NotNull String netty, @NotNull String missing)
            throws Exception {
        String classPath = System.getProperty(netty);
        assertNotNull(classPath, "the build passes the server's Netty");
        Thread thread = Thread.currentThread();
        ClassLoader tests = thread.getContextClassLoader();
        try (URLClassLoader server = new URLClassLoader(urls(classPath), ClassLoader.getPlatformClassLoader());
                URLClassLoader plugin = new URLClassLoader(urls(System.getProperty("java.class.path")), server) {
                    @Override
                    protected Class<?> findClass(String name) throws ClassNotFoundException {
                        if (name.equals(missing)) {
                            throw new ClassNotFoundException(name);
                        }
                        return super.findClass(name);
                    }
                }) {
            assertEquals(server, plugin.loadClass("io.netty.bootstrap.Bootstrap").getClassLoader());
            Object trip = plugin.loadClass(Trip.class.getName()).getConstructor(String.class, Runnable.class)
                    .newInstance(redis.uri(), (Runnable) redis::drop);
            // Lettuce looks some of its classes up through this one, which is the server's on a server's threads.
            thread.setContextClassLoader(server);
            return ((Callable<?>) trip).call();
        } finally {
            thread.setContextClassLoader(tests);
        }
    }

    private static @NotNull URL[] urls(@NotNull String classPath) {
        return Pattern.compile(Pattern.quote(File.pathSeparator)).splitAsStream(classPath).map(entry -> {
            try {
                return new File(entry).toURI().toURL();
            } catch (MalformedURLException e) {
                throw new IllegalStateException(e);
            }
        }).toArray(URL[]::new);
    }

    private static long lettuceThreads() {
        return Thread.getAllStackTraces().keySet().stream().filter(thread -> thread.getName().startsWith("lettuce-"))
                .count();
    }

    /** What the bus does with Redis, run by the class loader of the plugin. */
    public static final class Trip implements Callable<List<String>> {

        private final String uri;
        private final Runnable drop;

        public Trip(@NotNull String uri, @NotNull Runnable drop) {
            this.uri = uri;
            this.drop = drop;
        }

        @Override
        public @NotNull List<String> call() throws InterruptedException {
            BlockingQueue<String> messages = new LinkedBlockingQueue<>();
            RedisLink link = RedisLink.open(uri, (channel, message) -> messages.add(message));
            try {
                link.subscribe(List.of("jobs"));
                link.publish("jobs", "first");
                String first = messages.poll(20, TimeUnit.SECONDS);
                drop.run();
                String second = null;
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                // The first one can come again: Lettuce repeats it when the drop came before its answer.
                while ((second == null || second.equals(first)) && System.nanoTime() < deadline) {
                    // Lost while either connection is not back yet.
                    link.publish("jobs", "second");
                    second = messages.poll(20, TimeUnit.MILLISECONDS);
                }
                return List.of(String.valueOf(first), String.valueOf(second));
            } finally {
                link.close();
            }
        }
    }
}
