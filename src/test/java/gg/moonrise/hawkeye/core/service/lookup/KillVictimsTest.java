package gg.moonrise.hawkeye.core.service.lookup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.lookup.page.LookupPager;
import gg.moonrise.hawkeye.core.service.lookup.page.PageResult;
import gg.moonrise.hawkeye.core.service.lookup.page.PageView;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** Naming the victims of player kills logged without one, from the death snapshots next to them. */
public class KillVictimsTest {

    private static final Actor ALEX = Actor.player(new UUID(0, 0xA1E5), "Alex");
    private static final Actor STEVE = Actor.player(new UUID(0, 0x5737E), "Steve");
    private static final Actor LAVA = Actor.source("lava");
    private static final LookupQuery KILLS = LookupQuery.at(new Area.Everywhere()).withActions(
            Set.of(Action.ENTITY_KILL));
    private static final long T = 1_767_225_600_000L;

    private ServerMock server;
    private World world;
    private EventRecorder recorder;
    private CommandSender console;

    /** Loads the plugin; the matching test needs none of it. */
    private void boot() {
        server = MockBukkit.mock();
        TestPlugins.load();
        TestPlugins.awaitStorage();
        world = server.addSimpleWorld("world");
        recorder = TestPlugins.bean(EventRecorder.class);
        console = server.getConsoleSender();
    }

    @AfterEach
    public void tearDown() {
        if (MockBukkit.isMocked()) {
            MockBukkit.unmock();
        }
    }

    @Test
    public void oldPlayerKillsAreNamedFromTheirDeathSnapshotOnTheirBlockOnceEach() throws Exception {
        boot();
        death(ALEX, 10, 64, 10);
        oldKill(LAVA, 10, 64, 10);
        // Two players dying on one block are named once each.
        death(ALEX, 0, 64, 0);
        oldKill(LAVA, 0, 64, 0);
        death(STEVE, 0, 64, 0);
        oldKill(LAVA, 0, 64, 0);
        // A death elsewhere names nothing.
        death(ALEX, 20, 64, 20);
        oldKill(LAVA, 21, 64, 20);
        // A kill that kept its victim is left alone.
        death(ALEX, 30, 64, 30);
        Payload.EntityInfo kept = new Payload.EntityInfo(STEVE.uuid().orElseThrow(), "Steve", 20);
        recorder.record(Action.ENTITY_KILL, LAVA, world, 30, 64, 30, KillVictims.PLAYER, null, 0, kept);

        List<StoredEvent> kills = open().events();
        assertEquals(5, kills.size());
        StoredEvent named = only(kills, 10);
        assertEquals(new Payload.EntityInfo(ALEX.uuid().orElseThrow(), "Alex", 0), named.payload().orElseThrow());
        assertEquals("#lava", named.actor().name());
        assertEquals(Set.of("Alex", "Steve"), kills.stream().filter(kill -> kill.x() == 0)
                .map(KillVictimsTest::victim).collect(Collectors.toSet()));
        assertNull(only(kills, 21).data());
        assertEquals(kept, only(kills, 30).payload().orElseThrow());
    }

    @Test
    public void matchingTakesTheNearestDeathOnTheSameServerWithinASecond() {
        StoredEvent kill = event(1, T, "survival", Action.ENTITY_KILL, LAVA);
        StoredEvent far = event(2, T + 1_500, "survival", Action.SNAPSHOT_DEATH, STEVE);
        StoredEvent elsewhere = event(3, T, "creative", Action.SNAPSHOT_DEATH, STEVE);
        StoredEvent near = event(4, T + 200, "survival", Action.SNAPSHOT_DEATH, ALEX);
        StoredEvent nearer = event(5, T - 50, "survival", Action.SNAPSHOT_DEATH, STEVE);
        StoredEvent other = event(6, T, "survival", Action.BLOCK_BREAK, LAVA);

        assertEquals(List.of("Steve"), KillVictims.match(List.of(kill, other),
                Map.of(kill.id(), List.of(far, elsewhere, near, nearer))).stream()
                .filter(event -> event.action() == Action.ENTITY_KILL).map(KillVictimsTest::victim).toList());
        assertEquals("Alex", victim(KillVictims.match(List.of(kill), Map.of(kill.id(), List.of(far, near)))
                .getFirst()));
        assertNull(KillVictims.match(List.of(kill), Map.of(kill.id(), List.of(far, elsewhere))).getFirst().data());

        StoredEvent collision = event(1, T, "creative", Action.ENTITY_KILL, LAVA);
        StoredEvent sameId = event(4, T + 200, "creative", Action.SNAPSHOT_DEATH, STEVE);
        assertEquals(List.of("Alex", "Steve"), KillVictims.match(List.of(kill, collision),
                Map.of(kill.id(), List.of(near, sameId))).stream().map(KillVictimsTest::victim).toList());
    }

    private void death(Actor player, int x, int y, int z) {
        recorder.record(Action.SNAPSHOT_DEATH, player, world, x, y, z, "", null, 0,
                new Payload.Snapshot(player.name() + " tried to swim in lava", List.of()));
    }

    /** A player kill as Hawkeye logged it before kills kept their victim. */
    private void oldKill(Actor killer, int x, int y, int z) {
        recorder.record(Action.ENTITY_KILL, killer, world, x, y, z, KillVictims.PLAYER, null, 0, null);
    }

    private PageView open() throws Exception {
        PageResult result = TestPlugins.bean(LookupPager.class).open(console, KILLS, 8).get(20, TimeUnit.SECONDS);
        return assertInstanceOf(PageResult.Shown.class, result).view();
    }

    private static StoredEvent only(List<StoredEvent> kills, int x) {
        List<StoredEvent> at = kills.stream().filter(kill -> kill.x() == x).toList();
        assertEquals(1, at.size(), "kills at x " + x);
        return at.getFirst();
    }

    private static String victim(StoredEvent kill) {
        return ((Payload.EntityInfo) kill.payload().orElseThrow()).name();
    }

    private static StoredEvent event(int sequence, long millis, String server, Action action, Actor actor) {
        byte[] data = action == Action.SNAPSHOT_DEATH ? PayloadCodec.encode(new Payload.Snapshot("", List.of()))
                : null;
        return new StoredEvent(EventIds.compose(millis, 1, sequence), server, "world", BlockPositions.pack(0, 64, 0),
                actor, action, action == Action.ENTITY_KILL ? KillVictims.PLAYER : "", null, 0, false, data);
    }
}
