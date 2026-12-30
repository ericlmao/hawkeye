package gg.moonrise.hawkeye.core.service.rollback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import gg.moonrise.hawkeye.config.file.HawkeyeConfig;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRow;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.service.lookup.LookupFixtures;
import gg.moonrise.hawkeye.core.service.query.ZoneQueries;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlanner;
import gg.moonrise.hawkeye.core.sql.Sql;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.index.PlaceIndex;
import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** What a rollback reads while the database changes under it. */
public class RollbackReaderTest {

    private static final long START = EventIds.EPOCH_MILLIS + 86_400_000L * 400;

    private ServerMock server;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    /** Another server's spool or an import stores events between the count and the read. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void theLimitHoldsForTheEventsThatAreReadNotOnlyForThoseThatWereCounted(boolean zoned) throws Exception {
        // Zones are only read when the server starts.
        LookupFixtures.loadWith(server, "rollback:\n  max-events: 1\n" + (zoned ? """
                network:
                  zones:
                    - {scope: server, server: server, world: world, max-x: 4}
                    - {scope: server, server: server, world: world, min-x: 5}
                """ : ""));
        StorageState.Ready ready = TestPlugins.awaitStorage();
        EventStore store = TestPlugins.bean(EventStore.class);
        String scope = TestPlugins.bean(StorageManager.class).worldScope();
        LookupQuery everywhere = LookupQuery.at(new Area.Everywhere());
        HawkeyeConfig config = TestPlugins.bean(HawkeyeConfigProvider.class).get();
        assertEquals(zoned ? 2 : 1, ZoneQueries.owned(config.network(), scope, config.server().name(), everywhere)
                .size(), "reads, each of which finds no more than the limit");
        store.write(ready.home(), ready.node(), scope, List.of(broken(0)));
        List<Long> started = new ArrayList<>();

        RollbackReader.Planning planning = TestPlugins.bean(RollbackReader.class).read(ready.home(), request(
                everywhere, new RollbackListener() {
                    @Override
                    public void started(@NotNull RollbackMode mode, long events) {
                        started.add(events);
                        try {
                            store.write(ready.home(), ready.node(), scope, List.of(broken(9)));
                        } catch (SQLException e) {
                            throw new IllegalStateException(e);
                        }
                    }
                }));

        assertEquals(List.of(1L), started);
        assertEquals(new RollbackReader.Planning.Refused(new RollbackOutcome.TooLarge(2, 1)), planning);
    }

    /** A purge by age cuts the segment it ends in. A count that met it said that there is nothing to roll back. */
    @Test
    public void whatAPurgeKeepsIsRolledBackAlthoughTheCountMissedIt() throws Exception {
        TestPlugins.load();
        StorageState.Ready ready = TestPlugins.awaitStorage();
        AtomicBoolean cut = new AtomicBoolean();
        EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create(new SegmentRepository() {
                    @Override
                    public List<SegmentRow> rows(Connection connection, Sql sql, List<Long> ids) throws SQLException {
                        if (cut.compareAndSet(false, true)) {
                            Archives.create().purge(ready.home(), EventIds.floor(START + 5), List.of(), 8);
                        }
                        return super.rows(connection, sql, ids);
                    }
                }, PlaceIndex.BUSY_SEGMENTS));
        StorageManager storage = TestPlugins.bean(StorageManager.class);
        store.writeArchived(ready.home(), ready.node(), storage.worldScope(), Stream.of(0, 1, 2).map(
                RollbackReaderTest::broken).toList(), Archive.CALLING_THREAD);
        List<Long> started = new ArrayList<>();

        RollbackReader.Planning planning = new RollbackReader(storage, store, TestPlugins.bean(
                HawkeyeConfigProvider.class), TestPlugins.bean(RollbackPlanner.class)).read(ready.home(), request(
                        LookupQuery.at(new Area.Box("world", 0, 0, 0, 15, 100, 15)), new RollbackListener() {
                            @Override
                            public void started(@NotNull RollbackMode mode, long events) {
                                started.add(events);
                            }
                        }));

        assertInstanceOf(RollbackReader.Planning.Planned.class, planning);
        assertEquals(List.of(2L), started);
    }

    private @NotNull RollbackRequest request(@NotNull LookupQuery query, @NotNull RollbackListener listener) {
        return new RollbackRequest(RollbackMode.ROLLBACK, query, RollbackIssuer.of(server.getConsoleSender()),
                false, listener);
    }

    private static @NotNull PendingEvent broken(int x) {
        return new PendingEvent(EventIds.stamp(START + x * 10L, 0), "world", BlockPositions.pack(x, 64, 2),
                Actor.source("tnt"), Action.BLOCK_BREAK, "minecraft:stone", "minecraft:air", 0, null);
    }
}
