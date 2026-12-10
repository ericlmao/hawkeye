package gg.moonrise.hawkeye.core.storage.segment;

import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.WORLD_ORDER;
import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.canonical;
import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.drafts;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.util.codec.binary.ByteReader;
import gg.moonrise.hawkeye.util.codec.binary.ByteWriter;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import gg.moonrise.hawkeye.util.codec.binary.Compression;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.UnaryOperator;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

@Slf4j
public class SegmentCorruptionTest {

    private static PackedSegment packed;
    private static PackedSegment withRanks;

    @BeforeAll
    public static void encodeOnce() {
        Random random = new Random(3);
        // Two placed units and one unplaced unit, in a few hundred chunks so the header stays short.
        List<EventRow> rows = canonical(drafts(random, Segments.UNIT_ROWS + 600, 400, 400), WORLD_ORDER);
        packed = Segments.encode(rows, WORLD_ORDER);
        assertEquals(3, SegmentHeader.parse(packed.header()).unitCount(), "several units of both kinds");
        List<EventRow> shifted = new ArrayList<>(rows.size());
        for (EventRow row : rows) {
            shifted.add(new EventRow(row.id() + 3, row.world(), row.position(), row.actor(), row.action(),
                    row.subject(), row.secondary(), row.amount(), row.flags(), row.data()));
        }
        withRanks = Segments.encode(shifted, WORLD_ORDER);
    }

    @Test
    public void truncatedHeadersAreRejected() {
        byte[] header = packed.header();
        for (int cut = 0; cut < header.length; cut++) {
            byte[] truncated = Arrays.copyOf(header, cut);
            assertThrows(CodecException.class, () -> SegmentHeader.parse(truncated), "cut at " + cut);
        }
    }

    @Test
    public void flippedHeaderBytesFailCleanly() {
        for (PackedSegment segment : List.of(packed, withRanks)) {
            Random random = new Random(9);
            int decoded = 0;
            for (int i = 0; i < 300; i++) {
                byte[] header = segment.header().clone();
                header[random.nextInt(header.length)] ^= (byte) (1 + random.nextInt(255));
                decoded += attempt(() -> {
                    SegmentHeader parsed = SegmentHeader.parse(header);
                    Segments.decode(parsed, segment.body(), segment.rolledBack());
                    decodeEachUnit(parsed, segment.body(), segment.rolledBack());
                });
            }
            log.info("{} of 300 flipped headers still decoded", decoded);
        }
    }

    @Test
    public void truncatedBodiesAreRejected() {
        SegmentHeader header = SegmentHeader.parse(packed.header());
        Random random = new Random(4);
        for (int i = 0; i < 100; i++) {
            byte[] truncated = Arrays.copyOf(packed.body(), random.nextInt(packed.body().length));
            assertThrows(CodecException.class, () -> Segments.decode(header, truncated, packed.rolledBack()));
        }
        ByteRange range = header.unit(0);
        byte[] shared = Arrays.copyOfRange(packed.body(), 0, header.shared().length());
        byte[] unit = Arrays.copyOfRange(packed.body(), range.offset(), range.end() - 1);
        assertThrows(CodecException.class,
                () -> Segments.decodeUnits(header, shared, new int[] {0}, List.of(unit), new int[0]));
        assertThrows(CodecException.class, () -> Segments.ids(header, Arrays.copyOf(shared, shared.length - 1)));
    }

    @Test
    public void flippedBodyBytesFailCleanly() {
        for (PackedSegment segment : List.of(packed, withRanks)) {
            SegmentHeader header = SegmentHeader.parse(segment.header());
            assertTrue(segment == packed || header.frameLength(SharedFrame.RANK) > 0);
            Random random = new Random(10);
            int decoded = 0;
            byte[] body = segment.body().clone();
            for (int i = 0; i < 300; i++) {
                // half the flips land in the shared frames, where every decode starts
                int at = i % 2 == 0 ? random.nextInt(header.shared().length()) : random.nextInt(body.length);
                byte original = body[at];
                body[at] ^= (byte) (1 + random.nextInt(255));
                decoded += attempt(() -> Segments.decode(header, body, segment.rolledBack()));
                body[at] = original;
            }
            log.info("{} of 300 flipped bodies still decoded", decoded);
        }
    }

    @Test
    public void aRegionListOutOfRangeOrOutOfOrderIsRejected() {
        SegmentHeader header = SegmentHeader.parse(packed.header());
        Regions regions = header.unplacedRegions();
        assertTrue(regions.size() > 0, "the fixture has unplaced rows");
        List<SegmentUnit> units = units(header);
        assertArrayEquals(header.toBytes(), rebuilt(header, regions, units).toBytes(), "rebuilt as it is");

        int worlds = header.worldIds().length;
        Regions outOfRange = new Regions(new int[] {worlds}, new int[] {0}, new int[] {0});
        assertCorrupt("region world index " + worlds + " out of " + worlds,
                () -> rebuilt(header, outOfRange, units));
        int world = regions.worlds()[0];
        Regions twice = new Regions(new int[] {world, world}, new int[] {regions.xs()[0], regions.xs()[0]},
                new int[] {regions.zs()[0], regions.zs()[0]});
        assertCorrupt("region list not sorted", () -> rebuilt(header, twice, units));
    }

    @Test
    public void aUnitWhosePositionsOrPayloadDisagreeWithItsRowsIsRejected() {
        SegmentHeader header = SegmentHeader.parse(packed.header());
        int unit = header.unitCount() - 1;
        assertTrue(header.unitInfo(unit).placed() && header.unitInfo(unit).payloadLength() > 0);
        // Rewritten as it is, the unit decodes: each case below fails on its one change.
        assertEquals(header.unitInfo(unit).rows(), decodeRewritten(header, unit, columns -> columns,
                payload -> payload).size());

        assertCorrupt("the payload frame of unit " + unit, () -> decodeRewritten(header, unit, columns -> columns,
                payload -> Arrays.copyOf(payload, payload.length + 1)));
        int maxChunk = (1 << 21) - 1;
        long[][] firstValues = {{1, maxChunk + 1}, {1, -maxChunk - 2}, {2, maxChunk + 1}, {2, -maxChunk - 2},
            {4, BlockPositions.MAX_Y + 1}, {4, BlockPositions.MIN_Y - 1}};
        for (long[] first : firstValues) {
            assertCorrupt("position out of range in row", () -> decodeRewritten(header, unit,
                    columns -> withFirst(columns, (int) first[0], first[1]), payload -> payload));
        }
    }

    private static void assertCorrupt(String expected, Executable decode) {
        CodecException failure = assertThrows(CodecException.class, decode);
        assertTrue(failure.getMessage().contains(expected), failure.getMessage());
    }

    private static List<SegmentUnit> units(SegmentHeader header) {
        List<SegmentUnit> units = new ArrayList<>();
        for (int u = 0; u < header.unitCount(); u++) {
            units.add(header.unitInfo(u));
        }
        return units;
    }

    /** The header with other regions and units, validated like a parsed one. */
    private static SegmentHeader rebuilt(SegmentHeader header, Regions regions, List<SegmentUnit> units) {
        int[] shared = new int[SharedFrame.values().length];
        for (SharedFrame frame : SharedFrame.values()) {
            shared[frame.ordinal()] = header.frameLength(frame);
        }
        return SegmentHeader.of(header.version(), header.events(), header.unplaced(), header.baseSlot(), header.slotSpan(),
                header.worldIds(), header.nodeIds(), header.actorIds(), header.actionMask(), header.chunkWorlds(),
                header.chunkBases(), regions, shared, units);
    }

    /**
     * Decodes one unit of {@link #packed} after rewriting its scalar columns and its raw payload; both frames
     * are written back stored (uncompressed) and the header given their new lengths.
     */
    private static List<EventRow> decodeRewritten(SegmentHeader header, int unit, UnaryOperator<byte[][]> columns,
            UnaryOperator<byte[]> payload) {
        SegmentUnit info = header.unitInfo(unit);
        ByteRange range = header.unit(unit);
        ByteReader scalars = new ByteReader(Compression.decompress(packed.body(), range.offset(), info.scalarLength()));
        int mode = scalars.readByte();
        List<byte[]> split = new ArrayList<>();
        while (scalars.hasRemaining()) {
            split.add(scalars.readRaw(scalars.readVarInt()));
        }
        ByteWriter joined = new ByteWriter(range.length() * 4);
        joined.writeByte(mode);
        for (byte[] column : columns.apply(split.toArray(byte[][]::new))) {
            joined.writeVarLong(column.length).writeRaw(column);
        }
        byte[] scalarFrame = Compression.compress(joined.toByteArray(), Compression.STORED);
        byte[] payloadFrame = Compression.compress(payload.apply(Compression.decompress(packed.body(),
                range.offset() + info.scalarLength(), info.payloadLength())), Compression.STORED);

        List<SegmentUnit> units = units(header);
        units.set(unit, new SegmentUnit(info.rows(), info.placed(), info.world(), info.position(), info.minSlot(),
                info.maxSlot(), scalarFrame.length, payloadFrame.length, info.actors(), info.actionMask()));
        SegmentHeader changed = rebuilt(header, header.unplacedRegions(), units);
        byte[] frames = Arrays.copyOf(scalarFrame, scalarFrame.length + payloadFrame.length);
        System.arraycopy(payloadFrame, 0, frames, scalarFrame.length, payloadFrame.length);
        byte[] shared = Arrays.copyOfRange(packed.body(), 0, header.shared().length());
        return Segments.decodeUnits(changed, shared, new int[] {unit}, List.of(frames), new int[0]);
    }

    /** The columns with the first zig-zag value of one column replaced. */
    private static byte[][] withFirst(byte[][] columns, int column, long value) {
        ByteReader in = new ByteReader(columns[column]);
        ByteWriter out = new ByteWriter(columns[column].length + 8);
        out.writeZigZag(value);
        in.readZigZag();
        while (in.hasRemaining()) {
            out.writeZigZag(in.readZigZag());
        }
        byte[][] changed = columns.clone();
        changed[column] = out.toByteArray();
        return changed;
    }

    private static void decodeEachUnit(SegmentHeader header, byte[] body, int[] rolledBack) {
        ByteRange shared = header.shared();
        byte[] sharedBytes = Arrays.copyOfRange(body, shared.offset(), Math.min(body.length, shared.end()));
        SharedColumns columns = Segments.shared(header, sharedBytes);
        for (int u = 0; u < header.unitCount(); u++) {
            ByteRange range = header.unit(u);
            byte[] frames = Arrays.copyOfRange(body, Math.min(range.offset(), body.length),
                    Math.min(range.end(), body.length));
            Segments.decodeUnits(header, columns, new int[] {u}, List.of(frames), rolledBack);
        }
    }

    /** Runs a decode: 1 when it succeeds, 0 on a {@link CodecException}, a failure on anything else. */
    private static int attempt(Runnable decode) {
        try {
            decode.run();
            return 1;
        } catch (CodecException expected) {
            return 0;
        } catch (IllegalArgumentException e) {
            // only the caller-supplied ordinals may be refused this way
            if (e.getMessage() != null && e.getMessage().startsWith("rolled-back ordinals")) {
                return 0;
            }
            fail("unexpected " + e, e);
            return 0;
        } catch (RuntimeException | OutOfMemoryError e) {
            fail("unexpected " + e, e);
            return 0;
        }
    }
}
