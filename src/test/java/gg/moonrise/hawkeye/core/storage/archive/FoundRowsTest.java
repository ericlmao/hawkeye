package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.NavigableMap;
import java.util.Random;
import java.util.TreeMap;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What a read of every match has found, when it is far too much and in too little order to be merged. */
public class FoundRowsTest {

    private static final int EVENTS = 6_000;

    /** The event table is read before the archive, so the row it has of an event comes first. */
    @ParameterizedTest
    @ValueSource(ints = {20, Long.SIZE})
    public void ofAnEventThatIsFoundTwiceTheFirstRowStaysAndItCountsOnce(int bits) {
        Random random = new Random(9);
        NavigableMap<Long, EventRow> expected = new TreeMap<>();
        List<EventRow> hot = new ArrayList<>();
        List<EventRow> packed = new ArrayList<>();
        while (hot.size() < EVENTS) {
            // The first id is all zero bytes: in which bytes the others differ must not be taken from its bits.
            long id = hot.isEmpty() ? 0 : random.nextLong() >>> (Long.SIZE - bits);
            EventRow row = row(id, EventRow.ROLLED_BACK);
            if (expected.putIfAbsent(row.id(), row) == null) {
                hot.add(row);
                if (hot.size() % 3 == 0) {
                    packed.add(row(row.id(), 0));
                }
            }
        }
        Collections.shuffle(packed, random);

        FoundRows found = new FoundRows(EVENTS);
        for (EventRow row : hot) {
            assertTrue(found.add(row));
        }
        assertTrue(found.addAll(packed), "as many events as wanted, although there are more rows");
        assertEquals(List.copyOf(expected.values()), found.sorted());

        long other = 0;
        while (expected.containsKey(other)) {
            other++;
        }
        assertFalse(found.addAll(List.of(row(other, 0))), "one event more");
        assertTrue(found.tooMany());
    }

    private static @NotNull EventRow row(long id, int flags) {
        return new EventRow(id, 1, 1, 1, 1, 1, 0, 0, flags, null);
    }
}
