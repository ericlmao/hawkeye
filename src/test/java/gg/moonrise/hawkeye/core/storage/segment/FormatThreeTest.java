package gg.moonrise.hawkeye.core.storage.segment;

import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.WORLD_ORDER;
import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.assertRows;
import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.canonical;
import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.drafts;
import static gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.expected;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.storage.segment.SegmentFixtures.Draft;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import gg.moonrise.hawkeye.util.codec.binary.Compression;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.junit.jupiter.api.Test;

/**
 * Archive format 3 against format 2: the same rows written in both formats decode to the same rows, ids, stored
 * order and column matches, across the layouts each format chooses (position runs or not, tuple table or not, time
 * steps or offsets); format 2 bytes of the last format 2 build still decode; and a corrupt format 3 unit fails
 * with a {@link CodecException}.
 */
public class FormatThreeTest {

    /**
     * SHA-256 of header and body, then their lengths, of {@link #fixture} written with stored frames by the last
     * build that wrote format 2 (commit eb3967c): first the rows as the writer numbers them, then with ids shifted
     * so ranks are stored.
     */
    private static final List<String> FORMAT_TWO_DIGESTS = List.of(
            "8d6e499d969b1d59914cb215465fc2331155b992172fb5d8907917c42fb60a8d 6450+526208",
            "cd94322d47ff2878dafa4350d053668e62e660c393b178662abd151dffb04669 6451+531211");

    @Test
    public void bothFormatsDecodeTheSameRowsInEveryLayout() {
        Set<String> layouts = new TreeSet<>();
        for (Map.Entry<String, List<EventRow>> entry : datasets().entrySet()) {
            List<EventRow> rows = entry.getValue();
            List<Integer> worlds = rows.stream().map(EventRow::world).distinct().sorted().toList();
            PackedSegment three = Segments.encode(rows, worlds);
            PackedSegment two = FormatTwoSegments.encode(rows, worlds);
            SegmentHeader threeHeader = SegmentHeader.parse(three.header());
            SegmentHeader twoHeader = SegmentHeader.parse(two.header());
            assertEquals(SegmentHeader.VERSION, threeHeader.version());
            assertEquals(SegmentHeader.FORMAT_2, twoHeader.version());
            String name = entry.getKey();
            assertSameExceptFrames(twoHeader, threeHeader, name);

            List<EventRow> decoded = Segments.decode(threeHeader, three.body(), three.rolledBack());
            assertRows(expected(rows), decoded);
            assertRows(Segments.decode(twoHeader, two.body(), two.rolledBack()), decoded);
            assertArrayEquals(two.rolledBack(), three.rolledBack(), name);
            assertArrayEquals(two.rowUnits(), three.rowUnits(), name);
            byte[] shared = slice(three.body(), threeHeader.shared());
            assertArrayEquals(Segments.ids(twoHeader, slice(two.body(), twoHeader.shared())),
                    Segments.ids(threeHeader, shared), name + ": ids by ordinal");
            assertEquals(stored(twoHeader, two), stored(threeHeader, three), name + ": rows in stored order");
            for (EventFilter filter : filters(rows)) {
                assertEquals(matches(twoHeader, two, filter), matches(threeHeader, three, filter),
                        name + ": column matches of " + filter);
            }
            layouts.addAll(layouts(threeHeader, three.body()));
        }
        assertEquals(new TreeSet<>(List.of("scalars 0", "scalars 1", "scalars 2", "scalars 3", "time 0", "time 1")),
                layouts, "every layout is written by some dataset");
    }

    @Test
    public void formatTwoBytesOfTheLastFormatTwoBuildStillDecode() {
        List<String> digests = new ArrayList<>();
        for (List<EventRow> rows : fixture()) {
            PackedSegment two = FormatTwoSegments.encode(rows, WORLD_ORDER, Compression.STORED, Runnable::run);
            digests.add(digest(two));
            SegmentHeader header = SegmentHeader.parse(two.header());
            assertRows(expected(rows), Segments.decode(header, two.body(), two.rolledBack()));
        }
        assertEquals(FORMAT_TWO_DIGESTS, digests, "the test's format 2 writer writes what eb3967c wrote");
    }

    @Test
    public void aCorruptFormatThreeUnitFailsCleanly() {
        List<EventRow> rows = datasets().get("repetitive");
        PackedSegment packed = Segments.encode(rows, List.of(3));
        SegmentHeader header = SegmentHeader.parse(packed.header());
        assertTrue(layouts(header, packed.body()).contains("scalars 3"), "runs and a tuple table");
        Random random = new Random(12);
        int decoded = 0;
        for (int i = 0; i < 400; i++) {
            byte[] body = packed.body().clone();
            int unit = random.nextInt(header.unitCount());
            ByteRange range = header.unit(unit);
            // rewrite the unit's scalar frame stored, with one byte flipped, so the flip reaches the columns
            byte[] raw = Compression.decompress(body, range.offset(), header.unitInfo(unit).scalarLength());
            raw[random.nextInt(raw.length)] ^= (byte) (1 + random.nextInt(255));
            byte[] scalars = Compression.compress(raw, Compression.STORED);
            byte[] payload = Arrays.copyOfRange(body, range.offset() + header.unitInfo(unit).scalarLength(),
                    range.end());
            byte[] frames = Arrays.copyOf(scalars, scalars.length + payload.length);
            System.arraycopy(payload, 0, frames, scalars.length, payload.length);
            SegmentHeader changed = withScalarLength(header, unit, scalars.length);
            byte[] shared = slice(body, header.shared());
            try {
                Segments.decodeUnits(changed, shared, new int[] {unit}, List.of(frames), new int[0]);
                decoded++;
            } catch (CodecException expected) {
                // detected
            } catch (RuntimeException e) {
                fail("unexpected " + e, e);
            }
        }
        assertTrue(decoded < 400, "some flips are detected");
        byte[] header3 = packed.header();
        for (int cut = 0; cut < header3.length; cut++) {
            byte[] truncated = Arrays.copyOf(header3, cut);
            assertThrows(CodecException.class, () -> SegmentHeader.parse(truncated), "header cut at " + cut);
        }
    }

    /** Header facts that do not depend on how the frames are laid out are the same in both formats. */
    private static void assertSameExceptFrames(SegmentHeader two, SegmentHeader three, String name) {
        assertEquals(two.events(), three.events(), name);
        assertEquals(two.unplaced(), three.unplaced(), name);
        assertEquals(two.baseSlot(), three.baseSlot(), name);
        assertEquals(two.slotSpan(), three.slotSpan(), name);
        assertEquals(two.worlds(), three.worlds(), name);
        assertEquals(two.nodes(), three.nodes(), name);
        assertEquals(two.actors(), three.actors(), name);
        assertEquals(two.actionMask(), three.actionMask(), name);
        assertArrayEquals(two.chunkWorlds(), three.chunkWorlds(), name);
        assertArrayEquals(two.chunkBases(), three.chunkBases(), name);
        assertEquals(two.unplacedRegions(), three.unplacedRegions(), name);
        assertEquals(two.unitCount(), three.unitCount(), name);
        for (int u = 0; u < two.unitCount(); u++) {
            SegmentUnit a = two.unitInfo(u);
            SegmentUnit b = three.unitInfo(u);
            assertEquals(List.of(a.rows(), a.placed(), a.world(), a.position(), a.minSlot(), a.maxSlot(),
                    a.actionMask(), Arrays.toString(a.actors())), List.of(b.rows(), b.placed(), b.world(),
                    b.position(), b.minSlot(), b.maxSlot(), b.actionMask(), Arrays.toString(b.actors())), name);
        }
    }

    /** Which scalar modes the units use and which time mode the segment uses. */
    private static Set<String> layouts(SegmentHeader header, byte[] body) {
        Set<String> out = new TreeSet<>();
        for (int u = 0; u < header.unitCount(); u++) {
            ByteRange range = header.unit(u);
            out.add("scalars " + Compression.decompress(body, range.offset(), header.unitInfo(u).scalarLength())[0]);
        }
        out.add("time " + Compression.decompress(body, 0, header.frameLength(SharedFrame.TIME))[0]);
        return out;
    }

    private static List<String> stored(SegmentHeader header, PackedSegment packed) {
        byte[] shared = slice(packed.body(), header.shared());
        int[] all = new int[header.unitCount()];
        List<byte[]> frames = new ArrayList<>();
        for (int u = 0; u < all.length; u++) {
            all[u] = u;
            frames.add(slice(packed.body(), header.unit(u)));
        }
        return Segments.decodeUnits(header, shared, all, frames, packed.rolledBack()).stream()
                .map(row -> row.id() + " " + row.position() + " " + Arrays.toString(row.data())).toList();
    }

    private static List<String> matches(SegmentHeader header, PackedSegment packed, EventFilter filter) {
        int[] units = header.units(filter);
        List<byte[]> frames = new ArrayList<>();
        for (int unit : units) {
            frames.add(slice(packed.body(), header.unit(unit)));
        }
        Palettes palettes = Segments.palettes(header, slice(packed.body(), header.palettes()));
        SharedColumns shared = Segments.shared(header, slice(packed.body(), header.shared()));
        SegmentMatch match = Segments.match(header, filter, Optional.of(palettes), units, frames, packed.rolledBack());
        List<String> out = new ArrayList<>();
        out.add("count " + match.count(shared, filter::matchesId));
        match.rows(shared, filter::matchesId).forEach(row -> out.add(row.id() + " " + Arrays.toString(row.data())));
        return out;
    }

    /** A block, an area, an actor, an action and a type of the rows, and everything rolled back. */
    private static List<EventFilter> filters(List<EventRow> rows) {
        EventRow sample = rows.get(rows.size() / 3);
        long position = sample.position();
        int x = BlockPositions.x(position);
        int z = BlockPositions.z(position);
        List<EventFilter.WorldRange> box = BlockPositions.blockRanges(x - 20, z - 20, x + 20, z + 20).stream()
                .map(range -> EventFilter.WorldRange.of(sample.world(), range.from(), range.to())).toList();
        return List.of(
                filter(List.of(EventFilter.WorldRange.of(sample.world(), position, position)), Set.of(), Set.of(),
                        Set.of(), RollbackState.ANY),
                filter(box, Set.of(), Set.of(), Set.of(), RollbackState.ANY),
                filter(List.of(), Set.of(sample.actor()), Set.of(), Set.of(), RollbackState.ANY),
                filter(List.of(), Set.of(), Set.of(sample.action()), Set.of(sample.subject()), RollbackState.ANY),
                filter(List.of(), Set.of(), Set.of(), Set.of(), RollbackState.ROLLED_BACK));
    }

    private static EventFilter filter(List<EventFilter.WorldRange> positions, Set<Integer> actors,
            Set<Integer> actions, Set<Integer> types, RollbackState state) {
        return new EventFilter(0, Long.MAX_VALUE, Set.of(), positions, EventFilter.Bounds.NONE, Set.of(), actors,
                Set.of(), actions, types, Set.of(), state);
    }

    /**
     * Rows that make the format choose each layout: random rows around hot spots (runs, no table), repetitive
     * rows at a few busy blocks (runs and a table, time steps), rows at distinct places with distinct tuples (no
     * runs, no table, time offsets) and rows that repeat what happened at distinct places (a table without runs).
     */
    private static Map<String, List<EventRow>> datasets() {
        Map<String, List<EventRow>> out = new LinkedHashMap<>();
        out.put("random", canonical(drafts(new Random(42), 20_000, 18_000), WORLD_ORDER));
        Random random = new Random(21);
        List<Draft> repetitive = new ArrayList<>();
        long capture = 0;
        for (int p = 0; p < 120; p++) {
            long position = BlockPositions.pack(random.nextInt(200) - 100, random.nextInt(100),
                    random.nextInt(200) - 100);
            int actor = 1 + random.nextInt(20);
            long slot = 10_000 + random.nextInt(100);
            for (int i = 0; i < 300; i++) {
                slot += random.nextInt(3) == 0 ? 1 : 0;
                byte[] data = random.nextInt(5) == 0 ? new byte[] {3, 10, 0, (byte) random.nextInt(3)} : null;
                repetitive.add(new Draft(slot, 1, capture++, 3, position, actor, 21, 1 + random.nextInt(3), 0,
                        random.nextInt(4) == 0 ? 2 + random.nextInt(64) : random.nextInt(2),
                        random.nextInt(50) == 0 ? EventRow.ROLLED_BACK : 0, data));
            }
        }
        out.put("repetitive", canonical(repetitive, List.of(3)));
        List<Draft> scattered = new ArrayList<>();
        List<Draft> sameThing = new ArrayList<>();
        for (int i = 0; i < 20_000; i++) {
            long position = BlockPositions.pack(random.nextInt(60_000) - 30_000, random.nextInt(300) - 64,
                    random.nextInt(60_000) - 30_000);
            long slot = 20_000 + random.nextInt(5_000);
            scattered.add(new Draft(slot, 1 + random.nextInt(2), capture++, 5, position, 1 + random.nextInt(5_000),
                    random.nextInt(30), 1 + random.nextInt(10_000), random.nextInt(500), random.nextInt(100_000), 0,
                    random.nextInt(3) == 0 ? new byte[] {1, (byte) i, (byte) (i >> 8)} : null));
            sameThing.add(new Draft(slot, 1, capture++, 5, position, 1 + random.nextInt(3), 21, 1, 0, 1, 0,
                    null));
        }
        out.put("scattered", canonical(scattered, List.of(5)));
        out.put("same thing everywhere", canonical(sameThing, List.of(5)));
        return out;
    }

    /** The rows of the digest fixture: as the writer numbers them, then with shifted ids (ranks stored). */
    private static List<List<EventRow>> fixture() {
        List<EventRow> rows = canonical(drafts(new Random(42), 3_000, 2_000, 600), WORLD_ORDER);
        List<EventRow> shifted = new ArrayList<>();
        for (EventRow row : rows) {
            shifted.add(new EventRow(row.id() + 3, row.world(), row.position(), row.actor(), row.action(),
                    row.subject(), row.secondary(), row.amount(), row.flags(), row.data()));
        }
        return List.of(rows, shifted);
    }

    private static String digest(PackedSegment packed) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(packed.header());
            digest.update(packed.body());
            return HexFormat.of().formatHex(digest.digest()) + " " + packed.header().length + "+"
                    + packed.body().length;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static SegmentHeader withScalarLength(SegmentHeader header, int unit, int scalarLength) {
        List<SegmentUnit> units = new ArrayList<>();
        for (int u = 0; u < header.unitCount(); u++) {
            SegmentUnit info = header.unitInfo(u);
            units.add(u != unit ? info : new SegmentUnit(info.rows(), info.placed(), info.world(), info.position(),
                    info.minSlot(), info.maxSlot(), scalarLength, info.payloadLength(), info.actors(),
                    info.actionMask()));
        }
        int[] shared = new int[SharedFrame.values().length];
        for (SharedFrame frame : SharedFrame.values()) {
            shared[frame.ordinal()] = header.frameLength(frame);
        }
        return SegmentHeader.of(header.version(), header.events(), header.unplaced(), header.baseSlot(),
                header.slotSpan(), header.worldIds(), header.nodeIds(), header.actorIds(), header.actionMask(),
                header.chunkWorlds(), header.chunkBases(), header.unplacedRegions(), shared, units);
    }

    private static byte[] slice(byte[] body, ByteRange range) {
        return Arrays.copyOfRange(body, range.offset(), range.end());
    }
}
