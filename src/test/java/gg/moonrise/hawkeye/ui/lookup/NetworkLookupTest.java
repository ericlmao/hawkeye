package gg.moonrise.hawkeye.ui.lookup;

import static gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectFixture.at;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.command.RollbackTestSupport;
import gg.moonrise.hawkeye.command.query.QueryInput;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectFixture;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.service.importer.ImportListener;
import gg.moonrise.hawkeye.core.service.importer.ImportOutcome;
import gg.moonrise.hawkeye.core.service.importer.ImportScenario;
import gg.moonrise.hawkeye.core.service.importer.ImportService;
import gg.moonrise.hawkeye.core.service.lookup.LookupFixtures;
import gg.moonrise.hawkeye.core.service.lookup.LookupOutcome;
import gg.moonrise.hawkeye.core.service.lookup.LookupService;
import gg.moonrise.hawkeye.core.service.query.BuildResult;
import gg.moonrise.hawkeye.core.service.query.ZoneQueries;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.bukkit.Material;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class NetworkLookupTest {

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void migratedCoordinatesResolveTheirOwnerWithoutUsingTheImportNode(@TempDir @NotNull Path folder)
            throws Exception {
        ServerMock server = MockBukkit.mock();
        TestHawkeyePlugin plugin = LookupFixtures.loadWith(server, """
                server: {name: zone1, world-scope: survival}
                lookup:
                  teleport-command: 'tppos {server} {x} {y} {z} {world}'
                network:
                  zones:
                    - {scope: survival, server: zone1, world: world, max-x: 6}
                    - {scope: survival, server: zone2, world: world, min-x: 7}
                """);
        Shard home = TestPlugins.awaitStorage().home();
        home.database().read(c -> new ServerRepository().register(c, home.database().sql(), "zone2", "survival", 1));
        World world = server.addSimpleWorld("world");
        PlayerMock staff = server.addPlayer("Staff");
        staff.setOp(true);
        TestPlugins.drain(staff);
        Path file = folder.resolve("source.db");
        try (CoreProtectFixture source = CoreProtectFixture.sqlite(file, CoreProtectFixture.Layout.CURRENT)) {
            source.version(ImportScenario.T, "25.0");
            int user = source.user("Alex", ImportScenario.ALEX.toString());
            int main = source.world("world");
            int stone = source.material("minecraft:stone");
            source.block(ImportScenario.T + 1, user, at(main, 6, 64, 6), stone, 0, null, 0, 0);
            source.block(ImportScenario.T + 2, user, at(main, 7, 64, 7), stone, 0, null, 0, 0);
            source.item(ImportScenario.T + 3, user, at(main, 7, 64, 7), stone, 1, null, 2);
            source.block(ImportScenario.T + 4, user, at(source.world("world_nether"), 7, 64, 7), stone, 0, null, 0, 0);
        }
        ImportService imports = TestPlugins.bean(ImportService.class);
        assertInstanceOf(ImportOutcome.Finished.class, imports.start(file.toString(), ImportListener.NONE)
                .get(20, TimeUnit.SECONDS));
        LookupReplies replies = TestPlugins.bean(LookupReplies.class);
        EventLines lines = replies.lines(staff).events();
        LookupService lookups = TestPlugins.bean(LookupService.class);
        LookupQuery query = assertInstanceOf(BuildResult.Built.class, TestPlugins.bean(QueryInput.class)
                .build(staff, "u:alex s:zone2", 0, 250)).query();
        assertEquals(2, assertInstanceOf(LookupOutcome.Count.class,
                lookups.count(query).get(20, TimeUnit.SECONDS)).total());
        LookupQuery filtered = assertInstanceOf(BuildResult.Built.class, TestPlugins.bean(QueryInput.class)
                .build(staff, "s:zone2 ct:chest #oldest", 0, 250)).query();
        List<LookupQuery> owned = ZoneQueries.owned(TestPlugins.bean(HawkeyeConfigProvider.class).get().network(),
                "survival", "zone2", filtered);
        assertEquals(List.of(filtered.withArea(new Area.Box("world", 7, BlockPositions.MIN_Y,
                BlockPositions.MIN_HORIZONTAL, BlockPositions.MAX_HORIZONTAL, BlockPositions.MAX_Y,
                BlockPositions.MAX_HORIZONTAL))), owned, "a zone narrows the area and keeps every filter");
        Area.Block here = new Area.Block("world", 6, 64, 6);
        Area.Block there = new Area.Block("world", 7, 64, 6);
        assertEquals(List.of(filtered.withArea(there)), ZoneQueries.owned(TestPlugins.bean(HawkeyeConfigProvider.class)
                .get().network(), "survival", "zone2", filtered.withArea(new Area.DoubleChest(there, here))),
                "of a double chest across the border only the half in the zone");
        List<StoredEvent> remote = assertInstanceOf(LookupOutcome.Page.class,
                lookups.page(query, 0, 10).get(20, TimeUnit.SECONDS)).events();
        assertEquals(List.of(7, 7), remote.stream().map(StoredEvent::x).toList());
        StoredEvent item = remote.getFirst();
        assertEquals("(7/64/7/world@zone2)", EventLinesTest.plain(lines.location(item)));
        assertEquals(List.of("/tppos zone2 7.5 64 7.5 world"), EventLinesTest.commands(lines.location(item)));
        assertEquals(List.of("/hawkeye give " + item.id() + " zone1-coreprotect"),
                EventLinesTest.commands(lines.action(item)));

        List<StoredEvent> history = ImportScenario.of("zone1-coreprotect");
        assertEquals(List.of("/tppos zone1 6.5 64 6.5 world"),
                EventLinesTest.commands(lines.location(history.getFirst())));
        assertTrue(EventLinesTest.commands(lines.location(history.getLast())).isEmpty(), "no owner for the Nether");
        TestPlugins.writeConfig(plugin, "lookup:\n  teleport-command: 'tppos {x} {y} {z} {world}'\n");
        TestPlugins.reload();
        assertEquals(List.of("/tppos 7.5 64 7.5 world_nether"),
                EventLinesTest.commands(replies.lines(staff).events().location(history.getLast())));

        RollbackTestSupport.commands().run(staff, "hawkeye rollback u:alex t:3650d r:all");
        RollbackTestSupport.tickUntilReply(server, staff, "Finished the rollback");
        assertEquals(Material.STONE, world.getBlockAt(6, 64, 6).getType());
        assertEquals(Material.AIR, world.getBlockAt(7, 64, 7).getType());
        assertEquals(List.of(6), ImportScenario.of("zone1-coreprotect").stream().filter(StoredEvent::rolledBack)
                .map(StoredEvent::x).toList(), "neither the other zone nor an unassigned world is flagged");
    }
}
