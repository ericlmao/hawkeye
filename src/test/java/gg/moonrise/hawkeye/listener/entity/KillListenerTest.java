package gg.moonrise.hawkeye.listener.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.queue.event.EventQueue;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.CauseTracker;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.capture.ItemEncoder;
import gg.moonrise.hawkeye.core.service.capture.ItemTypes;
import gg.moonrise.hawkeye.core.service.capture.container.ContainerTypes;
import gg.moonrise.hawkeye.core.time.EventClock;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.serialize.EntityBytes;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class KillListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private PlayerMock player;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        world = server.addSimpleWorld("world");
        player = server.addPlayer("Alex");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    @SuppressWarnings("deprecation")
    public void aKillIsRecordedAtTheVictimByTheKillerWithThePlayersOrANamedMobsInfoUnlessSwitchedOff() {
        Zombie zombie = world.spawn(new Location(world, 5, 64, 5), Zombie.class);
        zombie.setKiller(player);
        server.getPluginManager().callEvent(new EntityDeathEvent(zombie, source(), new ArrayList<>()));
        StoredEvent killed = Recorded.onlyAt(5, Action.ENTITY_KILL);
        assertEquals("Alex", killed.actor().name());
        assertEquals("minecraft:zombie", killed.subject());
        assertTrue(killed.payload().isEmpty(), "an unnamed mob without a snapshot keeps nothing");

        player.setLocation(new Location(world, 30, 64, 0));
        server.getPluginManager().callEvent(new PlayerDeathEvent(player, source(), new ArrayList<>(), 0,
                Component.empty(), true));
        StoredEvent died = Recorded.onlyAt(30, Action.ENTITY_KILL);
        assertEquals("#fall", died.actor().name(), "a player death arrives through the same handler");
        assertEquals("minecraft:player", died.subject());
        assertEquals(new Payload.EntityInfo(player.getUniqueId(), "Alex", player.getMaxHealth()),
                died.payload().orElseThrow());

        Zombie bob = world.spawn(new Location(world, 15, 64, 5), Zombie.class);
        bob.customName(Component.text("Bob"));
        server.getPluginManager().callEvent(new EntityDeathEvent(bob, source(), new ArrayList<>()));
        // MockBukkit cannot serialize entities, so the kill has no snapshot and keeps the name instead.
        assertEquals(new Payload.EntityInfo(bob.getUniqueId(), "Bob", bob.getMaxHealth()),
                Recorded.onlyAt(15, Action.ENTITY_KILL).payload().orElseThrow());

        TestPlugins.writeConfig(plugin, "logging:\n  kills: false\n");
        TestPlugins.reload();
        Zombie unrecorded = world.spawn(new Location(world, 45, 64, 0), Zombie.class);
        server.getPluginManager().callEvent(new EntityDeathEvent(unrecorded, source(), new ArrayList<>()));
        assertTrue(Recorded.at(45, Action.ENTITY_KILL).isEmpty(), "kills off");
    }

    /** Serializing an entity is the most a capture costs, and a full queue is when the server can afford it least. */
    @Test
    public void anEntityIsNotSerializedForAnEventTheFullQueueDrops() {
        TestPlugins.writeConfig(plugin, "writer:\n  queue-capacity: 2000\n");
        TestPlugins.reload();
        HawkeyeConfigProvider config = TestPlugins.bean(HawkeyeConfigProvider.class);
        // A queue no writer empties.
        EventQueue queue = new EventQueue(config);
        List<Entity> serialized = new ArrayList<>();
        EventRecorder recorder = new EventRecorder(TestPlugins.bean(EventClock.class), queue, config,
                TestPlugins.bean(CauseTracker.class), new EntityBytes(entity -> {
                    serialized.add(entity);
                    throw new UnsupportedOperationException("not in MockBukkit");
                }), TestPlugins.bean(ItemTypes.class), TestPlugins.bean(ItemEncoder.class),
                TestPlugins.bean(ContainerTypes.class));
        Zombie zombie = world.spawn(new Location(world, 5, 64, 5), Zombie.class);
        for (int i = 2; i < config.get().writer().queueCapacity(); i++) {
            recorder.session(Action.JOIN, Actors.of(player), zombie.getLocation());
        }

        recorder.kill(Actors.of(player), zombie);
        recorder.entityRemove(Actors.of(player), zombie);
        assertEquals(List.of(zombie, zombie), serialized, "the last two places");
        assertEquals(0, queue.dropped());

        recorder.kill(Actors.of(player), zombie);
        recorder.entityRemove(Actors.of(player), zombie);
        assertEquals(List.of(zombie, zombie), serialized);
        assertEquals(2, queue.dropped());
        assertEquals(config.get().writer().queueCapacity(), queue.size());
    }

    private static DamageSource source() {
        return DamageSource.builder(DamageType.FALL).build();
    }
}
