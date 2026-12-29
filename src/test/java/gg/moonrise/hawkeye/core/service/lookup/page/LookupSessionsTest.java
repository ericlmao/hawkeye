package gg.moonrise.hawkeye.core.service.lookup.page;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.service.lookup.LookupCursor;
import gg.moonrise.hawkeye.core.service.lookup.LookupTotal;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class LookupSessionsTest {

    private static final LookupSession SESSION = new LookupSession(LookupQuery.at(new Area.Everywhere()), 8,
            new LookupTotal.Exact(20),
            List.of(new LookupCursor(0)));

    private ServerMock server;
    private MutableClock clock;
    private LookupSessions sessions;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        // The default configuration (lookup.session-minutes: 30), without loading the whole plugin.
        HawkeyeConfigProvider config = new HawkeyeConfigProvider(MockBukkit.createMockPlugin("Hawkeye"),
                name -> Optional.empty());
        config.load();
        clock = new MutableClock(Instant.parse("2026-11-16T12:00:00Z"));
        sessions = new LookupSessions(config, clock);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void eachSenderHasTheirOwnSessionThatExpiresAfterTheConfiguredMinutesWithoutUse() {
        PlayerMock alex = server.addPlayer("Alex");
        PlayerMock sam = server.addPlayer("Sam");
        sessions.put(alex, SESSION);
        assertEquals(Optional.of(SESSION), sessions.get(alex));
        assertTrue(sessions.get(sam).isEmpty());
        assertTrue(sessions.get(server.getConsoleSender()).isEmpty());
        assertEquals(alex.getUniqueId().toString(), LookupSessions.key(alex));
        assertEquals("#console", LookupSessions.key(server.getConsoleSender()));

        clock.advance(Duration.ofMinutes(10));
        assertTrue(sessions.get(alex).isPresent());
        clock.advance(Duration.ofMinutes(10));
        assertTrue(sessions.get(alex).isPresent(), "using a session keeps it");
        clock.advance(Duration.ofMinutes(16));
        assertTrue(sessions.get(alex).isEmpty());
    }

    @Test
    public void anUpdateNeverReplacesANewerSession() {
        PlayerMock alex = server.addPlayer("Alex");
        sessions.put(alex, SESSION);
        LookupSession newer = new LookupSession(LookupQuery.at(new Area.World("world")), 8, new LookupTotal.Exact(3),
                List.of(new LookupCursor(0)));
        sessions.put(alex, newer);

        assertEquals(Optional.empty(), sessions.update(alex, SESSION.query(),
                session -> session.withStarts(2, List.of(new LookupCursor(40)))));
        assertEquals(Optional.empty(), sessions.update(alex, LookupQuery.at(new Area.World("world")),
                session -> session.withStarts(2, List.of(new LookupCursor(40)))), "an equal query of another lookup");
        assertEquals(Optional.of(newer), sessions.get(alex));
        LookupSession counted = newer.withTotal(new LookupTotal.Exact(30));
        sessions.put(alex, counted);
        assertEquals(2, sessions.update(alex, newer.query(), session -> session.withStarts(2,
                List.of(new LookupCursor(2))))
                .orElseThrow().knownPages());
        assertEquals(new LookupTotal.Exact(30), sessions.get(alex).orElseThrow().total(),
                "an update applies to the latest state of the same lookup");
    }

    /** A clock tests move by hand. */
    private static final class MutableClock extends Clock {

        private Instant now;

        private MutableClock(@NotNull Instant now) {
            this.now = now;
        }

        private void advance(@NotNull Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
