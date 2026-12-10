package gg.moonrise.hawkeye.listener.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.event.player.PlayerKickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class SessionListenerTest {

    private ServerMock server;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        TestPlugins.load();
        server.addSimpleWorld("world");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aJoinAndAQuitAreRecordedAndAKickedPlayersQuitCarriesTheReasonOnOneLine() {
        PlayerMock alex = server.addPlayer("Alex");
        alex.disconnect();
        List<StoredEvent> alexs = Recorded.events(Action.JOIN, Action.QUIT);
        assertEquals(List.of(Action.JOIN, Action.QUIT), alexs.stream().map(StoredEvent::action).toList());
        assertEquals("Alex", alexs.getFirst().actor().name());
        assertTrue(alexs.get(1).payload().isEmpty());

        PlayerMock steve = server.addPlayer("Steve");
        // Paper fires the kick, then the quit; MockBukkit's PlayerMock#kick fires no quit, so both are sent here.
        server.getPluginManager().callEvent(new PlayerKickEvent(steve, Component.text("Flying is not enabled",
                NamedTextColor.RED).append(Component.newline()).append(Component.text("on this server")),
                Component.text("Steve left"), PlayerKickEvent.Cause.FLYING_PLAYER));
        assertEquals(1, TestPlugins.bean(SessionListener.class).pendingKicks());
        steve.disconnect();
        StoredEvent kicked = quitOf("Steve");
        assertEquals(new Payload.Text("kicked: Flying is not enabled on this server"), kicked.payload().orElseThrow());
        assertEquals(0, TestPlugins.bean(SessionListener.class).pendingKicks());

        PlayerMock carl = server.addPlayer("Carl");
        PlayerKickEvent kick = new PlayerKickEvent(carl, Component.text("AFK"), Component.text("Carl left"),
                PlayerKickEvent.Cause.IDLING);
        kick.setCancelled(true);
        server.getPluginManager().callEvent(kick);
        carl.disconnect();
        assertTrue(quitOf("Carl").payload().isEmpty(), "a cancelled kick leaves the next quit plain");
    }

    private StoredEvent quitOf(String name) {
        List<StoredEvent> quits = Recorded.events(Action.QUIT).stream()
                .filter(event -> event.actor().name().equals(name)).toList();
        assertEquals(1, quits.size(), quits.toString());
        return quits.getFirst();
    }
}
