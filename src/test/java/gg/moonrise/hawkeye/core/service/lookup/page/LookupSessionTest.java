package gg.moonrise.hawkeye.core.service.lookup.page;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.lookup.LookupCursor;
import gg.moonrise.hawkeye.core.service.lookup.LookupTotal;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

public class LookupSessionTest {

    private static final LookupQuery QUERY = LookupQuery.at(new Area.Everywhere());

    @Test
    public void pagesComeFromAnExactTotalButNeverFallBelowThePagesSeen() {
        List<LookupCursor> start = List.of(new LookupCursor(0));
        assertEquals(OptionalInt.of(3), new LookupSession(QUERY, 8, exact(20), start).pages());
        assertEquals(OptionalInt.of(1), new LookupSession(QUERY, 8, exact(0), start).pages());
        assertEquals(OptionalInt.of(2), new LookupSession(QUERY, 8, exact(16), start).pages());
        assertTrue(new LookupSession(QUERY, 8, new LookupTotal.Unknown(), start).pages().isEmpty());
        assertTrue(new LookupSession(QUERY, 8, new LookupTotal.AtLeast(160), start).pages().isEmpty(),
                "a lower bound is no page count");
        assertEquals(OptionalInt.of(3), new LookupSession(QUERY, 8, exact(5),
                List.of(new LookupCursor(0), new LookupCursor(10), new LookupCursor(20))).pages(),
                "never below the pages seen");

        LookupSession bounded = new LookupSession(QUERY, 8, new LookupTotal.AtLeast(16), start);
        assertSame(bounded, bounded.withTotal(new LookupTotal.AtLeast(16)));
        assertEquals(OptionalInt.of(4), bounded.withTotal(exact(30)).pages());

        PageView last = new PageView(QUERY, 4, 8, exact(20), List.of(), true, List.of());
        assertEquals(OptionalInt.of(5), last.pages(), "a view counts its own page and the next");
        assertTrue(new PageView(QUERY, 1, 8, new LookupTotal.Unknown(), List.of(), false, List.of()).pages()
                .isEmpty());
        PageView atLeast = new PageView(QUERY, 1, 8, new LookupTotal.AtLeast(160), List.of(), true, List.of());
        assertTrue(atLeast.pages().isEmpty());
        assertEquals(20, atLeast.pagesFor(160));
    }

    @Test
    public void onlyTheNextUnknownPageStartIsRecorded() {
        LookupSession session = new LookupSession(QUERY, 8, exact(30), List.of(new LookupCursor(100)));

        LookupSession next = session.withStarts(2, List.of(new LookupCursor(90)));
        assertEquals(List.of(new LookupCursor(100), new LookupCursor(90)), next.starts());
        assertEquals(90L, next.start(2).id());
        assertEquals(2, next.knownPages());

        assertSame(next, next.withStarts(2, List.of(new LookupCursor(85))));
        assertSame(next, next.withStarts(5, List.of(new LookupCursor(40))));

        // Two walks at once: what the slower one found again stays as it is, and what it found first is added.
        assertEquals(Stream.of(100L, 90L, 80L, 70L).map(LookupCursor::new).toList(), next.withStarts(2,
                Stream.of(85L, 80L, 70L).map(LookupCursor::new).toList()).starts());
        assertSame(next, next.withStarts(3, List.of()));
    }

    private static LookupTotal exact(long events) {
        return new LookupTotal.Exact(events);
    }
}
