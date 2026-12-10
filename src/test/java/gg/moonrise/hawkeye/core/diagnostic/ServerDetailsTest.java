package gg.moonrise.hawkeye.core.diagnostic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** The plugin list of a report header; the fixed facts are checked end to end in {@code HawkeyePluginErrorLogTest}. */
public class ServerDetailsTest {

    private ServerMock server;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void thePluginListIsReadEachTimeAndSortedByName() {
        Plugin hawkeye = MockBukkit.createMockPlugin("Hawkeye");
        Plugin other = MockBukkit.createMockPlugin("anotherPlugin");
        ServerDetails details = new ServerDetails(hawkeye);
        assertTrue(details.snapshot().plugins().contains(new ServerSnapshot.PluginLine("anotherPlugin",
                other.getPluginMeta().getVersion(), true)));

        server.getPluginManager().disablePlugin(other);

        List<ServerSnapshot.PluginLine> plugins = details.snapshot().plugins();
        assertEquals(List.of(new ServerSnapshot.PluginLine("anotherPlugin", other.getPluginMeta().getVersion(), false),
                new ServerSnapshot.PluginLine("Hawkeye", hawkeye.getPluginMeta().getVersion(), true)), plugins,
                "read again and sorted ignoring case");
    }
}
