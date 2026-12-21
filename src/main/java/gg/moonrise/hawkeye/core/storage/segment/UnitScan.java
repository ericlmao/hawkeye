package gg.moonrise.hawkeye.core.storage.segment;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.event.PayloadRule;
import gg.moonrise.hawkeye.util.codec.binary.ByteReader;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import gg.moonrise.hawkeye.util.codec.binary.Compression;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.Arrays;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * One unit's frames, decoded column by column on demand, in either format ({@link UnitColumns} describes format
 * 3; format 2 is eleven columns, one value per row each: world index, chunk x delta, chunk z delta, local byte,
 * y delta, actor, action, subject, secondary, amount, data length; both store the payloads in row order). The scalar
 * frame is decompressed when the scan is made; each column is decoded into a primitive array the first time it
 * is asked for, and the payload frame only when a row's data is. Every column decoded is checked like a full
 * decode checks it. Not thread-safe.
 */
public final class UnitScan {

    private static final int MIN_CHUNK = -(1 << 21);
    private static final int MAX_CHUNK = (1 << 21) - 1;
    private static final int FORMAT_2_COLUMNS = 11;

    private final SegmentHeader header;
    private final int unit;
    private final int rows;
    private final boolean placed;
    private final boolean format2;
    private final byte[] bytes;
    private final int payloadOffset;
    private final int payloadLength;
    private final byte[] scalars;
    private final int[] columnOffsets;
    private final int[] columnLengths;
    /** The column of each value (format 3 adds runs and the tuple table; -1 where a column is absent). */
    private final int worldColumn;
    private final int runColumn;
    private final int actorColumn;
    private final int tupleColumn;
    private final int otherAmountColumn;
    private final int dataColumn;
    private int[] worldIndexes;
    private long[] positions;
    private int positionsDecoded;
    private ByteReader[] positionReaders;
    private long chunkX;
    private long chunkZ;
    private long y;
    /** Format 3: per place entry its world index and the end row of its run, and how many are decoded. */
    private int[] entryWorlds;
    private int[] runEnds;
    private int entriesDecoded;
    private int local;
    private int[] tupleIds;
    private int[] actorIndexes;
    private int[] actions;
    private int[] subjects;
    private int[] secondaries;
    private int[] amounts;
    private int[] dataStarts;
    private boolean[] hasData;
    private byte[] payload;

    /**
     * Decompresses a unit's scalar frame and finds its columns.
     *
     * @param header the segment header
     * @param unit   the unit number
     * @param bytes  an array holding the unit's frames
     * @param offset where they start in it
     * @param length their length; must equal {@code header.unit(unit).length()}
     * @throws CodecException when the frames are corrupt
     */
    public UnitScan(@NotNull SegmentHeader header, int unit, byte @NotNull [] bytes, int offset, int length) {
        SegmentUnit info = header.unitInfo(unit);
        if (length != info.length() || offset < 0 || offset > bytes.length - length) {
            throw new CodecException("unit " + unit + " frames are " + length + " bytes, the header says "
                    + info.length());
        }
        this.header = header;
        this.unit = unit;
        this.rows = info.rows();
        this.placed = info.placed();
        this.format2 = header.version() == SegmentHeader.FORMAT_2;
        this.bytes = bytes;
        this.payloadOffset = offset + info.scalarLength();
        this.payloadLength = info.payloadLength();
        this.scalars = Compression.decompress(bytes, offset, info.scalarLength());
        ByteReader frame = new ByteReader(scalars);
        int columns;
        if (format2) {
            columns = FORMAT_2_COLUMNS;
            runColumn = -1;
            tupleColumn = -1;
            otherAmountColumn = -1;
        } else {
            int mode = frame.readByte();
            if ((mode & ~(UnitColumns.POSITION_RUNS | UnitColumns.TUPLE_TABLE)) != 0) {
                throw new CodecException("unknown scalar mode " + mode + " in unit " + unit);
            }
            boolean runs = (mode & UnitColumns.POSITION_RUNS) != 0;
            boolean table = (mode & UnitColumns.TUPLE_TABLE) != 0;
            runColumn = runs ? 5 : -1;
            int rest = runs ? 6 : 5;
            tupleColumn = table ? rest + 5 : -1;
            otherAmountColumn = table ? rest + 6 : -1;
            columns = rest + (table ? 7 : 5) + 1;
        }
        worldColumn = 0;
        actorColumn = format2 ? 5 : runColumn < 0 ? 5 : 6;
        dataColumn = columns - 1;
        columnOffsets = new int[columns];
        columnLengths = new int[columns];
        for (int i = 0; i < columns; i++) {
            int columnLength = frame.readVarInt();
            columnOffsets[i] = scalars.length - frame.remaining();
            columnLengths[i] = Math.min(columnLength, frame.remaining());
            frame.skip(columnLength);
        }
        if (frame.hasRemaining()) {
            throw new CodecException("unread bytes after unit " + unit + "'s columns");
        }
    }

    /**
     * The unit number.
     *
     * @return the unit
     */
    public int unit() {
        return unit;
    }

    /**
     * How many rows the unit holds.
     *
     * @return the row count
     */
    public int rows() {
        return rows;
    }

    /**
     * The ordinal of the unit's first row.
     *
     * @return the ordinal
     */
    public int start() {
        return header.unitStart(unit);
    }

    /**
     * Per row: the header world index.
     *
     * @return the indexes (the array itself: do not modify)
     */
    public int @NotNull [] worldIndexes() {
        if (worldIndexes == null) {
            if (format2) {
                worldIndexes = ints(worldColumn, header.worldIds().length, "world");
            } else {
                readEntries();
                worldIndexes = runEnds == null ? entryWorlds : expandEntries(entryWorlds);
            }
        }
        return worldIndexes;
    }

    /**
     * Per row: the packed position.
     *
     * @return the positions (the array itself: do not modify)
     */
    public long @NotNull [] positions() {
        decodePositions(rows, Integer.MAX_VALUE, Long.MAX_VALUE);
        return positions;
    }

    /**
     * The positions decoded so far ({@link #positionsUpTo}), without decoding more.
     *
     * @return the array (the array itself: do not modify); rows not decoded yet hold 0
     */
    public long @NotNull [] decodedPositions() {
        if (positions == null) {
            decodePositions(0, Integer.MAX_VALUE, Long.MAX_VALUE);
        }
        return positions;
    }

    /**
     * Decodes the positions of a placed unit only up to a key: its rows are sorted by (world index,
     * position), so no row after the first one beyond the key can be inside an area that ends there.
     *
     * @param world    the header world index of the key
     * @param position the packed position of the key
     * @return how many leading rows have a key not beyond it; their positions are in {@link #positions}'s
     *         array, the rest are decoded when {@link #positions} is called
     * @throws IllegalStateException when the unit is not placed
     */
    public int positionsUpTo(int world, long position) {
        if (!placed) {
            throw new IllegalStateException("unit " + unit + " is not ordered by place");
        }
        return decodePositions(rows, world, position);
    }

    /** Decodes positions until {@code limit} rows are done or a row's key passes (world, position). */
    private int decodePositions(int limit, int world, long position) {
        if (positions == null) {
            positions = new long[rows];
            if (format2) {
                positionReaders = new ByteReader[] {column(1), column(2), column(3), column(4)};
                if (positionReaders[2].remaining() != rows) {
                    throw new CodecException("unit " + unit + " local column does not hold " + rows + " rows");
                }
            } else {
                readEntries();
                positionReaders = new ByteReader[] {column(1), column(2), column(3), column(4)};
                if (positionReaders[2].remaining() != entryWorlds.length) {
                    throw new CodecException("unit " + unit + " local column does not hold " + entryWorlds.length
                            + " places");
                }
            }
        }
        return format2 ? decodeRowPositions(limit, world, position) : decodeEntryPositions(limit, world, position);
    }

    /** Format 2: one position a row. */
    private int decodeRowPositions(int limit, int world, long position) {
        int[] worlds = world == Integer.MAX_VALUE ? null : worldIndexes();
        if (worlds != null) {
            for (int i = 0; i < positionsDecoded; i++) {
                if (beyond(worlds[i], positions[i], world, position)) {
                    return i;
                }
            }
        }
        while (positionsDecoded < limit) {
            int i = positionsDecoded;
            chunkX += positionReaders[0].readZigZag();
            chunkZ += positionReaders[1].readZigZag();
            int localByte = positionReaders[2].readByte();
            y += positionReaders[3].readZigZag();
            positions[i] = checkedPosition(i, localByte);
            positionsDecoded++;
            if (worlds != null && beyond(worlds[i], positions[i], world, position)) {
                return i;
            }
        }
        if (positionsDecoded == rows) {
            for (ByteReader reader : positionReaders) {
                finish(reader);
            }
        }
        return positionsDecoded;
    }

    /** Format 3: one position a place entry, filled into every row of its run. */
    private int decodeEntryPositions(int limit, int world, long position) {
        boolean bounded = world != Integer.MAX_VALUE;
        if (bounded) {
            for (int e = 0; e < entriesDecoded; e++) {
                int first = entryStart(e);
                if (beyond(entryWorlds[e], positions[first], world, position)) {
                    return first;
                }
            }
        }
        // The loop keeps its state in locals and writes it back once: one call decodes a whole unit or the part of
        // it up to an area's last key.
        ByteReader xs = positionReaders[0];
        ByteReader zs = positionReaders[1];
        ByteReader locals = positionReaders[2];
        ByteReader ys = positionReaders[3];
        int[] worlds = entryWorlds;
        int[] ends = runEnds;
        long[] out = positions;
        long x = chunkX;
        long z = chunkZ;
        long height = y;
        int localXz = local;
        int e = entriesDecoded;
        int decoded = positionsDecoded;
        int result = -1;
        while (decoded < limit) {
            int first = decoded;
            long dx = xs.readZigZag();
            long dz = zs.readZigZag();
            x += dx;
            z += dz;
            int stored = locals.readByte();
            if (placed && e > 0 && dx == 0 && dz == 0 && worlds[e] == worlds[e - 1]) {
                localXz += stored;
                height += stored == 0 ? ys.readVarLong() : ys.readZigZag();
            } else {
                localXz = stored;
                height += ys.readZigZag();
            }
            if (localXz > 255 || x < MIN_CHUNK || x > MAX_CHUNK || z < MIN_CHUNK || z > MAX_CHUNK
                    || height < BlockPositions.MIN_Y || height > BlockPositions.MAX_Y) {
                throw new CodecException("position out of range in row " + (start() + first));
            }
            long packed = BlockPositions.pack((int) x << 4 | localXz >>> 4, (int) height,
                    (int) z << 4 | localXz & 15);
            int end = ends == null ? first + 1 : ends[e];
            if (end == first + 1) {
                out[first] = packed;
            } else {
                Arrays.fill(out, first, end, packed);
            }
            decoded = end;
            if (bounded && beyond(worlds[e], packed, world, position)) {
                e++;
                result = first;
                break;
            }
            e++;
        }
        chunkX = x;
        chunkZ = z;
        y = height;
        local = localXz;
        entriesDecoded = e;
        positionsDecoded = decoded;
        if (result >= 0) {
            return result;
        }
        if (positionsDecoded == rows) {
            for (ByteReader reader : positionReaders) {
                finish(reader);
            }
        }
        return positionsDecoded;
    }

    private long checkedPosition(int row, int localXz) {
        if (chunkX < MIN_CHUNK || chunkX > MAX_CHUNK || chunkZ < MIN_CHUNK || chunkZ > MAX_CHUNK
                || y < BlockPositions.MIN_Y || y > BlockPositions.MAX_Y) {
            throw new CodecException("position out of range in row " + (start() + row));
        }
        return BlockPositions.pack((int) chunkX << 4 | localXz >>> 4, (int) y, (int) chunkZ << 4 | localXz & 15);
    }

    private int entryStart(int entry) {
        return runEnds == null ? entry : entry == 0 ? 0 : runEnds[entry - 1];
    }

    /** Format 3: the world index of every place entry and, with runs, the end row of each run. */
    private void readEntries() {
        if (entryWorlds != null) {
            return;
        }
        int entries = rows;
        if (runColumn >= 0) {
            ByteReader in = column(runColumn);
            int[] ends = new int[rows];
            int count = 0;
            long end = 0;
            while (in.hasRemaining()) {
                long length = in.readVarLong() + 1;
                if (length < 1 || length > rows - end || count == rows) {
                    throw new CodecException("run lengths of unit " + unit + " exceed its " + rows + " rows");
                }
                end += length;
                ends[count++] = (int) end;
            }
            if (end != rows) {
                throw new CodecException("run lengths of unit " + unit + " cover " + end + " of " + rows + " rows");
            }
            runEnds = Arrays.copyOf(ends, count);
            entries = count;
        }
        ByteReader in = column(worldColumn);
        int bound = header.worldIds().length;
        int[] out = new int[entries];
        for (int e = 0; e < entries; e++) {
            long value = in.readVarLong();
            if (value < 0 || value >= bound) {
                throw new CodecException("world value " + value + " out of range in unit " + unit);
            }
            out[e] = (int) value;
        }
        finish(in);
        entryWorlds = out;
    }

    private int @NotNull [] expandEntries(int @NotNull [] values) {
        int[] out = new int[rows];
        int from = 0;
        for (int e = 0; e < runEnds.length; e++) {
            int end = runEnds[e];
            int value = values[e];
            for (int i = from; i < end; i++) {
                out[i] = value;
            }
            from = end;
        }
        return out;
    }

    /**
     * One row's position, decoding positions only up to it: a placed unit matched up to an area's last key
     * ({@link #positionsUpTo}) keeps the rows after it undecoded.
     */
    private long position(int row) {
        if (row >= positionsDecoded) {
            decodePositions(row + 1, Integer.MAX_VALUE, Long.MAX_VALUE);
        }
        return positions[row];
    }

    private static boolean beyond(int rowWorld, long rowPosition, int world, long position) {
        return rowWorld > world || rowWorld == world && rowPosition > position;
    }

    /**
     * Per row: the actor palette index (checked against the palette by the caller).
     *
     * @return the indexes (the array itself: do not modify)
     */
    public int @NotNull [] actorIndexes() {
        if (actorIndexes == null) {
            actorIndexes = values(0, header.actorIds().length, "actor");
        }
        return actorIndexes;
    }

    /**
     * Per row: the action code.
     *
     * @return the codes (the array itself: do not modify)
     */
    public int @NotNull [] actions() {
        if (actions == null) {
            actions = values(1, Integer.MAX_VALUE, "action");
        }
        return actions;
    }

    /**
     * Per row: the subject column (0, or type palette index + 1).
     *
     * @return the values (the array itself: do not modify)
     */
    public int @NotNull [] subjects() {
        if (subjects == null) {
            subjects = values(2, Integer.MAX_VALUE, "subject");
        }
        return subjects;
    }

    /**
     * Per row: the secondary column (0, or type palette index + 1).
     *
     * @return the values (the array itself: do not modify)
     */
    public int @NotNull [] secondaries() {
        decodeSecondariesAndAmounts();
        return secondaries;
    }

    private void decodeSecondariesAndAmounts() {
        if (secondaries == null) {
            secondaries = values(3, Integer.MAX_VALUE, "secondary");
            amounts = amounts();
        }
    }

    /**
     * Per row one of the values after the place: 0 actor, 1 action, 2 subject, 3 secondary, 4 amount; from its own
     * column, or from the tuple table through the row's tuple.
     */
    private int @NotNull [] values(int value, int bound, @NotNull String what) {
        if (tupleColumn < 0) {
            return ints(actorColumn + value, bound, what);
        }
        int[] table = tableColumn(actorColumn + value, bound, what);
        int[] ids = tupleIds();
        int[] out = new int[rows];
        for (int i = 0; i < rows; i++) {
            out[i] = table[ids[i]];
        }
        return out;
    }

    private int @NotNull [] amounts() {
        if (tupleColumn < 0) {
            return ints(actorColumn + 4, Integer.MAX_VALUE, "amount");
        }
        int[] kinds = tableColumn(actorColumn + 4, UnitColumns.OTHER_AMOUNT + 1, "amount kind");
        int[] ids = tupleIds();
        ByteReader others = column(otherAmountColumn);
        int[] out = new int[rows];
        for (int i = 0; i < rows; i++) {
            int kind = kinds[ids[i]];
            if (kind == UnitColumns.OTHER_AMOUNT) {
                long amount = others.readVarLong() + UnitColumns.OTHER_AMOUNT;
                if (amount < UnitColumns.OTHER_AMOUNT || amount > Integer.MAX_VALUE) {
                    throw new CodecException("amount " + amount + " out of range in unit " + unit);
                }
                out[i] = (int) amount;
            } else {
                out[i] = kind;
            }
        }
        finish(others);
        return out;
    }

    /**
     * Whether the unit stores the rest of its rows as a tuple table ({@link UnitColumns#TUPLE_TABLE}).
     *
     * @return {@code true} for a format 3 unit with a table
     */
    boolean hasTupleTable() {
        return tupleColumn >= 0;
    }

    /**
     * Per tuple one of its values ({@link #hasTupleTable} units only): 0 actor palette index, 1 action, 2 subject,
     * 3 secondary.
     *
     * @param value which value
     * @return the values (a new array)
     */
    int @NotNull [] tupleValues(int value) {
        int bound = value == 0 ? header.actorIds().length : Integer.MAX_VALUE;
        return tableColumn(actorColumn + value, bound, switch (value) {
            case 0 -> "actor";
            case 1 -> "action";
            case 2 -> "subject";
            default -> "secondary";
        });
    }

    /**
     * Per row its tuple ({@link #hasTupleTable} units only).
     *
     * @return the tuple indexes (the array itself: do not modify)
     */
    int @NotNull [] rowTuples() {
        return tupleIds();
    }

    /** Format 3 with a tuple table: per row its tuple's index. */
    private int @NotNull [] tupleIds() {
        if (tupleIds == null) {
            int count = tupleCount();
            int width = count <= 256 ? 1 : 2;
            if (columnLengths[tupleColumn] != rows * width) {
                throw new CodecException("the tuple column of unit " + unit + " is not " + rows + " indexes");
            }
            int at = columnOffsets[tupleColumn];
            int[] out = new int[rows];
            for (int i = 0; i < rows; i++) {
                int tuple = width == 1 ? scalars[at + i] & 0xFF
                        : scalars[at + i] & 0xFF | (scalars[at + rows + i] & 0xFF) << 8;
                if (tuple >= count) {
                    throw new CodecException("tuple value " + tuple + " out of range in unit " + unit);
                }
                out[i] = tuple;
            }
            tupleIds = out;
        }
        return tupleIds;
    }

    /**
     * The tuple count ({@link #hasTupleTable} units only): the amount kind column holds one byte a tuple.
     *
     * @return the count
     */
    int tupleCount() {
        return columnLengths[actorColumn + 4];
    }

    private int @NotNull [] tableColumn(int column, int bound, @NotNull String what) {
        ByteReader in = column(column);
        int count = tupleCount();
        int[] out = new int[count];
        for (int t = 0; t < count; t++) {
            long value = in.readVarLong();
            if (value < 0 || value >= bound) {
                throw new CodecException(what + " value " + value + " out of range in unit " + unit);
            }
            out[t] = (int) value;
        }
        finish(in);
        return out;
    }

    /**
     * Builds one row, decoding whatever columns it still needs.
     *
     * @param row      the row in the unit
     * @param id       its id
     * @param flags    its flags
     * @param palettes the segment's palettes
     * @return the row
     * @throws CodecException when a column is corrupt
     */
    public @NotNull EventRow row(int row, long id, int flags, @NotNull Palettes palettes) {
        int world = header.worldIds()[worldIndexes()[row]];
        long position = position(row);
        int actor = palettes.actors()[index(actorIndexes()[row], palettes.actors().length, "actor")];
        int subject = type(subjects()[row], palettes);
        decodeSecondariesAndAmounts();
        int secondary = type(secondaries[row], palettes);
        return new EventRow(id, world, position, actor, actions()[row], subject, secondary, amounts[row], flags,
                data(row));
    }

    /**
     * Per row: whether it has a payload. Decodes the data-length column only.
     *
     * @return the flags (the array itself: do not modify)
     */
    public boolean @NotNull [] hasData() {
        if (dataStarts == null) {
            readDataStarts();
        }
        return hasData;
    }

    /**
     * One row's payload, decompressing the unit's payload frame the first time a payload is asked for.
     *
     * @param row the row in the unit
     * @return a copy of its payload, or {@code null} when it has none
     * @throws CodecException when the frame is corrupt
     */
    public byte @Nullable [] data(int row) {
        if (dataStarts == null) {
            readDataStarts();
        }
        if (!hasData[row]) {
            return null;
        }
        return Arrays.copyOfRange(payload(), dataStarts[row], dataStarts[row + 1]);
    }

    /**
     * Whether one row's payload passes an item search, read in place (no copy). Decompresses the unit's
     * payload frame the first time a payload is asked for.
     *
     * @param row   the row in the unit
     * @param items the item search
     * @return the rule's answer; a row without a payload is tested as {@code null}
     * @throws CodecException when the frame is corrupt
     */
    public boolean dataPasses(int row, @NotNull PayloadRule items) {
        if (dataStarts == null) {
            readDataStarts();
        }
        if (!hasData[row]) {
            return items.test(null);
        }
        return items.test(payload(), dataStarts[row], dataStarts[row + 1] - dataStarts[row]);
    }

    private byte @NotNull [] payload() {
        if (payload == null) {
            payload = payloadLength == 0 ? new byte[0] : Compression.decompress(bytes, payloadOffset, payloadLength);
            if (payload.length != dataStarts[rows]) {
                throw new CodecException("the payload frame of unit " + unit + " holds " + payload.length
                        + " bytes, its rows " + dataStarts[rows]);
            }
        }
        return payload;
    }

    /** Per row where its data starts in the payload, then the total; and which rows have data. */
    private void readDataStarts() {
        ByteReader in = column(dataColumn);
        int[] starts = new int[rows + 1];
        boolean[] present = new boolean[rows];
        long at = 0;
        for (int i = 0; i < rows; i++) {
            long length = in.readVarLong();
            if (length < 0 || length - 1 > Integer.MAX_VALUE - at) {
                throw new CodecException("data length out of range in unit " + unit);
            }
            starts[i] = (int) at;
            present[i] = length != 0;
            at += length == 0 ? 0 : length - 1;
        }
        finish(in);
        starts[rows] = (int) at;
        hasData = present;
        dataStarts = starts;
    }

    private int @NotNull [] ints(int column, int bound, @NotNull String what) {
        ByteReader in = column(column);
        int[] out = new int[rows];
        for (int i = 0; i < rows; i++) {
            long value = in.readVarLong();
            if (value < 0 || value >= bound) {
                throw new CodecException(what + " value " + value + " out of range in unit " + unit);
            }
            out[i] = (int) value;
        }
        finish(in);
        return out;
    }

    private @NotNull ByteReader column(int column) {
        return new ByteReader(scalars, columnOffsets[column], columnLengths[column]);
    }

    private void finish(@NotNull ByteReader in) {
        if (in.hasRemaining()) {
            throw new CodecException("unread bytes in a column of unit " + unit);
        }
    }

    private static int type(int value, @NotNull Palettes palettes) {
        return value == 0 ? 0 : palettes.types()[index(value - 1, palettes.types().length, "type")];
    }

    private static int index(long value, int size, @NotNull String what) {
        if (value < 0 || value >= size) {
            throw new CodecException(what + " index " + value + " out of " + size);
        }
        return (int) value;
    }

    /**
     * Checks every column and the payload frame, as a full decode must.
     *
     * @throws CodecException when something is corrupt
     */
    public void checkAll() {
        worldIndexes();
        positions();
        actorIndexes();
        actions();
        subjects();
        decodeSecondariesAndAmounts();
        if (dataStarts == null) {
            readDataStarts();
        }
        payload();
    }
}
