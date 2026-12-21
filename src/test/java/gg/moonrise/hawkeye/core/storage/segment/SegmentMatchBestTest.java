package gg.moonrise.hawkeye.core.storage.segment;

import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.compound;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.item;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.str;
import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.event.PayloadRule;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/**
 * {@link SegmentMatch#rows(SharedColumns, java.util.function.LongPredicate, PayloadRule, BestIds)} builds exactly the
 * rows of a segment that are among a page's best ids, given the ids a read kept before it (hot rows): the same rows
 * as building every match and trimming, for both orders, page sizes from 1 to more than the segment holds, and an
 * item search (tested only for rows that can still make the page).
 */
public class SegmentMatchBestTest {

    @Test
    public void buildsTheRowsThatMakeThePageAndNoOthers() {
        Random random = new Random(20_261_210L);
        List<EventRow> rows = new ArrayList<>();
        for (EventRow row : SegmentFixtures.canonical(SegmentFixtures.drafts(random, 9_000, 3_000),
                SegmentFixtures.WORLD_ORDER)) {
            byte[] data = random.nextInt(3) == 0 ? PayloadCodec.encode(new Payload.Item(item("minecraft:stick",
                    compound("minecraft:custom_name", str(random.nextInt(5) == 0 ? "Excalibur" : "Stick")))))
                    : row.data();
            rows.add(new EventRow(row.id(), row.world(), row.position(), row.actor(), row.action(), row.subject(),
                    row.secondary(), row.amount(), row.flags(), data));
        }
        PackedSegment packed = Segments.encode(rows, SegmentFixtures.WORLD_ORDER);
        SegmentHeader header = SegmentHeader.parse(packed.header());
        byte[] body = packed.body();
        SharedColumns shared = Segments.shared(header, slice(body, header.shared()));
        Palettes palettes = Segments.palettes(header, slice(body, header.palettes()));
        long[] ids = rows.stream().mapToLong(EventRow::id).sorted().toArray();
        // Ids a read found before this segment: not in it, spread over its range and beyond.
        long[] hot = LongStream.range(0, 40).map(i -> EventIds.fromSlot(EventIds.slot(ids[random.nextInt(ids.length)])
                + random.nextInt(3) - 1, 900 + (int) i, 0)).toArray();

        for (Map.Entry<String, EventFilter> entry : filters(rows.get(random.nextInt(rows.size()))).entrySet()) {
            EventFilter filter = entry.getValue();
            int[] units = header.units(filter);
            List<byte[]> frames = Arrays.stream(units).mapToObj(unit -> slice(body, header.unit(unit))).toList();
            List<EventRow> every = Segments.match(header, filter, Optional.of(palettes), units, frames,
                    packed.rolledBack()).rows(shared, filter::matchesId, rule(filter));
            for (boolean newestFirst : new boolean[] {true, false}) {
                for (int limit : new int[] {1, 10, 333, 100_000}) {
                    String label = entry.getKey() + ", " + (newestFirst ? "newest" : "oldest") + " " + limit;
                    Comparator<Long> best = newestFirst ? Comparator.reverseOrder() : Comparator.naturalOrder();
                    List<Long> page = LongStream.concat(every.stream().mapToLong(EventRow::id), Arrays.stream(hot))
                            .boxed().sorted(best).limit(limit).toList();
                    Set<Long> pageIds = new HashSet<>(page);
                    List<EventRow> expected = every.stream().filter(row -> pageIds.contains(row.id()))
                            .sorted(Comparator.comparingLong(EventRow::id)).toList();

                    BestIds kept = new BestIds(limit, newestFirst);
                    Arrays.stream(hot).forEach(kept::offer);
                    List<EventRow> built = new ArrayList<>(Segments.match(header, filter, Optional.of(palettes), units,
                            frames, packed.rolledBack()).rows(shared, filter::matchesId, rule(filter), kept));
                    built.sort(Comparator.comparingLong(EventRow::id));

                    SegmentFixtures.assertRows(expected, built);
                    assertEquals(page.size() == limit, kept.full(), label);
                    assertEquals(page.getLast().longValue(), kept.worst(), label + ": the worst kept id");
                }
            }
        }
    }

    private static PayloadRule rule(EventFilter filter) {
        return filter.filtersPayloads() ? filter.payloadRule() : null;
    }

    private static Map<String, EventFilter> filters(EventRow sample) {
        Map<String, EventFilter> out = new LinkedHashMap<>();
        out.put("everything", EventFilter.everything(0, Long.MAX_VALUE));
        out.put("one block", filter(List.of(EventFilter.WorldRange.of(sample.world(), sample.position(),
                sample.position())), Set.of(), RollbackState.ANY, ItemSearch.NONE));
        out.put("one actor, not rolled back", filter(List.of(), Set.of(sample.actor()), RollbackState.ACTIVE,
                ItemSearch.NONE));
        out.put("a name", filter(List.of(), Set.of(), RollbackState.ANY, new ItemSearch(Set.of("excalibur"),
                Set.of())));
        return out;
    }

    private static EventFilter filter(List<EventFilter.WorldRange> positions, Set<Integer> actors,
            RollbackState state, ItemSearch items) {
        return new EventFilter(0, Long.MAX_VALUE, Set.of(), positions, EventFilter.Bounds.NONE, Set.of(), actors,
                Set.of(), Set.of(), Set.of(), Set.of(), state, items);
    }

    private static byte[] slice(byte[] body, ByteRange range) {
        return Arrays.copyOfRange(body, range.offset(), range.offset() + range.length());
    }
}
