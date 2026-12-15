package gg.moonrise.hawkeye.core.repository.coreprotect.packed;

import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdDictDecompress;
import gg.moonrise.hawkeye.core.repository.coreprotect.codec.ColdSegmentCodec;
import gg.moonrise.hawkeye.core.repository.coreprotect.codec.SegmentFrames;
import gg.moonrise.hawkeye.core.repository.coreprotect.schema.SourceSchema;
import gg.moonrise.hawkeye.entity.importer.source.SourceTable;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The SQL side of the packed layout of the {@code ericlmao/CoreProtect} fork (SQLite only): activity waits
 * in the ordinary event tables and is packed into compressed segments ({@code segment},
 * {@code segment_unit}, {@code segment_dict}), a day and a table at a time, rows ordered by place. A
 * segment's rows are never changed: a rollback of a packed row is recorded in {@code cold_flag}. Row
 * ids are kept when a row is packed.
 *
 * <p>Reads as the fork's {@code SQLiteColdIndex.readRows} does: the scalar frame and the payload frame
 * (whole, or as the shares its units keep) are decompressed, with the segment's dictionary where it has
 * one, and decoded by the fork's own codec against the table's present columns.
 */
public final class PackedStore {

    /** Seconds in a day: segments never span a UTC day. */
    public static final long DAY_SECONDS = 86_400;

    private static final byte[] ZSTD_MAGIC = {(byte) 0x28, (byte) 0xB5, (byte) 0x2F, (byte) 0xFD};

    /** The largest blob an item or block payload inflates to, as in the fork. */
    private static final long MAX_BLOB = 32L * 1024 * 1024;

    private final @NotNull Connection connection;
    private final @NotNull SourceSchema schema;
    private final Map<SourceTable, Optional<PackedLayout>> layouts = new EnumMap<>(SourceTable.class);
    private final Map<Integer, ZstdDictDecompress> segmentDictionaries = new HashMap<>();
    private Map<Long, ZstdDictDecompress> frameDictionaries;

    /**
     * A store over a source connection.
     *
     * @param connection the source connection
     * @param schema     its schema
     */
    public PackedStore(@NotNull Connection connection, @NotNull SourceSchema schema) {
        this.connection = connection;
        this.schema = schema;
    }

    /**
     * Whether a SQLite database uses the packed layout.
     *
     * @param schema the source's schema
     * @return {@code true} when it has the fork's segment tables
     * @throws SQLException when a query fails
     */
    public static boolean present(@NotNull SourceSchema schema) throws SQLException {
        return schema.has("segment", "scalars") && schema.has("segment", "table_id")
                && schema.exists("segment_unit") && schema.exists("segment_dict");
    }

    /**
     * The id segments name a table by.
     *
     * @param table the table
     * @return the fork's {@code segment.table_id}
     */
    public static int tableId(@NotNull SourceTable table) {
        return switch (table) {
            case BLOCK -> 0;
            case CONTAINER -> 1;
            case ENTITY_CONTAINER -> 2;
            case ENTITY_INTERACTION -> 3;
            case ITEM -> 4;
            case SIGN -> 5;
            case CHAT -> 6;
            case COMMAND -> 7;
            case SESSION -> 8;
        };
    }

    /**
     * A table's present columns.
     *
     * @param table the table
     * @return the layout
     * @throws SQLException when the table does not exist or reading fails
     */
    public @NotNull PackedLayout layout(@NotNull SourceTable table) throws SQLException {
        Optional<PackedLayout> known = layouts.get(table);
        if (known == null) {
            known = PackedLayout.read(connection, schema.table(table.tableName()));
            layouts.put(table, known);
        }
        return known.orElseThrow(() -> new SQLException("the CoreProtect table " + table.tableName()
                + " does not exist"));
    }

    /**
     * Runs reads in one transaction, so they see the database at one moment even while CoreProtect packs
     * or compacts.
     *
     * @param reads the reads
     * @throws SQLException when one fails
     */
    public void snapshot(@NotNull Reads reads) throws SQLException {
        boolean auto = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            reads.run();
        } finally {
            try {
                connection.rollback();
            } finally {
                connection.setAutoCommit(auto);
            }
        }
    }

    /**
     * The UTC days a table has rows of at or after a day, packed or waiting.
     *
     * @param table the table
     * @param from  the first day wanted
     * @return the day numbers, ascending
     * @throws SQLException when reading fails
     */
    public @NotNull List<Long> days(@NotNull SourceTable table, long from) throws SQLException {
        TreeSet<Long> days = new TreeSet<>();
        String time = schema.dialect().quote("time");
        collect(days, "SELECT DISTINCT max_time / " + DAY_SECONDS + " FROM " + schema.table("segment")
                + " WHERE table_id = ? AND max_time >= ?", tableId(table), from * DAY_SECONDS);
        collect(days, "SELECT DISTINCT " + time + " / " + DAY_SECONDS + " FROM " + schema.table(table.tableName())
                + " WHERE " + time + " >= ?", from * DAY_SECONDS);
        return List.copyOf(days);
    }

    /**
     * The segments holding a table's rows of one day.
     *
     * @param table the table
     * @param day   the UTC day number
     * @return the segments, by id
     * @throws SQLException when reading fails, or a segment spans more than the day
     */
    public @NotNull List<Segment> segments(@NotNull SourceTable table, long day) throws SQLException {
        String sql = "SELECT id, row_count, start_rowid, end_rowid, min_time FROM " + schema.table("segment")
                + " WHERE table_id = ? AND max_time >= ? AND max_time < ? ORDER BY id";
        List<Segment> segments = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, tableId(table));
            statement.setLong(2, day * DAY_SECONDS);
            statement.setLong(3, (day + 1) * DAY_SECONDS);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    if (Math.floorDiv(rows.getLong(5), DAY_SECONDS) != day) {
                        throw new SQLException("CoreProtect segment " + rows.getLong(1) + " spans more than one day");
                    }
                    segments.add(new Segment(rows.getLong(1), rows.getInt(2), rows.getLong(3), rows.getLong(4)));
                }
            }
        }
        return segments;
    }

    /**
     * Decodes every row of a segment.
     *
     * @param table   the segment's table
     * @param segment the segment
     * @return its rows, in the table's present columns
     * @throws SQLException when the segment is missing, incomplete or cannot be decoded
     */
    public @NotNull ColdSegmentCodec.Rows rows(@NotNull SourceTable table, @NotNull Segment segment)
            throws SQLException {
        String sql = "SELECT scalars, scalars_size, payload, payload_size, dict_id FROM " + schema.table("segment")
                + " WHERE id = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, segment.id());
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new SQLException("CoreProtect segment " + segment.id() + " is missing");
                }
                byte[] scalars = inflate(rows.getBytes(1), rows.getInt(2), 0);
                byte[] frame = rows.getBytes(3);
                int payloadSize = rows.getInt(4);
                int dictionary = rows.getInt(5);
                byte[][] units = ColdSegmentCodec.isSplit(scalars) ? new byte[ColdSegmentCodec.unitCount(scalars)][]
                        : null;
                byte[] payload = frame == null && payloadSize > 0 ? new byte[payloadSize]
                        : inflate(frame, payloadSize, dictionary);
                if (units != null || frame == null && payloadSize > 0) {
                    units(segment.id(), scalars, units, frame == null && payloadSize > 0 ? payload : null,
                            dictionary);
                }
                return ColdSegmentCodec.decode(scalars, units, payload, null, layout(table).columns());
            }
        } catch (RuntimeException e) {
            throw new SQLException("CoreProtect segment " + segment.id() + " cannot be decoded: " + e, e);
        }
    }

    /**
     * The rollback state recorded beside packed rows.
     *
     * @param table the table
     * @param from  the first rowid wanted
     * @param to    the last rowid wanted
     * @return {@code rolled_back} by rowid, for the rows that have one recorded
     * @throws SQLException when reading fails
     */
    public @NotNull Map<Long, Integer> flags(@NotNull SourceTable table, long from, long to) throws SQLException {
        Map<Long, Integer> flags = new HashMap<>();
        if (!schema.has("cold_flag", "rowid_ref")) {
            return flags;
        }
        String sql = "SELECT rowid_ref, rolled_back FROM " + schema.table("cold_flag")
                + " WHERE table_id = ? AND rowid_ref BETWEEN ? AND ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, tableId(table));
            statement.setLong(2, from);
            statement.setLong(3, to);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    flags.put(rows.getLong(1), rows.getInt(2));
                }
            }
        }
        return flags;
    }

    /**
     * The rows of one day that still wait in the ordinary table.
     *
     * @param table the table
     * @param day   the UTC day number
     * @param sink  receives each row: its rowid and its values in the table's present columns
     * @throws SQLException when reading or the sink fails
     */
    public void waiting(@NotNull SourceTable table, long day, @NotNull RowSink sink) throws SQLException {
        int columns = layout(table).size();
        String time = schema.dialect().quote("time");
        String sql = "SELECT rowid, * FROM " + schema.table(table.tableName()) + " WHERE " + time + " >= ? AND "
                + time + " < ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, day * DAY_SECONDS);
            statement.setLong(2, (day + 1) * DAY_SECONDS);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    Object[] values = new Object[columns];
                    for (int column = 0; column < columns; column++) {
                        values[column] = rows.getObject(column + 2);
                    }
                    sink.accept(rows.getLong(1), values);
                }
            }
        }
    }

    /**
     * About how many rows of a table are stamped after a time.
     *
     * @param table the table
     * @param after the time, Unix seconds
     * @return packed rows of the segments that end later, plus waiting rows stamped later
     * @throws SQLException when reading fails
     */
    public long rowsAfter(@NotNull SourceTable table, long after) throws SQLException {
        String time = schema.dialect().quote("time");
        return count("SELECT COALESCE(SUM(row_count), 0) FROM " + schema.table("segment")
                + " WHERE table_id = ? AND max_time > ?", tableId(table), after)
                + count("SELECT COUNT(*) FROM " + schema.table(table.tableName()) + " WHERE " + time + " > ?",
                        after);
    }

    /**
     * An item or block payload as it was before the fork compressed it on its own: a Zstandard frame is
     * inflated, with the dictionary its header names. Anything else, and a frame that cannot be inflated,
     * is returned as it is.
     *
     * @param blob the stored value, or {@code null}
     * @return the payload, or {@code null}
     * @throws SQLException when the dictionaries cannot be read
     */
    public byte @Nullable [] unpack(byte @Nullable [] blob) throws SQLException {
        if (blob == null || !compressed(blob)) {
            return blob;
        }
        try {
            long size = Zstd.getFrameContentSize(blob);
            if (size <= 0 || size > MAX_BLOB) {
                return blob;
            }
            long id = Zstd.getDictIdFromFrame(blob);
            if (id == 0) {
                return Zstd.decompress(blob, (int) size);
            }
            ZstdDictDecompress dictionary = frameDictionaries().get(id);
            return dictionary == null ? blob : Zstd.decompress(blob, dictionary, (int) size);
        } catch (RuntimeException e) {
            return blob;
        }
    }

    /** Reads a segment's units: each one's body, and its share of the payload when the payload is split. */
    private void units(long segment, byte @NotNull [] directory, byte @Nullable [] @Nullable [] bodies,
            byte @Nullable [] payload, int dictionary) throws SQLException {
        int[] starts = payload == null ? new int[0] : SegmentFrames.payloadStarts(directory);
        int shares = 0;
        String sql = "SELECT unit, body, payload FROM " + schema.table("segment_unit") + " WHERE segment_id = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, segment);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    int unit = rows.getInt(1);
                    if (bodies != null) {
                        if (unit < 0 || unit >= bodies.length) {
                            throw new SQLException("CoreProtect segment " + segment + " has a unit " + unit
                                    + " its directory does not describe");
                        }
                        bodies[unit] = rows.getBytes(2);
                    }
                    if (payload != null) {
                        byte[] stored = rows.getBytes(3);
                        if (unit < 0 || unit >= starts.length || stored == null) {
                            throw new SQLException("CoreProtect segment " + segment + " unit " + unit
                                    + " has no payload its directory describes");
                        }
                        int end = unit + 1 < starts.length ? starts[unit + 1] : payload.length;
                        byte[] share = inflate(stored, end - starts[unit], dictionary);
                        if (share.length != end - starts[unit]) {
                            throw new SQLException("CoreProtect segment " + segment + " unit " + unit
                                    + " payload has the wrong length");
                        }
                        System.arraycopy(share, 0, payload, starts[unit], share.length);
                        shares++;
                    }
                }
            }
        }
        if (payload != null && shares != starts.length) {
            throw new SQLException("CoreProtect segment " + segment + " is missing the payload of a unit");
        }
        if (bodies != null) {
            for (int unit = 0; unit < bodies.length; unit++) {
                if (bodies[unit] == null) {
                    throw new SQLException("CoreProtect segment " + segment + " is missing unit " + unit);
                }
            }
        }
    }

    /** A stored frame as it was: stored plain when it did not shrink, else Zstandard, with a dictionary or not. */
    private byte @NotNull [] inflate(byte @Nullable [] data, int size, int dictionary) throws SQLException {
        if (data == null) {
            return new byte[0];
        }
        if (size == data.length && !compressed(data)) {
            return data;
        }
        if (dictionary <= 0) {
            return Zstd.decompress(data, size);
        }
        return Zstd.decompress(data, segmentDictionary(dictionary), size);
    }

    private @NotNull ZstdDictDecompress segmentDictionary(int id) throws SQLException {
        ZstdDictDecompress known = segmentDictionaries.get(id);
        if (known != null) {
            return known;
        }
        try (PreparedStatement statement = connection.prepareStatement("SELECT data FROM "
                + schema.table("segment_dict") + " WHERE dict_id = ?")) {
            statement.setInt(1, id);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || rows.getBytes(1) == null) {
                    throw new SQLException("CoreProtect compression dictionary " + id + " is missing");
                }
                ZstdDictDecompress dictionary = new ZstdDictDecompress(rows.getBytes(1));
                segmentDictionaries.put(id, dictionary);
                return dictionary;
            }
        }
    }

    /** Every dictionary by the id Zstandard writes into the frames compressed with it. */
    private @NotNull Map<Long, ZstdDictDecompress> frameDictionaries() throws SQLException {
        if (frameDictionaries != null) {
            return frameDictionaries;
        }
        Map<Long, ZstdDictDecompress> dictionaries = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT data FROM "
                + schema.table("segment_dict"));
                ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                byte[] data = rows.getBytes(1);
                long id = data == null ? 0 : Zstd.getDictIdFromDict(data);
                if (id != 0) {
                    dictionaries.put(id, new ZstdDictDecompress(data));
                }
            }
        }
        frameDictionaries = dictionaries;
        return dictionaries;
    }

    private void collect(@NotNull TreeSet<Long> days, @NotNull String sql, long... parameters)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < parameters.length; index++) {
                statement.setLong(index + 1, parameters[index]);
            }
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    days.add(rows.getLong(1));
                }
            }
        }
    }

    private long count(@NotNull String sql, long... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < parameters.length; index++) {
                statement.setLong(index + 1, parameters[index]);
            }
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getLong(1) : 0;
            }
        }
    }

    private static boolean compressed(byte @NotNull [] data) {
        if (data.length < ZSTD_MAGIC.length) {
            return false;
        }
        for (int index = 0; index < ZSTD_MAGIC.length; index++) {
            if (data[index] != ZSTD_MAGIC[index]) {
                return false;
            }
        }
        return true;
    }

    /**
     * One segment's place in its table.
     *
     * @param id         the segment id
     * @param rowCount   how many rows it holds
     * @param startRowId the smallest rowid it holds
     * @param endRowId   the largest rowid it holds
     */
    public record Segment(long id, int rowCount, long startRowId, long endRowId) {
    }

    /** Reads run inside {@link #snapshot}. */
    @FunctionalInterface
    public interface Reads {

        /**
         * Runs the reads.
         *
         * @throws SQLException when one fails
         */
        void run() throws SQLException;
    }

    /** Receives rows read from a table. */
    @FunctionalInterface
    public interface RowSink {

        /**
         * Takes one row.
         *
         * @param rowId  its rowid
         * @param values its values in the table's present columns
         * @throws SQLException when it cannot be kept
         */
        void accept(long rowId, Object @NotNull [] values) throws SQLException;
    }
}
