package gg.moonrise.hawkeye.core.storage.segment;

import java.util.Arrays;

/**
 * The best ids a page read has seen, at most a limit of them: the newest for a newest-first page, the oldest
 * otherwise. A read offers every id it keeps (hot rows, then each segment's), and asks it whether an id can
 * still make the page ({@link #accepts}) before building a row for it. A binary heap of primitive ids with the
 * worst kept id on top. Not thread-safe.
 *
 * <p>An event that is packed while a page is read is found twice, in the hot table and in its new segment. Taken for
 * two, it would push another event off the page, so {@link #expect} is told the id range of every segment first: a
 * kept id within it is not taken again.
 */
public final class BestIds {

    private static final long[] NONE = {};

    private final int limit;
    private final boolean newestFirst;
    private long[] heap;
    private int size;
    /** The kept ids that the segment being read may hold too, sorted; empty for nearly every segment. */
    private long[] known = NONE;

    /**
     * An empty set.
     *
     * @param limit       the most ids kept (the page size); 0 or less keeps none
     * @param newestFirst {@code true} when larger ids are better
     */
    public BestIds(int limit, boolean newestFirst) {
        this.limit = Math.max(0, limit);
        this.newestFirst = newestFirst;
        this.heap = new long[Math.min(this.limit, 64)];
    }

    /**
     * Whether the limit is reached: from then on an id must beat {@link #worst()} to be kept.
     *
     * @return {@code true} when full
     */
    public boolean full() {
        return size >= limit;
    }

    /**
     * The worst id kept.
     *
     * @return the id
     * @throws IllegalStateException when nothing is kept
     */
    public long worst() {
        if (size == 0) {
            throw new IllegalStateException("no id is kept");
        }
        return id(heap[0]);
    }

    /**
     * Begins the next source of ids. Call it before the ids of a segment are offered.
     *
     * @param first the smallest id it holds
     * @param last  the largest id it holds
     */
    public void expect(long first, long last) {
        int inside = 0;
        for (int i = 0; i < size; i++) {
            if (id(heap[i]) >= first && id(heap[i]) <= last) {
                inside++;
            }
        }
        known = inside == 0 ? NONE : new long[inside];
        for (int i = 0; inside > 0; i++) {
            if (id(heap[i]) >= first && id(heap[i]) <= last) {
                known[--inside] = id(heap[i]);
            }
        }
        Arrays.sort(known);
    }

    /**
     * Whether an id would be kept if it were offered now.
     *
     * @param id the id
     * @return {@code true} when there is room or it beats the worst kept id, and it is not kept already
     */
    public boolean accepts(long id) {
        return (size < limit || limit > 0 && key(id) > heap[0])
                && (known.length == 0 || Arrays.binarySearch(known, id) < 0);
    }

    /**
     * Keeps an id when it can make the page, dropping the worst kept one when the set is full.
     *
     * @param id the id (not offered before)
     * @return {@code true} when the id is kept
     */
    public boolean offer(long id) {
        if (!accepts(id)) {
            return false;
        }
        long key = key(id);
        if (size < limit) {
            if (size == heap.length) {
                heap = Arrays.copyOf(heap, (int) Math.min(limit, Math.max(16L, heap.length * 2L)));
            }
            int at = size++;
            while (at > 0) {
                int parent = (at - 1) >>> 1;
                if (heap[parent] <= key) {
                    break;
                }
                heap[at] = heap[parent];
                at = parent;
            }
            heap[at] = key;
            return true;
        }
        int at = 0;
        while (true) {
            int child = 2 * at + 1;
            if (child >= size) {
                break;
            }
            if (child + 1 < size && heap[child + 1] < heap[child]) {
                child++;
            }
            if (heap[child] >= key) {
                break;
            }
            heap[at] = heap[child];
            at = child;
        }
        heap[at] = key;
        return true;
    }

    /**
     * Whether an id is at least as good as the worst kept one: after every candidate of a read was offered, the
     * candidates that pass are exactly the kept ones.
     *
     * @param id the id
     * @return {@code true} when the set is not full or the id does not lose to the worst kept id
     */
    public boolean keeps(long id) {
        return size < limit || limit > 0 && key(id) >= heap[0];
    }

    /** The order key of an id: larger is better (the id itself newest first, its negation oldest first). */
    private long key(long id) {
        return newestFirst ? id : -id;
    }

    private long id(long key) {
        return newestFirst ? key : -key;
    }
}
