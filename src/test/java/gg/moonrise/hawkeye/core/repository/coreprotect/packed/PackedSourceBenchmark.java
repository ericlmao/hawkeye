package gg.moonrise.hawkeye.core.repository.coreprotect.packed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectSource;
import gg.moonrise.hawkeye.core.service.importer.mapping.item.CompactItemData;
import gg.moonrise.hawkeye.entity.importer.source.SourceCursor;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import gg.moonrise.hawkeye.entity.importer.source.SourceSettings;
import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import gg.moonrise.hawkeye.entity.importer.source.SourceType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.sqlite.JDBC;
import org.sqlite.SQLiteConfig;

/**
 * Opt-in check of the packed reader against a real database of the {@code ericlmao/CoreProtect} fork: every
 * table is read through {@link CoreProtectSource} from a first day to a last one, and the rows must come in
 * strictly ascending {@code (time, rowid)} order and be exactly as many as the segments and the waiting
 * rows of those days hold. Item payloads are counted by form, and the compact ones are decoded.
 *
 * <p>Run with {@code HAWKEYE_BENCH_PACKED=<database.db> HAWKEYE_BENCH_DIR=<folder on disk>}; optional
 * {@code HAWKEYE_BENCH_PACKED_DAYS=<first>-<last>} (UTC day numbers) and
 * {@code HAWKEYE_BENCH_PACKED_TABLES=block,container,...}.
 */
@Slf4j
public class PackedSourceBenchmark {

    private static final int PAGE = 4096;

    @Test
    public void everyRowOnceInTimeOrder() throws Exception {
        String configured = System.getenv("HAWKEYE_BENCH_PACKED");
        String directory = System.getenv("HAWKEYE_BENCH_DIR");
        assumeTrue(configured != null && !configured.isBlank() && directory != null && !directory.isBlank(),
                "HAWKEYE_BENCH_PACKED and HAWKEYE_BENCH_DIR are not set");
        Path file = Path.of(configured).toAbsolutePath();
        Path spool = Files.createDirectories(Path.of(directory).resolve("spool"));
        String[] days = System.getenv().getOrDefault("HAWKEYE_BENCH_PACKED_DAYS", "0-99999").split("-");
        long firstDay = Long.parseLong(days[0]);
        long lastDay = Long.parseLong(days[1]);
        String tables = System.getenv().getOrDefault("HAWKEYE_BENCH_PACKED_TABLES", "");

        try (CoreProtectSource source = CoreProtectSource.open(SourceSettings.ofFile(SourceType.SQLITE, file),
                new JDBC(), spool)) {
            assertTrue(source.packed(), "the database uses the packed layout");
            long began = System.nanoTime();
            long total = 0;
            for (SourceTable table : source.tables()) {
                if (!tables.isBlank() && !List.of(tables.split(",")).contains(table.tableName())) {
                    continue;
                }
                total += read(source, file, table, firstDay, lastDay, Path.of(directory));
            }
            double seconds = (System.nanoTime() - began) / 1e9;
            log.info("packed source: {} rows in {} s ({} rows/s)", total, Math.round(seconds),
                    Math.round(total / seconds));
        }
    }

    private static long read(@NotNull CoreProtectSource source, @NotNull Path file, @NotNull SourceTable table,
            long firstDay, long lastDay, @NotNull Path folder) throws SQLException, IOException {
        long began = System.nanoTime();
        long end = (lastDay + 1) * PackedStore.DAY_SECONDS;
        SourceCursor cursor = firstDay <= 0 ? SourceCursor.START
                : new SourceCursor(firstDay * PackedStore.DAY_SECONDS - 1, Long.MAX_VALUE);
        long count = 0;
        long undone = 0;
        Map<String, Long> blobs = new TreeMap<>();
        Map<String, Long> failures = new TreeMap<>();
        Map<Integer, Long> actions = new TreeMap<>();
        Map<Long, Long> perDay = new TreeMap<>();
        boolean more = true;
        while (more) {
            List<SourceRow> page = source.read(table, cursor, PAGE);
            if (page.isEmpty()) {
                break;
            }
            for (SourceRow row : page) {
                if (row.time() >= end) {
                    more = false;
                    break;
                }
                assertTrue(row.time() > cursor.time() || row.time() == cursor.time() && row.rowId() > cursor.rowId(),
                        () -> table + " row " + row.rowId() + " at " + row.time() + " is not after " + row);
                cursor = row.cursor();
                count++;
                perDay.merge(Math.floorDiv(row.time(), PackedStore.DAY_SECONDS), 1L, Long::sum);
                undone += undone(row);
                actions.merge(action(row), 1L, Long::sum);
                byte[] blob = blob(row);
                if (blob != null) {
                    blobs.merge(form(blob, failures), 1L, Long::sum);
                }
            }
        }
        long expected = expected(file, table, firstDay, lastDay);
        double seconds = (System.nanoTime() - began) / 1e9;
        StringBuilder wrong = new StringBuilder();
        for (Map.Entry<Long, Long> day : perDay.entrySet()) {
            long held = expected(file, table, day.getKey(), day.getKey());
            if (held != day.getValue()) {
                wrong.append(' ').append(day.getKey()).append(": ").append(day.getValue()).append(" of ").append(held);
            }
        }
        String line = String.format("packed source %s: %d rows (%d expected) in %d s (%d rows/s), %d rolled back, "
                        + "actions %s, payloads %s, undecodable %s, days that differ:%s%n", table.tableName(), count,
                expected, Math.round(seconds), Math.round(count / Math.max(0.001, seconds)), undone, actions, blobs,
                failures, wrong);
        Files.writeString(folder.resolve("packed-report.txt"), line, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        log.info(line);
        assertEquals(expected, count, table + " rows");
        return count;
    }

    private static int action(@NotNull SourceRow row) {
        return switch (row) {
            case SourceRow.Block block -> block.action();
            case SourceRow.Container container -> container.action();
            case SourceRow.Item item -> item.action();
            case SourceRow.Sign sign -> sign.action();
            case SourceRow.Session session -> session.action();
            case SourceRow.EntityInteraction interaction -> interaction.action();
            case SourceRow.Message message -> 0;
        };
    }

    private static int undone(@NotNull SourceRow row) {
        return switch (row) {
            case SourceRow.Block block -> block.rolledBack() & 1;
            case SourceRow.Container container -> container.rolledBack() & 1;
            case SourceRow.Sign sign -> sign.rolledBack() & 1;
            default -> 0;
        };
    }

    private static byte @Nullable [] blob(@NotNull SourceRow row) {
        return switch (row) {
            case SourceRow.Container container -> container.metadata();
            case SourceRow.Item item -> item.metadata();
            default -> null;
        };
    }

    /** What a payload is; a compact one is decoded, and why it does not decode is counted. */
    private static @NotNull String form(byte @NotNull [] blob, @NotNull Map<String, Long> failures) {
        if (CompactItemData.encoded(blob)) {
            try {
                CompactItemData.decode(blob);
            } catch (IllegalArgumentException e) {
                String message = String.valueOf(e.getMessage());
                failures.merge(message.length() > 80 ? message.substring(0, 80) : message, 1L, Long::sum);
            }
            return "compact";
        }
        if (blob.length >= 2 && (blob[0] & 0xFF) == 0xAC && (blob[1] & 0xFF) == 0xED) {
            return "object stream";
        }
        if (blob.length >= 4 && (blob[0] & 0xFF) == 0x28 && (blob[1] & 0xFF) == 0xB5) {
            return "still compressed";
        }
        return blob.length == 0 ? "empty" : "other";
    }

    /** The rows the segments and the ordinary table hold for the days, counted without the reader. */
    private static long expected(@NotNull Path file, @NotNull SourceTable table, long firstDay, long lastDay)
            throws SQLException {
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        long from = firstDay * PackedStore.DAY_SECONDS;
        long to = (lastDay + 1) * PackedStore.DAY_SECONDS;
        try (Connection connection = config.createConnection("jdbc:sqlite:" + file)) {
            return count(connection, "SELECT COALESCE(SUM(row_count), 0) FROM co_segment WHERE table_id = "
                    + PackedStore.tableId(table) + " AND max_time >= ? AND max_time < ?", from, to)
                    + count(connection, "SELECT COUNT(*) FROM co_" + table.tableName() + " NOT INDEXED"
                            + " WHERE time >= ? AND time < ?", from, to);
        }
    }

    private static long count(@NotNull Connection connection, @NotNull String sql, long from, long to)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, from);
            statement.setLong(2, to);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getLong(1);
            }
        }
    }
}
