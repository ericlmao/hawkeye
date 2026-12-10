package gg.moonrise.hawkeye.core.service.lookup.page;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.lookup.LookupTotal;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

public class LookupSessionTest {

    private static final LookupQuery QUERY = LookupQuery.at(new Area.Everywhere());

    @Test
    public void pagesComeFromAnExactTotalButNeverFallBelowThePagesSeen() {
        assertEquals(OptionalInt.of(3), new LookupSession(QUERY, 8, exact(20), List.of(0L)).pages());
        assertEquals(OptionalInt.of(1), new LookupSession(QUERY, 8, exact(0), List.of(0L)).pages());
        assertEquals(OptionalInt.of(2), new LookupSession(QUERY, 8, exact(16), List.of(0L)).pages());
        assertTrue(new LookupSession(QUERY, 8, new LookupTotal.Unknown(), List.of(0L)).pages().isEmpty());
        assertTrue(new LookupSession(QUERY, 8, new LookupTotal.AtLeast(160), List.of(0L)).pages().isEmpty(),
                "a lower bound is no page count");
        assertEquals(OptionalInt.of(3), new LookupSession(QUERY, 8, exact(5), List.of(0L, 10L, 20L)).pages(),
                "never below the pages seen");

        LookupSession bounded = new LookupSession(QUERY, 8, new LookupTotal.AtLeast(16), List.of(0L));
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
        LookupSession session = new LookupSession(QUERY, 8, exact(30), List.of(100L));

        LookupSession next = session.withStart(2, 90L);
        assertEquals(List.of(100L, 90L), next.starts());
        assertEquals(90L, next.start(2));
        assertEquals(2, next.knownPages());

        assertSame(next, next.withStart(2, 85L));
        assertSame(next, next.withStart(5, 40L));
    }

    private static LookupTotal exact(long events) {
        return new LookupTotal.Exact(events);
    }
}
