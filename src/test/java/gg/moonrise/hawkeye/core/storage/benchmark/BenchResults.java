package gg.moonrise.hawkeye.core.storage.benchmark;

import gg.moonrise.hawkeye.core.sql.Database;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.StringJoiner;
import org.jetbrains.annotations.NotNull;

/**
 * Timing and fingerprints for the opt-in benchmarks that compare two builds: the median of repeated warm runs,
 * written as one tab-separated line per measurement ({@code name, median ms, runs, note}) to a results file, and
 * SHA-256 digests of encoded bytes and of whole tables, so two builds that must store the same bytes can be
 * compared by their digest lines.
 */
public final class BenchResults {

    /** At most this many timed runs per measurement; the {@code benchmarkSmoke} task sets it to 1. */
    private static final int MOST_ROUNDS = setting("HAWKEYE_BENCH_ROUNDS", Integer.MAX_VALUE);

    private final Path file;

    /**
     * Results appended to a file.
     *
     * @param file the results file (created when missing)
     */
    public BenchResults(@NotNull Path file) {
        this.file = file;
    }

    /** One timed piece of work; returns something so the work cannot be optimized away. */
    @FunctionalInterface
    public interface Work {
        long run() throws Exception;
    }

    /**
     * A benchmark's size from the environment.
     *
     * @param variable the environment variable
     * @param fallback the size without it
     * @return the size
     */
    public static int setting(@NotNull String variable, int fallback) {
        String value = System.getenv(variable);
        return value == null || value.isBlank() ? fallback : Integer.parseInt(value.trim());
    }

    /**
     * How often to repeat a measurement: as asked, unless {@code HAWKEYE_BENCH_ROUNDS} allows less.
     *
     * @param wanted the timed runs a real measurement needs
     * @return the timed runs to make
     */
    public static int rounds(int wanted) {
        return Math.min(wanted, MOST_ROUNDS);
    }

    /**
     * Runs work a few times to warm it, then times it and records the median.
     *
     * @param name    the measurement's name
     * @param warmups untimed runs first
     * @param wanted  timed runs, before {@link #rounds}
     * @param work    the work
     * @return the median in milliseconds
     * @throws Exception when the work fails
     */
    public double median(@NotNull String name, int warmups, int wanted, @NotNull Work work) throws Exception {
        int runs = rounds(wanted);
        long sink = 0;
        for (int i = 0; i < warmups; i++) {
            sink += work.run();
        }
        List<Double> times = new ArrayList<>(runs);
        for (int i = 0; i < runs; i++) {
            long start = System.nanoTime();
            sink += work.run();
            times.add((System.nanoTime() - start) / 1e6);
        }
        times.sort(Double::compare);
        double median = times.get(runs / 2);
        line(name, String.format("%.3f", median), Integer.toString(runs), "result=" + sink);
        return median;
    }

    /**
     * Records a value that is not a time (a digest, a count).
     *
     * @param name  the name
     * @param value the value
     * @throws IOException when the file cannot be written
     */
    public void note(@NotNull String name, @NotNull String value) throws IOException {
        line(name, "-", "-", value);
    }

    private void line(@NotNull String name, @NotNull String millis, @NotNull String runs, @NotNull String note)
            throws IOException {
        StringJoiner line = new StringJoiner("\t", "", "\n");
        line.add(name).add(millis).add(runs).add(note);
        Files.writeString(file, line.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }

    /**
     * A digest builder.
     *
     * @return a SHA-256 digest
     */
    public static @NotNull MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Adds ints to a digest.
     *
     * @param digest the digest
     * @param values the values
     */
    public static void update(@NotNull MessageDigest digest, int @NotNull [] values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * Integer.BYTES + Integer.BYTES);
        buffer.putInt(values.length);
        for (int value : values) {
            buffer.putInt(value);
        }
        digest.update(buffer.array());
    }

    /**
     * The hex form of a finished digest.
     *
     * @param digest the digest
     * @return lower-case hex
     */
    public static @NotNull String hex(@NotNull MessageDigest digest) {
        return HexFormat.of().formatHex(digest.digest());
    }

    /**
     * The digest of every row of a table, ordered by all its columns.
     *
     * @param database the database
     * @param table    the table name
     * @return the row count and the hex digest
     * @throws SQLException when reading fails
     */
    public static @NotNull String tableDigest(@NotNull Database database, @NotNull String table) throws SQLException {
        return database.read(connection -> {
            int columns;
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT * FROM " + table + " LIMIT 0")) {
                columns = rows.getMetaData().getColumnCount();
            }
            StringJoiner order = new StringJoiner(", ");
            for (int i = 1; i <= columns; i++) {
                order.add(Integer.toString(i));
            }
            MessageDigest digest = sha256();
            long count = 0;
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT * FROM " + table + " ORDER BY " + order)) {
                while (rows.next()) {
                    count++;
                    for (int i = 1; i <= columns; i++) {
                        byte[] bytes = rows.getBytes(i);
                        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes == null ? -1 : bytes.length)
                                .array());
                        if (bytes != null) {
                            digest.update(bytes);
                        }
                    }
                }
            }
            return count + " rows " + hex(digest);
        });
    }
}
