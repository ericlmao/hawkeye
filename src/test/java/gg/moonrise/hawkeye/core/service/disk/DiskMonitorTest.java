package gg.moonrise.hawkeye.core.service.disk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.core.diagnostic.webhook.DiskWebhook;
import gg.moonrise.hawkeye.core.storage.disk.DiskHistoryFile;
import gg.moonrise.hawkeye.core.storage.disk.DiskProbe;
import gg.moonrise.hawkeye.entity.disk.DiskReading;
import gg.moonrise.hawkeye.entity.disk.DiskSample;
import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import gg.moonrise.hawkeye.support.TestCommandManager;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.ui.lookup.AwaitReplies;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.event.player.PlayerJoinEvent;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class DiskMonitorTest {

    private static final long GB = 1L << 30;
    private static final String FULL = "Hawkeye » The database's disk is 91.0% full: 9.0 GB of 100.0 GB free, "
            + "trend not known yet";

    private final List<String> posted = new CopyOnWriteArrayList<>();
    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private DiskMonitor monitor;
    private HttpServer discord;

    @BeforeEach
    public void setUp() throws Exception {
        discord = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        discord.createContext("/hook", exchange -> {
            posted.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        discord.start();
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        monitor = TestPlugins.bean(DiskMonitor.class);
        TestPlugins.writeConfig(plugin, "disk-monitor:\n  webhook-url: http://127.0.0.1:"
                + discord.getAddress().getPort() + "/hook\n");
        TestPlugins.reload();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
        discord.stop(0);
    }

    @Test
    public void aFullDiskIsToldToStaffOnlineAndJoiningToTheWebhookAndInTheStatus() {
        PlayerMock staff = player("Staff", true);
        PlayerMock builder = player("Builder", false);
        assertFalse(status(server.getConsoleSender()).stream().anyMatch(line -> line.startsWith("Database disk")),
                "nothing before the first look");

        monitor.take(full());
        assertEquals(List.of(FULL), AwaitReplies.until(server, staff, lines -> !lines.isEmpty()));
        assertEquals(List.of(), AwaitReplies.quiet(server, builder), "without hawkeye.disk");
        monitor.take(full());
        assertEquals(List.of(), AwaitReplies.quiet(server, staff), "told once");

        server.getPluginManager().callEvent(new PlayerJoinEvent(staff, Component.empty()));
        server.getPluginManager().callEvent(new PlayerJoinEvent(builder, Component.empty()));
        assertEquals(List.of(FULL), AwaitReplies.until(server, staff, lines -> lines.contains(FULL)).stream()
                .filter(FULL::equals).toList());
        assertFalse(AwaitReplies.quiet(server, builder).contains(FULL));

        assertTrue(status(server.getConsoleSender()).contains("Database disk (/data): 91.0% used, 9.0 GB of 100.0 GB "
                + "free, trend not known yet"));
        monitor.take(new DiskReading.Unavailable("no plugin"));
        assertTrue(status(server.getConsoleSender()).contains("Database disk: not known (no plugin)"));

        // Waits for what is queued.
        TestPlugins.bean(DiskWebhook.class).close();
        assertEquals(1, posted.size(), posted.toString());
        assertTrue(posted.getFirst().contains("\"title\":\"The database's disk is 91.0% full\""), posted.getFirst());
        assertTrue(posted.getFirst().contains("SQLITE (/data)"), posted.getFirst());
    }

    @Test
    public void aSqliteFileIsMeasuredWhereItWillBeAndTheHistoryOfADiskOutlivesARestart() throws Exception {
        DiskSpace here = assertInstanceOf(DiskReading.Measured.class, TestPlugins.bean(DiskProbe.class).read(
                TestPlugins.awaitStorage().home().database(),
                new StorageSettings().withSqliteFile("not-there-yet.db"), plugin.getDataPath())).space();
        assertEquals(Files.getFileStore(plugin.getDataPath()).getTotalSpace(), here.totalBytes());
        assertTrue(here.freeBytes() > 0 && here.percentUsed() > 0, here.toString());

        monitor.take(full());
        monitor.onDisable();
        String written = Files.readString(plugin.getDataPath().resolve(DiskHistoryFile.FILE));
        String key = written.lines().filter(line -> line.startsWith("disk ")).findFirst().orElseThrow().substring(5);
        DiskHistoryFile file = TestPlugins.bean(DiskHistoryFile.class);
        List<DiskSample> samples = file.read(key);
        assertEquals(List.of(9 * GB), samples.stream().map(DiskSample::freeBytes).toList());
        assertEquals(List.of(), file.read(key + "0"), "another disk's history");
    }

    private @NotNull List<String> status(@NotNull CommandSender console) {
        TestCommandManager commands = TestPlugins.commands();
        TestPlugins.drain(console);
        commands.run(console, "hawkeye status");
        return AwaitReplies.until(server, console,
                lines -> lines.stream().anyMatch(line -> line.contains("Archiving:")));
    }

    private @NotNull PlayerMock player(@NotNull String name, boolean told) {
        PlayerMock player = server.addPlayer(name);
        player.addAttachment(plugin, Permissions.DISK, told);
        TestPlugins.drain(player);
        return player;
    }

    private static @NotNull DiskReading full() {
        return new DiskReading.Measured(new DiskSpace("/data", 100 * GB, 91 * GB, 9 * GB));
    }
}
