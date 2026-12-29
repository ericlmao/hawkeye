package gg.moonrise.hawkeye.core.storage.archive;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.repository.archive.SegmentRange;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Finding the rows of some events: segments keep theirs by place, and ids reach up to the largest number. */
public class FlagTargetsTest {

    @Test
    public void rowsAreFoundInAnyOrderAndUpToTheLargestId() {
        long last = Long.MAX_VALUE;
        FlagTargets targets = new FlagTargets(List.of(last, 40L, 7L, 40L, 20L));

        SegmentRange whole = new SegmentRange(1, 5, last);
        targets.find(whole, new long[] {40, 5, last, 7, 41});
        assertArrayEquals(new int[] {0, 2, 3}, targets.rowsIn(1).orElseThrow());

        // Its range reaches over an id it does not hold.
        SegmentRange around = new SegmentRange(2, 19, 21);
        assertTrue(targets.mayBeIn(around));
        targets.find(around, new long[] {21, 19});
        assertArrayEquals(new int[0], targets.rowsIn(2).orElseThrow());

        assertFalse(targets.mayBeIn(new SegmentRange(3, 8, 19)));
        assertTrue(targets.rowsIn(3).isEmpty());
    }
}
