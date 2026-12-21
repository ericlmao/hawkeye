package gg.moonrise.hawkeye.core.service.lookup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.EventCount;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.util.List;
import org.junit.jupiter.api.Test;

public class LookupMergeTest {

    private static final long NOW = 1_780_000_000_000L;

    @Test
    public void pagesOfSeveralShardsMergeNewestFirst() {
        List<ShardResult<List<StoredEvent>>> results = List.of(
                new ShardResult.Read<>("home", List.of(event(1, 1), event(4, 1), event(7, 1))),
                new ShardResult.Read<>("east", List.of(event(2, 2), event(3, 2), event(8, 2))));

        LookupOutcome.Page page = assertInstanceOf(LookupOutcome.Page.class, LookupMerge.page(results, 4, true));

        assertEquals(List.of(1L, 2L, 3L, 4L), page.events().stream().map(LookupMergeTest::age).toList());
        assertTrue(page.hasMore());
        assertEquals(page.events().getLast().id(), page.nextCursor());
        assertTrue(page.warnings().isEmpty());

        LookupOutcome.Page oldest = assertInstanceOf(LookupOutcome.Page.class, LookupMerge.page(List.of(
                new ShardResult.Read<>("home", List.of(event(7, 1), event(4, 1), event(1, 1))),
                new ShardResult.Read<>("east", List.of(event(8, 2), event(3, 2), event(2, 2)))), 4, false));
        assertEquals(List.of(8L, 7L, 4L, 3L), oldest.events().stream().map(LookupMergeTest::age).toList(),
                "oldest first interleaves the shards the other way");
        assertEquals(oldest.events().getLast().id(), oldest.nextCursor());

        // Imported history keeps its recorder's ids, so two shards may hold the same id: the recorder breaks the tie,
        // the other way round oldest first, and a cursor after one of them still reaches the other.
        StoredEvent alpha = recorded(event(5, 1), "alpha");
        StoredEvent beta = recorded(event(5, 1), "beta");
        List<ShardResult<List<StoredEvent>>> tied = List.of(new ShardResult.Read<>("home", List.of(beta)),
                new ShardResult.Read<>("east", List.of(alpha)));
        assertEquals(List.of(alpha, beta), assertInstanceOf(LookupOutcome.Page.class,
                LookupMerge.page(tied, 2, true)).events());
        assertEquals(List.of(beta, alpha), assertInstanceOf(LookupOutcome.Page.class,
                LookupMerge.page(tied, 2, false)).events());
        assertEquals(List.of(false, true), List.of(LookupCursor.after(alpha).includes(alpha, true),
                LookupCursor.after(alpha).includes(beta, true)));
        assertEquals(List.of(true, false), List.of(LookupCursor.after(beta).includes(alpha, false),
                LookupCursor.after(beta).includes(beta, false)));
        assertFalse(new LookupCursor(alpha.id()).includes(beta, false), "a bare id excludes all its ties");
        assertTrue(new LookupCursor(alpha.id() - 1).includes(beta, false));

        LookupOutcome.Page exact = assertInstanceOf(LookupOutcome.Page.class, LookupMerge.page(List.of(
                new ShardResult.Read<>("home", List.of(event(4, 1), event(5, 1)))), 2, true));
        assertEquals(2, exact.events().size());
        assertFalse(exact.hasMore(), "the extra row decides whether more follow");
    }

    @Test
    public void aFailedShardIsAWarningNextToTheOthers() {
        List<ShardResult<List<StoredEvent>>> results = List.of(
                new ShardResult.Read<>("home", List.of(event(5, 1))),
                new ShardResult.Unreadable<>("east", "connection refused"));

        LookupOutcome.Page page = assertInstanceOf(LookupOutcome.Page.class, LookupMerge.page(results, 8, true));

        assertEquals(1, page.events().size());
        assertEquals(List.of(new LookupWarning("east", "connection refused")), page.warnings());
    }

    @Test
    public void everyShardFailingFailsTheLookup() {
        LookupOutcome.Failed single = assertInstanceOf(LookupOutcome.Failed.class, LookupMerge.page(List.of(
                new ShardResult.Unreadable<>("home", "disk full")), 8, true));
        assertEquals("disk full", single.reason());

        LookupOutcome.Failed several = assertInstanceOf(LookupOutcome.Failed.class, LookupMerge.count(List.of(
                new ShardResult.Unreadable<>("home", "a"), new ShardResult.Unreadable<>("east", "b"))));
        assertEquals("home: a; east: b", several.reason());

        LookupOutcome.Page none = assertInstanceOf(LookupOutcome.Page.class, LookupMerge.page(List.of(), 8, true));
        assertTrue(none.events().isEmpty(), "no targets is an empty result, not a failure");
        assertEquals(0, none.nextCursor());
        assertEquals(new LookupOutcome.Count(0, true, List.of()), LookupMerge.count(List.of()));
    }

    @Test
    public void countsAddUpAndKeepWarnings() {
        LookupOutcome.Count count = assertInstanceOf(LookupOutcome.Count.class, LookupMerge.count(List.of(
                new ShardResult.Read<>("home", EventCount.of(12)), new ShardResult.Read<>("east", EventCount.of(30)),
                new ShardResult.Unreadable<>("west", "timeout"))));

        assertEquals(42, count.total());
        assertTrue(count.exact());
        assertEquals(List.of(new LookupWarning("west", "timeout")), count.warnings());

        LookupOutcome.Count bound = assertInstanceOf(LookupOutcome.Count.class, LookupMerge.count(List.of(
                new ShardResult.Read<>("home", EventCount.of(12)), new ShardResult.Read<>("east",
                        EventCount.atLeast(30)))));

        assertEquals(new LookupOutcome.Count(42, false, List.of()), bound, "exact only when every shard's count is");
    }

    /** An event {@code age} seconds old, recorded by {@code node}. */
    private static StoredEvent event(long age, int node) {
        return new StoredEvent(EventIds.compose(NOW - age * 1000, node, 0), "server", "world",
                BlockPositions.pack(0, 64, 0), Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:stone",
                "minecraft:air", 0, false, null);
    }

    private static StoredEvent recorded(StoredEvent event, String server) {
        return new StoredEvent(event.id(), server, event.world(), event.position(), event.actor(), event.action(),
                event.subject(), event.secondary(), event.amount(), event.rolledBack(), event.data());
    }

    private static long age(StoredEvent event) {
        return (NOW - event.epochMillis()) / 1000;
    }
}
