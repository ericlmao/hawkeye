package gg.moonrise.hawkeye.core.repository.coreprotect.packed;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.luben.zstd.Zstd;
import gg.moonrise.hawkeye.core.repository.coreprotect.codec.ColdSegmentCodec;
import gg.moonrise.hawkeye.core.repository.coreprotect.schema.SourceDialect;
import gg.moonrise.hawkeye.core.repository.coreprotect.schema.SourceSchema;
import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectFixture;
import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectFixture.Layout;
import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectSource;
import gg.moonrise.hawkeye.entity.importer.source.SourceCursor;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import gg.moonrise.hawkeye.entity.importer.source.SourceSettings;
import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import gg.moonrise.hawkeye.entity.importer.source.SourceType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.stream.Stream;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.JDBC;

/**
 * The packed layout of the {@code ericlmao/CoreProtect} fork, read back from a database packed with the
 * fork's own encoder the way its roll-up does it.
 */
public class PackedScanTest {

    /** 2026-01-01 00:00 UTC: the start of a UTC day. */
    private static final long DAY = 1_767_225_600L;

    @TempDir
    private Path folder;

    @Test
    public void packedAndWaitingRowsComeOnceInTimeOrder() throws Exception {
        Path file = folder.resolve("database.db");
        byte[] item = "CI-an-item-payload-that-is-long-enough-to-be-worth-compressing-000000000000000000"
                .getBytes(StandardCharsets.UTF_8);
        long[] ids = new long[9];
        try (CoreProtectFixture db = CoreProtectFixture.sqlite(file, Layout.CURRENT)) {
            int world = db.world("world");
            int chest = db.material("minecraft:chest");
            db.block(DAY + 1, null, CoreProtectFixture.at(world, 0, 64, 0), chest, 0, null, 1, 0);
            // Two segments of one day, each ordered by place rather than time, their times interleaved; three
            // rows of one second, so the bucket they share has to be divided by rowid.
            ids[0] = db.container(DAY + 50, null, CoreProtectFixture.at(world, 1, 64, 1), chest, 1, null, 1, 0);
            ids[1] = db.container(DAY + 10, null, CoreProtectFixture.at(world, 2, 64, 2), chest, 2, item, 0, 0);
            ids[2] = db.container(DAY + 30, null, CoreProtectFixture.at(world, 3, 64, 3), chest, 3, null, 1, 0);
            ids[3] = db.container(DAY + 40, null, CoreProtectFixture.at(world, 4, 64, 4), chest, 4, item, 1, 0);
            ids[4] = db.container(DAY + 30, null, CoreProtectFixture.at(world, 5, 64, 5), chest, 5, null, 1, 0);
            ids[5] = db.container(DAY + 30, null, CoreProtectFixture.at(world, 6, 64, 6), chest, 6, null, 1, 0);
            // Still waiting in the table: one of the packed day, its payload compressed on its own as the fork
            // logs it, and one of the next day.
            ids[6] = db.container(DAY + 25, null, CoreProtectFixture.at(world, 7, 64, 7), chest, 7,
                    Zstd.compress(item), 1, 0);
            ids[7] = db.container(DAY + 86_400 + 5, null, CoreProtectFixture.at(world, 8, 64, 8), chest, 8, null, 1,
                    0);
            ids[8] = db.container(DAY + 20, null, CoreProtectFixture.at(world, 9, 64, 9), chest, 9, null, 1, 0);
            Connection connection = db.connection();
            packedTables(connection);
            pack(connection, 1, false, ids[0], ids[1], ids[5], ids[2]);
            pack(connection, 2, true, ids[4], ids[3], ids[8]);
            // A rollback of a packed row is recorded beside the segment, not in it.
            execute(connection, "INSERT INTO co_cold_flag VALUES (1, " + ids[2] + ", 1)");
        }

        List<Long> expected = List.of(ids[1], ids[8], ids[6], ids[2], ids[4], ids[5], ids[3], ids[0], ids[7]);
        SourceSettings settings = SourceSettings.ofFile(SourceType.SQLITE, file);
        try (CoreProtectSource source = CoreProtectSource.open(settings, new JDBC(), folder.resolve("spool"))) {
            assertTrue(source.packed());
            assertEquals("time", source.order());
            List<SourceRow> rows = readAll(source::read, SourceCursor.START);
            assertEquals(expected, rows.stream().map(SourceRow::rowId).toList());
            assertArrayEquals(item, ((SourceRow.Container) rows.get(0)).metadata(), "a payload frame stored plain");
            assertArrayEquals(item, ((SourceRow.Container) rows.get(6)).metadata(), "a compressed unit share");
            assertArrayEquals(item, ((SourceRow.Container) rows.get(2)).metadata(),
                    "a payload compressed on its own is inflated");
            assertEquals(List.of(0, 0, 0, 1, 0, 0, 0, 0, 0), rows.stream()
                    .map(row -> ((SourceRow.Container) row).rolledBack()).toList());
            assertEquals(List.of(2, 9, 7, 3, 5, 6, 4, 1, 8), rows.stream()
                    .map(row -> ((SourceRow.Container) row).amount()).toList());
            // A resumed run continues after its cursor, inside a second and inside a day.
            assertEquals(expected.subList(4, 9), readAll(source::read, rows.get(3).cursor()).stream()
                    .map(SourceRow::rowId).toList());
            assertEquals(1, source.remaining(SourceTable.CONTAINER, rows.get(7).cursor()));
        }
        // A bucket limit of a few bytes: every bucket holding more than one row is divided again.
        try (Connection connection = new JDBC().connect("jdbc:sqlite:" + file, new Properties());
                PackedScan scan = new PackedScan(new PackedStore(connection, new SourceSchema(connection, settings,
                        SourceDialect.SQLITE)), folder.resolve("spool"), 8)) {
            assertEquals(expected, readAll(scan::read, SourceCursor.START).stream().map(SourceRow::rowId).toList());
        }
        try (Stream<Path> left = Files.list(folder.resolve("spool"))) {
            assertEquals(List.of(), left.toList(), "closing deletes the spool files");
        }
    }

    private static @NotNull List<SourceRow> readAll(@NotNull Reader reader, @NotNull SourceCursor from)
            throws SQLException {
        List<SourceRow> rows = new ArrayList<>();
        SourceCursor cursor = from;
        while (true) {
            List<SourceRow> page = reader.read(SourceTable.CONTAINER, cursor, 2);
            if (page.isEmpty()) {
                return rows;
            }
            rows.addAll(page);
            cursor = page.getLast().cursor();
        }
    }

    /** The fork's segment tables (its {@code SQLiteSchema}), with the columns the reader uses. */
    private static void packedTables(@NotNull Connection connection) throws SQLException {
        execute(connection, "CREATE TABLE co_segment (id INTEGER PRIMARY KEY, table_id INTEGER NOT NULL, "
                + "start_rowid INTEGER NOT NULL, end_rowid INTEGER NOT NULL, row_count INTEGER NOT NULL, "
                + "min_time INTEGER NOT NULL, max_time INTEGER NOT NULL, day INTEGER NOT NULL, "
                + "dict_id INTEGER NOT NULL, codec_version INTEGER NOT NULL, scalars BLOB NOT NULL, "
                + "scalars_size INTEGER NOT NULL, payload BLOB, payload_size INTEGER NOT NULL)");
        execute(connection, "CREATE TABLE co_segment_unit (segment_id INTEGER NOT NULL, unit INTEGER NOT NULL, "
                + "body BLOB NOT NULL, payload BLOB, PRIMARY KEY (segment_id, unit))");
        execute(connection, "CREATE TABLE co_segment_dict (dict_id INTEGER PRIMARY KEY, table_id INTEGER NOT NULL, "
                + "time INTEGER NOT NULL, sample_bytes INTEGER NOT NULL, data BLOB NOT NULL)");
        execute(connection, "CREATE TABLE co_cold_flag (table_id INTEGER NOT NULL, rowid_ref INTEGER NOT NULL, "
                + "rolled_back INTEGER NOT NULL, PRIMARY KEY (table_id, rowid_ref)) WITHOUT ROWID");
    }

    /**
     * Moves container rows into a segment, in the order given, as the fork's roll-up does: the directory
     * in {@code segment.scalars}, each unit's body beside it, and the payload either whole in the segment
     * (stored plain, as when compressing it does not shrink it) or compressed as the shares its units keep
     * (a compacted segment).
     */
    private static void pack(@NotNull Connection connection, long segment, boolean shares, long... rowIds)
            throws SQLException {
        List<Integer> types = new ArrayList<>();
        try (Statement statement = connection.createStatement();
                ResultSet columns = statement.executeQuery("PRAGMA table_info(co_container)")) {
            while (columns.next()) {
                String type = columns.getString("type").toUpperCase(Locale.ROOT);
                types.add(type.contains("BLOB") ? ColdSegmentCodec.TYPE_BLOB : ColdSegmentCodec.TYPE_INTEGER);
            }
        }
        List<Object[]> rows = new ArrayList<>();
        long minTime = Long.MAX_VALUE;
        long maxTime = Long.MIN_VALUE;
        for (long rowId : rowIds) {
            try (Statement statement = connection.createStatement();
                    ResultSet row = statement.executeQuery("SELECT * FROM co_container WHERE rowid = " + rowId)) {
                assertTrue(row.next());
                Object[] values = new Object[types.size()];
                for (int column = 0; column < values.length; column++) {
                    Object value = row.getObject(column + 1);
                    values[column] = value instanceof Number number ? (Object) number.longValue() : value;
                }
                minTime = Math.min(minTime, (Long) values[0]);
                maxTime = Math.max(maxTime, (Long) values[0]);
                rows.add(values);
            }
            execute(connection, "DELETE FROM co_container WHERE rowid = " + rowId);
        }
        ColdSegmentCodec.Frames frames = ColdSegmentCodec.encode(types.stream().mapToInt(Integer::intValue).toArray(),
                rowIds, rows);
        byte[] payload = frames.getPayload();
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO co_segment VALUES (?, 1, ?, ?, ?, "
                + "?, ?, ?, 0, ?, ?, ?, ?, ?)")) {
            insert.setLong(1, segment);
            insert.setLong(2, Arrays.stream(rowIds).min().orElseThrow());
            insert.setLong(3, Arrays.stream(rowIds).max().orElseThrow());
            insert.setInt(4, rowIds.length);
            insert.setLong(5, minTime);
            insert.setLong(6, maxTime);
            insert.setLong(7, minTime / 86_400);
            insert.setInt(8, ColdSegmentCodec.CODEC_VERSION);
            insert.setBytes(9, frames.getDirectory());
            insert.setInt(10, frames.getDirectory().length);
            insert.setBytes(11, shares ? null : payload);
            insert.setInt(12, payload.length);
            insert.executeUpdate();
        }
        byte[][] units = frames.getUnits();
        assertEquals(1, units.length, "a small segment is one unit, which then keeps the whole payload");
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO co_segment_unit VALUES (?, 0, ?, ?)")) {
            insert.setLong(1, segment);
            insert.setBytes(2, units[0]);
            insert.setBytes(3, shares ? Zstd.compress(payload) : null);
            insert.executeUpdate();
        }
    }

    private static void execute(@NotNull Connection connection, @NotNull String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** Reads a page of a table. */
    @FunctionalInterface
    private interface Reader {

        @NotNull List<SourceRow> read(@NotNull SourceTable table, @NotNull SourceCursor after, int limit)
                throws SQLException;
    }
}
