package gg.moonrise.hawkeye.core.storage.segment;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.util.codec.binary.ByteWriter;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.Arrays;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/**
 * The raw frames of one unit while it is written (archive format 3). The scalar frame is a mode byte, then
 * columns, each as {@code varint byte length + bytes}:
 * <ul>
 *   <li>Places, one entry per row, or with {@link #POSITION_RUNS} one per run of consecutive rows at the same
 *       (world, position): world index; chunk x delta and chunk z delta (zig-zag); local ({@code (x & 15) << 4 |
 *       (z & 15)}, one byte); y. In a placed unit, an entry in the same world and chunk as the previous one
 *       stores the local as its increase over the previous local (rows are sorted by position, so it never
 *       falls) and, when the local is unchanged too, y as its increase (a varint); otherwise y is the zig-zag
 *       delta. With runs, a last places column holds each run's length minus one.</li>
 *   <li>The rest of a row, either as five columns (actor palette index, action code, subject, secondary,
 *       amount) or, with {@link #TUPLE_TABLE}, as a table of the distinct (actor, action, subject, secondary,
 *       amount kind) tuples, most frequent first (five columns of one value per tuple; the amount kind is 0 for
 *       amount 0, 1 for amount 1, 2 for any other), then per row its tuple's index (one byte with up to 256
 *       tuples, else two byte planes, low bytes first: read without decoding a varint), then the amounts of the rows
 *       of kind 2, each minus 2.</li>
 *   <li>Data length (0 for none, else length + 1).</li>
 * </ul>
 * Subject and secondary are 0 or type palette index + 1; deltas start from 0 in every unit. Runs pay off where
 * rows repeat a place (hopper lines, farms, pistons) and the table where they repeat what happened (the same
 * hopper moving the same item); each is chosen per unit when it saves enough, so scattered rows keep the plain
 * columns. The payload frame is the data bytes of the unit's rows, concatenated in row order.
 */
public final class UnitColumns {

    /** Mode bit: the places are stored once per run of rows at the same place. */
    public static final int POSITION_RUNS = 1;

    /** Mode bit: the rest of a row is an index into a table of distinct tuples. */
    public static final int TUPLE_TABLE = 2;

    /** The amount kind of a tuple whose rows' amounts are stored apart. */
    static final int OTHER_AMOUNT = 2;

    private final boolean placed;
    private final int[] worlds;
    private final long[] positions;
    private final int[] actors;
    private final int[] actions;
    private final int[] subjects;
    private final int[] secondaries;
    private final int[] amounts;
    private final byte[][] data;
    private int rows;

    /**
     * Empty columns.
     *
     * @param capacity how many rows will be added at most
     * @param placed   whether the unit holds placed rows (sorted by world and position)
     */
    public UnitColumns(int capacity, boolean placed) {
        this.placed = placed;
        worlds = new int[capacity];
        positions = new long[capacity];
        actors = new int[capacity];
        actions = new int[capacity];
        subjects = new int[capacity];
        secondaries = new int[capacity];
        amounts = new int[capacity];
        data = new byte[capacity][];
    }

    /**
     * Adds a row.
     *
     * @param world     the row's header world index
     * @param row       the row
     * @param actor     its actor palette index
     * @param subject   its subject column value
     * @param secondary its secondary column value
     */
    public void add(int world, @NotNull EventRow row, int actor, int subject, int secondary) {
        int i = rows++;
        worlds[i] = world;
        positions[i] = row.position();
        actors[i] = actor;
        actions[i] = row.action();
        subjects[i] = subject;
        secondaries[i] = secondary;
        amounts[i] = row.amount();
        data[i] = row.data();
    }

    /**
     * The raw scalar frame.
     *
     * @return the mode byte and the columns, each length-prefixed
     */
    public byte @NotNull [] scalars() {
        int entries = 1;
        for (int i = 1; i < rows; i++) {
            entries += worlds[i] != worlds[i - 1] || positions[i] != positions[i - 1] ? 1 : 0;
        }
        // Runs cost a column of their own: worth it once a fifth of the rows repeat the place before them.
        boolean runs = (long) entries * 5 < (long) rows * 4;
        Optional<Tuples> tuples = Tuples.of(rows, actors, actions, subjects, secondaries, amounts);
        boolean table = tuples.isPresent();
        ByteWriter out = new ByteWriter(rows * 8 + 64);
        out.writeByte((runs ? POSITION_RUNS : 0) | (table ? TUPLE_TABLE : 0));
        writePlaces(out, runs, rows);
        if (tuples.isPresent()) {
            tuples.get().write(out, rows, amounts);
        } else {
            column(out, actors);
            column(out, actions);
            column(out, subjects);
            column(out, secondaries);
            column(out, amounts);
        }
        ByteWriter lengths = new ByteWriter(rows + 8);
        for (int i = 0; i < rows; i++) {
            lengths.writeVarLong(data[i] == null ? 0 : data[i].length + 1L);
        }
        out.writeBytes(lengths);
        return out.toByteArray();
    }

    private void writePlaces(@NotNull ByteWriter out, boolean runs, int rowCount) {
        ByteWriter worldColumn = new ByteWriter(rowCount + 8);
        ByteWriter xColumn = new ByteWriter(rowCount + 8);
        ByteWriter zColumn = new ByteWriter(rowCount + 8);
        ByteWriter localColumn = new ByteWriter(rowCount + 8);
        ByteWriter yColumn = new ByteWriter(rowCount + 8);
        ByteWriter runColumn = new ByteWriter(runs ? rowCount + 8 : 0);
        int world = 0;
        int chunkX = 0;
        int chunkZ = 0;
        int local = 0;
        int y = 0;
        int i = 0;
        while (i < rowCount) {
            int end = i + 1;
            if (runs) {
                while (end < rowCount && worlds[end] == worlds[i] && positions[end] == positions[i]) {
                    end++;
                }
                runColumn.writeVarLong(end - i - 1L);
            }
            long position = positions[i];
            int nextX = BlockPositions.chunkX(position);
            int nextZ = BlockPositions.chunkZ(position);
            int nextLocal = (BlockPositions.x(position) & 15) << 4 | (BlockPositions.z(position) & 15);
            int nextY = BlockPositions.y(position);
            boolean sameChunk = placed && i > 0 && worlds[i] == world && nextX == chunkX && nextZ == chunkZ;
            worldColumn.writeVarLong(worlds[i]);
            xColumn.writeZigZag((long) nextX - chunkX);
            zColumn.writeZigZag((long) nextZ - chunkZ);
            if (sameChunk) {
                if (nextLocal < local || nextLocal == local && nextY < y) {
                    throw new IllegalStateException("placed rows are not sorted by position");
                }
                localColumn.writeByte(nextLocal - local);
                if (nextLocal == local) {
                    yColumn.writeVarLong((long) nextY - y);
                } else {
                    yColumn.writeZigZag((long) nextY - y);
                }
            } else {
                localColumn.writeByte(nextLocal);
                yColumn.writeZigZag((long) nextY - y);
            }
            world = worlds[i];
            chunkX = nextX;
            chunkZ = nextZ;
            local = nextLocal;
            y = nextY;
            i = end;
        }
        out.writeBytes(worldColumn).writeBytes(xColumn).writeBytes(zColumn).writeBytes(localColumn)
                .writeBytes(yColumn);
        if (runs) {
            out.writeBytes(runColumn);
        }
    }

    private void column(@NotNull ByteWriter out, int @NotNull [] values) {
        ByteWriter column = new ByteWriter(rows + 8);
        for (int i = 0; i < rows; i++) {
            column.writeVarLong(values[i]);
        }
        out.writeBytes(column);
    }

    /**
     * The raw payload frame.
     *
     * @return the data bytes in row order, empty when no row has data
     */
    public byte @NotNull [] payload() {
        int length = 0;
        for (int i = 0; i < rows; i++) {
            length += data[i] == null ? 0 : data[i].length;
        }
        byte[] out = new byte[length];
        int at = 0;
        for (int i = 0; i < rows; i++) {
            if (data[i] != null) {
                System.arraycopy(data[i], 0, out, at, data[i].length);
                at += data[i].length;
            }
        }
        return out;
    }

    /** The distinct tuples of a unit, most frequent first, and each row's index into them. */
    private record Tuples(int[] actor, int[] action, int[] subject, int[] secondary, int[] amountKind, int size,
            int[] rowTuples) {

        /**
         * The table, or empty when the rows repeat too little: at least eight rows a tuple on average. A larger
         * table saves little over the plain columns, and every read of the unit that needs one of its values
         * decodes the whole table first.
         */
        static @NotNull Optional<Tuples> of(int rows, int @NotNull [] actors, int @NotNull [] actions, int @NotNull [] subjects,
                int @NotNull [] secondaries, int @NotNull [] amounts) {
            int capacity = Integer.highestOneBit(Math.max(16, rows * 2) - 1) << 1;
            int mask = capacity - 1;
            int[] slots = new int[capacity];
            Arrays.fill(slots, -1);
            int limit = rows / 8;
            int[] actor = new int[limit + 1];
            int[] action = new int[limit + 1];
            int[] subject = new int[limit + 1];
            int[] secondary = new int[limit + 1];
            int[] kind = new int[limit + 1];
            int[] counts = new int[limit + 1];
            int[] rowTuples = new int[rows];
            int size = 0;
            for (int i = 0; i < rows; i++) {
                int amountKind = Math.min(amounts[i], OTHER_AMOUNT);
                int hash = (((actors[i] * 31 + actions[i]) * 31 + subjects[i]) * 31 + secondaries[i]) * 31
                        + amountKind;
                int slot = (hash * 0x9E3779B9 >>> 7) & mask;
                int found;
                while ((found = slots[slot]) >= 0 && (actor[found] != actors[i] || action[found] != actions[i]
                        || subject[found] != subjects[i] || secondary[found] != secondaries[i]
                        || kind[found] != amountKind)) {
                    slot = (slot + 1) & mask;
                }
                if (found < 0) {
                    if (size == limit) {
                        return Optional.empty();
                    }
                    found = size++;
                    slots[slot] = found;
                    actor[found] = actors[i];
                    action[found] = actions[i];
                    subject[found] = subjects[i];
                    secondary[found] = secondaries[i];
                    kind[found] = amountKind;
                }
                counts[found]++;
                rowTuples[i] = found;
            }
            // Most frequent first, ties in order of first appearance: sort (count descending, first index).
            long[] order = new long[size];
            for (int t = 0; t < size; t++) {
                order[t] = (long) (Integer.MAX_VALUE - counts[t]) << 32 | t;
            }
            Arrays.sort(order);
            int[] rank = new int[size];
            int[][] sorted = new int[5][size];
            for (int r = 0; r < size; r++) {
                int t = (int) order[r];
                rank[t] = r;
                sorted[0][r] = actor[t];
                sorted[1][r] = action[t];
                sorted[2][r] = subject[t];
                sorted[3][r] = secondary[t];
                sorted[4][r] = kind[t];
            }
            for (int i = 0; i < rows; i++) {
                rowTuples[i] = rank[rowTuples[i]];
            }
            return Optional.of(new Tuples(sorted[0], sorted[1], sorted[2], sorted[3], sorted[4], size, rowTuples));
        }

        void write(@NotNull ByteWriter out, int rows, int @NotNull [] amounts) {
            for (int[] values : new int[][] {actor, action, subject, secondary, amountKind}) {
                ByteWriter column = new ByteWriter(size * 2 + 8);
                for (int t = 0; t < size; t++) {
                    column.writeVarLong(values[t]);
                }
                out.writeBytes(column);
            }
            // Tuple indexes in byte planes: one byte each up to 256 tuples, else a low and a high plane.
            int width = size <= 256 ? 1 : 2;
            byte[] ids = new byte[rows * width];
            ByteWriter others = new ByteWriter(16);
            for (int i = 0; i < rows; i++) {
                int tuple = rowTuples[i];
                ids[i] = (byte) tuple;
                if (width == 2) {
                    ids[rows + i] = (byte) (tuple >>> 8);
                }
                if (amountKind[tuple] == OTHER_AMOUNT) {
                    others.writeVarLong(amounts[i] - 2L);
                }
            }
            out.writeBytes(ids).writeBytes(others);
        }
    }
}
