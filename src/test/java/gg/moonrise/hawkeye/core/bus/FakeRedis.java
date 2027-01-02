package gg.moonrise.hawkeye.core.bus;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** The part of a Redis server that the bus uses, on a port of this host: publishing and subscribing, in ASCII. */
final class FakeRedis implements AutoCloseable {

    private final ServerSocket listening = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    /** Every connection with the channels it listens to. */
    private final Map<Socket, Set<String>> connections = new ConcurrentHashMap<>();
    private final AtomicInteger accepted = new AtomicInteger();
    private final AtomicInteger waiting = new AtomicInteger();
    private final AtomicInteger published = new AtomicInteger();
    private final AtomicInteger refused = new AtomicInteger();
    private volatile @Nullable String unwanted;
    private volatile CountDownLatch subscriptions = new CountDownLatch(0);

    FakeRedis() throws IOException {
        Thread.ofPlatform().daemon().name("fake-redis").start(() -> {
            while (!listening.isClosed()) {
                try {
                    Socket connection = listening.accept();
                    connections.put(connection, ConcurrentHashMap.newKeySet());
                    accepted.incrementAndGet();
                    Thread.ofPlatform().daemon().name("fake-redis-connection").start(() -> serve(connection));
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    @NotNull String uri() {
        return "redis://localhost:" + listening.getLocalPort();
    }

    /** Ends every connection, as a restart of the server does. */
    void drop() {
        for (Socket connection : List.copyOf(connections.keySet())) {
            connections.remove(connection);
            end(connection);
        }
    }

    /** Leaves whoever subscribes without an answer, and without messages, until {@link #answerSubscriptions}. */
    void holdSubscriptions() {
        subscriptions = new CountDownLatch(1);
    }

    void answerSubscriptions() {
        subscriptions.countDown();
    }

    /** How many connections wait for an answer to a subscription. */
    int waiting() {
        return waiting.get();
    }

    /** How many messages were published, heard or not. */
    int published() {
        return published.get();
    }

    /** Answers every attempt to publish this message with an error, and passes it to nobody. */
    void refuse(@NotNull String message) {
        unwanted = message;
    }

    /** How many attempts to publish were refused. */
    int refused() {
        return refused.get();
    }

    long listeners(@NotNull String channel) {
        return connections.values().stream().filter(channels -> channels.contains(channel)).count();
    }

    /** Every connection there ever was. */
    int accepted() {
        return accepted.get();
    }

    int connections() {
        return connections.size();
    }

    @Override
    public void close() throws IOException {
        listening.close();
        answerSubscriptions();
        drop();
    }

    private void serve(@NotNull Socket connection) {
        try (connection; BufferedReader in = new BufferedReader(new InputStreamReader(connection.getInputStream(),
                StandardCharsets.US_ASCII))) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                String[] command = new String[Integer.parseInt(line.substring(1))];
                for (int i = 0; i < command.length; i++) {
                    in.readLine();
                    command[i] = in.readLine();
                }
                answer(connection, command);
            }
        } catch (IOException e) {
            // The connection was dropped.
        } finally {
            connections.remove(connection);
        }
    }

    private void answer(@NotNull Socket connection, @NotNull String[] command) throws IOException {
        switch (command[0].toUpperCase(Locale.ROOT)) {
            // A server before Redis 6: the client goes on with the older protocol.
            case "HELLO" -> send(connection, "-ERR unknown command\r\n");
            case "PING" -> send(connection, "+PONG\r\n");
            case "SUBSCRIBE" -> {
                waiting.incrementAndGet();
                try {
                    subscriptions.await();
                } catch (InterruptedException e) {
                    throw new IOException(e);
                } finally {
                    waiting.decrementAndGet();
                }
                Set<String> channels = connections.getOrDefault(connection, Set.of());
                for (int i = 1; i < command.length; i++) {
                    channels.add(command[i]);
                    send(connection, "*3\r\n" + bulk("subscribe") + bulk(command[i]) + ":" + channels.size() + "\r\n");
                }
            }
            case "PUBLISH" -> {
                if (command[2].equals(unwanted)) {
                    refused.incrementAndGet();
                    send(connection, "-ERR refused\r\n");
                    return;
                }
                published.incrementAndGet();
                for (Map.Entry<Socket, Set<String>> other : connections.entrySet()) {
                    if (other.getValue().contains(command[1])) {
                        send(other.getKey(), "*3\r\n" + bulk("message") + bulk(command[1]) + bulk(command[2]));
                    }
                }
                send(connection, ":" + listeners(command[1]) + "\r\n");
            }
            default -> send(connection, "+OK\r\n");
        }
    }

    private static @NotNull String bulk(@NotNull String text) {
        return "$" + text.length() + "\r\n" + text + "\r\n";
    }

    private static void send(@NotNull Socket connection, @NotNull String reply) throws IOException {
        synchronized (connection) {
            OutputStream out = connection.getOutputStream();
            out.write(reply.getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }
    }

    private static void end(@NotNull Socket connection) {
        try {
            connection.close();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
