package gg.moonrise.hawkeye.core.storage.segment;

import gg.moonrise.hawkeye.core.repository.event.EventRow;
import gg.moonrise.hawkeye.core.repository.event.ItemRule;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.LongPredicate;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The rows of some units of a segment whose columns passed an {@code EventFilter}'s column rules
 * ({@link Segments#match}): row numbers only, no ids, no {@link EventRow} objects, no payloads. The
 * rules that need ids are applied afterwards ({@link #count(SharedColumns, LongPredicate)},
 * {@link #rows}), and only when something matched.
 *
 * @see gg.moonrise.hawkeye.core.repository.event.EventFilter#matchesId
 */
public final class SegmentMatch {

    private final List<UnitScan> scans;
    private final List<int[]> matches;
    private final int[] rolledBack;
    private final int count;

    /**
     * The matches of some units.
     *
     * @param scans      the scanned units
     * @param matches    per unit: its matching row numbers, ascending
     * @param rolledBack the segment's ascending rolled-back ordinals
     */
    public SegmentMatch(@NotNull List<UnitScan> scans, @NotNull List<int[]> matches, int @NotNull [] rolledBack) {
        if (scans.size() != matches.size()) {
            throw new IllegalArgumentException(scans.size() + " units but " + matches.size() + " match lists");
        }
        this.scans = List.copyOf(scans);
        this.matches = List.copyOf(matches);
        this.rolledBack = rolledBack;
        this.count = matches.stream().mapToInt(rows -> rows.length).sum();
    }

    /**
     * How many rows passed the column rules.
     *
     * @return the count
     */
    public int count() {
        return count;
    }

    /**
     * The ordinals of the matching rows, unit by unit in the order scanned.
     *
     * @return the ordinals
     */
    public int @NotNull [] ordinals() {
        int[] out = new int[count];
        int size = 0;
        for (int u = 0; u < scans.size(); u++) {
            int start = scans.get(u).start();
            for (int row : matches.get(u)) {
                out[size++] = start + row;
            }
        }
        return out;
    }

    /**
     * How many matching rows also pass an id rule; computes ids, builds no rows.
     *
     * @param shared the segment's decoded shared frames
     * @param idRule the rules that need the id
     * @return the count
     */
    public int count(@NotNull SharedColumns shared, @NotNull LongPredicate idRule) {
        long[] ids = shared.ids();
        int out = 0;
        for (int ordinal : ordinals()) {
            if (idRule.test(ids[ordinal])) {
                out++;
            }
        }
        return out;
    }

    /**
     * How many matching rows pass an item search, when every id passes the id rules; builds no rows. A
     * unit's payload frame is decompressed for it.
     *
     * @param items the item search
     * @return the count
     * @throws CodecException when a frame is corrupt
     */
    public int count(@NotNull ItemRule items) {
        int out = 0;
        for (int u = 0; u < scans.size(); u++) {
            UnitScan scan = scans.get(u);
            for (int row : matches.get(u)) {
                if (scan.dataPasses(row, items)) {
                    out++;
                }
            }
        }
        return out;
    }

    /**
     * How many matching rows pass an id rule and an item search; builds no rows.
     *
     * @param shared the segment's decoded shared frames
     * @param idRule the rules that need the id
     * @param items  the item search
     * @return the count
     * @throws CodecException when a frame is corrupt
     */
    public int count(@NotNull SharedColumns shared, @NotNull LongPredicate idRule, @NotNull ItemRule items) {
        long[] ids = shared.ids();
        int out = 0;
        for (int u = 0; u < scans.size(); u++) {
            UnitScan scan = scans.get(u);
            int start = scan.start();
            for (int row : matches.get(u)) {
                if (idRule.test(ids[start + row]) && scan.dataPasses(row, items)) {
                    out++;
                }
            }
        }
        return out;
    }

    /**
     * Builds the matching rows that also pass an id rule, with their flags. A unit's payload frame is
     * decompressed only when one of those rows has data.
     *
     * @param shared the segment's decoded shared frames
     * @param idRule the rules that need the id
     * @return the rows, unit by unit in the order scanned, each in stored order
     * @throws CodecException when a column is corrupt
     */
    public @NotNull List<EventRow> rows(@NotNull SharedColumns shared, @NotNull LongPredicate idRule) {
        return rows(shared, idRule, null);
    }

    /**
     * Builds the matching rows that also pass an id rule and an item search, with their flags.
     *
     * @param shared the segment's decoded shared frames
     * @param idRule the rules that need the id
     * @param items  the item search, or {@code null} for none
     * @return the rows, unit by unit in the order scanned, each in stored order
     * @throws CodecException when a column is corrupt
     */
    public @NotNull List<EventRow> rows(@NotNull SharedColumns shared, @NotNull LongPredicate idRule,
            @Nullable ItemRule items) {
        long[] ids = shared.ids();
        List<EventRow> out = new ArrayList<>();
        for (int u = 0; u < scans.size(); u++) {
            UnitScan scan = scans.get(u);
            int start = scan.start();
            int flagAt = UnitDecoder.firstAtOrAfter(rolledBack, start);
            for (int row : matches.get(u)) {
                int ordinal = start + row;
                long id = ids[ordinal];
                if (!idRule.test(id) || items != null && !scan.dataPasses(row, items)) {
                    continue;
                }
                while (flagAt < rolledBack.length && rolledBack[flagAt] < ordinal) {
                    flagAt++;
                }
                int flags = flagAt < rolledBack.length && rolledBack[flagAt] == ordinal ? EventRow.ROLLED_BACK : 0;
                out.add(scan.row(row, id, flags, shared.palettes()));
            }
        }
        return out;
    }

    /**
     * Builds only the matching rows that can make a page of the best ids: those that pass the id rule and the
     * item search and that {@code best} still keeps after every candidate was offered to it. Every row a page
     * cannot use is skipped before it is built; an item search is applied best id first and stops once no
     * remaining candidate can beat the worst kept id. The ids built are offered to {@code best}, so it carries
     * the page's state on to the next segment.
     *
     * @param shared the segment's decoded shared frames
     * @param idRule the rules that need the id
     * @param items  the item search, or {@code null} for none
     * @param best   the best ids of the page so far (hot rows and earlier segments); updated
     * @return the rows, unit by unit in the order scanned, each in stored order
     * @throws CodecException when a column is corrupt
     */
    public @NotNull List<EventRow> rows(@NotNull SharedColumns shared, @NotNull LongPredicate idRule,
            @Nullable ItemRule items, @NotNull BestIds best) {
        long[] ids = shared.ids();
        int[] candidateUnits = new int[Math.min(count, 1_024)];
        int[] candidateRows = new int[candidateUnits.length];
        long[] candidateIds = new long[candidateUnits.length];
        int size = 0;
        for (int u = 0; u < scans.size(); u++) {
            int start = scans.get(u).start();
            for (int row : matches.get(u)) {
                long id = ids[start + row];
                if (!idRule.test(id) || !best.accepts(id)) {
                    continue;
                }
                if (items == null) {
                    best.offer(id);
                }
                if (size == candidateIds.length) {
                    int grown = Math.min(count, size * 2);
                    candidateUnits = Arrays.copyOf(candidateUnits, grown);
                    candidateRows = Arrays.copyOf(candidateRows, grown);
                    candidateIds = Arrays.copyOf(candidateIds, grown);
                }
                candidateUnits[size] = u;
                candidateRows[size] = row;
                candidateIds[size] = id;
                size++;
            }
        }
        boolean[] build = new boolean[size];
        if (items == null) {
            for (int i = 0; i < size; i++) {
                build[i] = best.keeps(candidateIds[i]);
            }
        } else {
            CandidateOrder order = new CandidateOrder(candidateIds, size, best);
            while (order.hasNext()) {
                int i = order.next();
                if (!best.accepts(candidateIds[i])) {
                    break;
                }
                if (scans.get(candidateUnits[i]).dataPasses(candidateRows[i], items)) {
                    best.offer(candidateIds[i]);
                    build[i] = true;
                }
            }
        }
        List<EventRow> out = new ArrayList<>();
        int unit = -1;
        int flagAt = 0;
        for (int i = 0; i < size; i++) {
            if (!build[i]) {
                continue;
            }
            UnitScan scan = scans.get(candidateUnits[i]);
            if (candidateUnits[i] != unit) {
                unit = candidateUnits[i];
                flagAt = UnitDecoder.firstAtOrAfter(rolledBack, scan.start());
            }
            int ordinal = scan.start() + candidateRows[i];
            while (flagAt < rolledBack.length && rolledBack[flagAt] < ordinal) {
                flagAt++;
            }
            int flags = flagAt < rolledBack.length && rolledBack[flagAt] == ordinal ? EventRow.ROLLED_BACK : 0;
            out.add(scan.row(candidateRows[i], candidateIds[i], flags, shared.palettes()));
        }
        return out;
    }

    /**
     * Candidate indexes, best id first, taken one at a time: a binary heap over the indexes, so an item search
     * that is satisfied by the first few candidates does not sort them all.
     */
    private static final class CandidateOrder {

        private final long[] ids;
        private final BestIds best;
        private final int[] heap;
        private int size;

        private CandidateOrder(long @NotNull [] ids, int count, @NotNull BestIds best) {
            this.ids = ids;
            this.best = best;
            this.heap = new int[count];
            for (int i = 0; i < count; i++) {
                heap[i] = i;
            }
            this.size = count;
            for (int i = size / 2 - 1; i >= 0; i--) {
                down(i);
            }
        }

        private boolean hasNext() {
            return size > 0;
        }

        private int next() {
            int top = heap[0];
            heap[0] = heap[--size];
            down(0);
            return top;
        }

        private void down(int at) {
            int index = heap[at];
            long key = best.key(ids[index]);
            while (true) {
                int child = 2 * at + 1;
                if (child >= size) {
                    break;
                }
                if (child + 1 < size && best.key(ids[heap[child + 1]]) > best.key(ids[heap[child]])) {
                    child++;
                }
                if (best.key(ids[heap[child]]) <= key) {
                    break;
                }
                heap[at] = heap[child];
                at = child;
            }
            heap[at] = index;
        }
    }
}
