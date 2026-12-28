package gg.moonrise.hawkeye.core.service.update;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.config.provider.ReloadResult;
import gg.moonrise.hawkeye.core.update.PluginJars;
import gg.moonrise.hawkeye.core.update.UpdateFeed;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** The updater against a local web server that publishes builds, and the update folder of a mocked server. */
public class AutoUpdaterTest {

    private static final String RUNNING = build("26.4.B10", 1_000, "1.21.1", 21);

    private final Map<String, byte[]> published = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final MovableClock clock = new MovableClock();
    private HttpServer web;
    private ServerMock server;
    private RunningPlugin plugin;
    private HawkeyeConfigProvider config;
    private AutoUpdater updater;
    private Path updateFolder;

    @BeforeEach
    public void setUp() throws IOException {
        web = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        web.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(path);
            byte[] body = published.get(path);
            exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
            if (body != null) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        web.start();
        URI root = URI.create("http://127.0.0.1:" + web.getAddress().getPort() + "/");
        server = MockBukkit.mock();
        plugin = MockBukkit.load(RunningPlugin.class);
        updateFolder = server.getUpdateFolderFile().toPath();
        config = new HawkeyeConfigProvider(plugin, name -> Optional.empty());
        config.load();
        updater = new AutoUpdater(plugin, config, new UpdateFeed(type ->
                root.resolve(type.name().toLowerCase(Locale.ROOT) + "/hawkeye-update.json")), new PluginJars(plugin),
                clock);
    }

    @AfterEach
    public void tearDown() {
        updater.onDisable();
        MockBukkit.unmock();
        web.stop(0);
    }

    @Test
    public void onlyANewerJarIsDownloadedAndItIsTheOnlyHawkeyeInTheUpdateFolder() throws Exception {
        publish("dev", "26.4.B11", 2_000);
        assertEquals(Optional.empty(), updater.tick(), "off by default");
        assertEquals(List.of(), requests);

        configure("auto-update: true\nauto-update-type: DeV\n");
        Files.createDirectories(updateFolder);
        Files.write(updateFolder.resolve("Other.jar"), jar("org/example/Other.class", null));
        Files.write(updateFolder.resolve("old-hawkeye.jar"), jar(mainClass(), null));

        publish("dev", "26.4.B9", 500);
        assertInstanceOf(UpdateResult.UpToDate.class, check(), "older");
        publish("dev", "26.4.B10", 1_000);
        assertInstanceOf(UpdateResult.UpToDate.class, check(), "the same");
        assertFalse(requests.stream().anyMatch(path -> path.endsWith(".jar")), requests.toString());
        assertEquals(List.of("Other.jar", "old-hawkeye.jar"), waiting());

        byte[] jar = publish("dev", "26.4.B11", 2_000);
        assertInstanceOf(UpdateResult.Downloaded.class, check());
        assertEquals(List.of("Hawkeye-26.4.B11.jar", "Other.jar"), waiting());
        assertArrayEquals(jar, Files.readAllBytes(updateFolder.resolve("Hawkeye-26.4.B11.jar")));
        assertFalse(Files.exists(plugin.getDataPath().resolve("update.part")));

        requests.clear();
        assertInstanceOf(UpdateResult.AlreadyWaiting.class, check());
        assertEquals(List.of("/dev/hawkeye-update.json"), requests, "the jar is not downloaded twice");

        publish("dev", "26.4.B12", 3_000);
        assertInstanceOf(UpdateResult.Downloaded.class, check());
        assertEquals(List.of("Hawkeye-26.4.B12.jar", "Other.jar"), waiting());

        publish("dev", "26.4.B11", 2_000);
        assertInstanceOf(UpdateResult.AlreadyWaiting.class, check(), "a newer jar waits already");
        assertEquals(List.of("Hawkeye-26.4.B12.jar", "Other.jar"), waiting());
    }

    @Test
    public void aJarThatIsNotTheOnePublishedOrWouldNotStartHereNeverReachesTheUpdateFolder() throws Exception {
        configure("auto-update: true\nauto-update-type: release\n");
        assertInstanceOf(UpdateResult.NothingPublished.class, check());

        publish("release", "27.1", 2_000);
        published.put("/release/Hawkeye-27.1.jar", jar("Changed.class", build("27.1", 2_000, "1.21.1", 21)));
        UpdateResult.Failed changed = assertInstanceOf(UpdateResult.Failed.class, check());
        assertTrue(changed.reason().contains("SHA-256"), changed.reason());
        publish("release", build("27.1", 2_000, "1.21.1", 21), build("27.1.1", 2_000, "1.21.1", 21));
        assertInstanceOf(UpdateResult.Failed.class, check(), "another build than described");
        published.remove("/release/Hawkeye-27.1.jar");
        assertInstanceOf(UpdateResult.Failed.class, check(), "no jar");
        published.put("/release/hawkeye-update.json", "<html>".getBytes(StandardCharsets.UTF_8));
        assertInstanceOf(UpdateResult.Failed.class, check(), "not a description");
        String path = "{\"version\":\"../Hawkeye\",\"committed\":2000,\"minecraft\":\"1.21.1\",\"java\":21}";
        publish("release", path, path);
        assertInstanceOf(UpdateResult.Failed.class, check(), "a version that leaves the folder");

        requests.clear();
        for (String needs : List.of(build("27.1", 2_000, "99.1", 21), build("27.1", 2_000, "1.21.1", 99))) {
            publish("release", needs, needs);
            assertInstanceOf(UpdateResult.Unsupported.class, check(), needs);
        }
        assertFalse(requests.stream().anyMatch(request -> request.endsWith(".jar")), requests.toString());

        publish("release", "27.1", 2_000);
        for (String none : List.of("", ".")) {
            server.setUpdateFolder(none);
            assertInstanceOf(UpdateResult.Failed.class, check(), "the plugins folder is no update folder");
            assertFalse(Files.exists(server.getPluginsFolder().toPath().resolve("Hawkeye-27.1.jar")));
        }
        server.setUpdateFolder("update");
        assertEquals(List.of(), waiting());
        assertFalse(Files.exists(plugin.getDataPath().resolve("update.part")));
    }

    @Test
    public void aDownloadedJarIsTakenBackWhenTheSettingsNoLongerAskForIt() throws Exception {
        publish("dev", "26.4.B11", 2_000);
        publish("release", "26.4", 500);
        String dev = "auto-update: true\nauto-update-type: dev\n";
        for (String changed : List.of("auto-update: false\n", "auto-update: true\nauto-update-type: release\n")) {
            configure(dev);
            assertInstanceOf(UpdateResult.Downloaded.class, check());
            assertEquals(List.of("Hawkeye-26.4.B11.jar"), waiting());
            configure(changed);
            updater.tick();
            assertEquals(List.of(), waiting(), changed);
        }

        Files.write(updateFolder.resolve("Hawkeye-by-hand.jar"),
                jar(mainClass(), build("26.4.B12", 3_000, "1.21.1", 21)));
        configure(dev);
        assertInstanceOf(UpdateResult.AlreadyWaiting.class, check());
        configure("auto-update: false\n");
        updater.tick();
        assertEquals(List.of("Hawkeye-by-hand.jar"), waiting(), "somebody else put it there");

        publish("dev", "26.4.B13", 4_000);
        configure(dev);
        assertInstanceOf(UpdateResult.Downloaded.class, check());
        configure("auto-update: false\n");
        updater.onDisable();
        assertEquals(List.of(), waiting(), "the server stops before the next look at the settings");
    }

    @Test
    public void aCheckIsDueEveryHalfHourAndAtOnceWhenTheSettingsChange() {
        configure("auto-update: true\n");
        assertTrue(updater.tick().isPresent(), "at startup");
        assertEquals(List.of("/release/hawkeye-update.json"), requests, "releases by default");
        clock.pass(AutoUpdater.INTERVAL.minusMinutes(1));
        assertEquals(Optional.empty(), updater.tick());
        clock.pass(Duration.ofMinutes(1));
        assertTrue(updater.tick().isPresent());

        configure("auto-update: true\nauto-update-type: dev\n");
        assertTrue(updater.tick().isPresent(), "another type");
        configure("auto-update: false\nauto-update-type: dev\n");
        assertEquals(Optional.empty(), updater.tick());
        configure("auto-update: true\nauto-update-type: dev\n");
        assertTrue(updater.tick().isPresent(), "turned on again");
    }

    /** The result of a check that is due. */
    private @NotNull UpdateResult check() {
        clock.pass(AutoUpdater.INTERVAL);
        return updater.tick().orElseThrow();
    }

    private void configure(@NotNull String yaml) {
        try {
            Files.writeString(plugin.getDataPath().resolve(HawkeyeConfigProvider.CONFIG_FILE), yaml);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        assertInstanceOf(ReloadResult.Reloaded.class, config.reloadConfig());
    }

    private byte @NotNull [] publish(@NotNull String type, @NotNull String version, long committed) throws Exception {
        String build = build(version, committed, "1.21.1", 21);
        return publish(type, build, build);
    }

    /** Publishes a jar holding one build under the description of another (usually the same); returns the jar. */
    private byte @NotNull [] publish(@NotNull String type, @NotNull String described, @NotNull String inside)
            throws IOException, GeneralSecurityException {
        byte[] jar = jar(mainClass(), inside);
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar));
        String manifest = described.substring(0, described.length() - 1) + ",\"sha256\":\"" + sha256 + "\"}";
        published.put("/" + type + "/hawkeye-update.json", manifest.getBytes(StandardCharsets.UTF_8));
        String version = described.split("\"")[3];
        published.put("/" + type + "/Hawkeye-" + version + ".jar", jar);
        return jar;
    }

    private @NotNull String mainClass() {
        return plugin.getPluginMeta().getMainClass().replace('.', '/') + ".class";
    }

    private @NotNull List<String> waiting() throws IOException {
        try (Stream<Path> files = Files.list(updateFolder)) {
            return List.copyOf(new TreeSet<>(files.map(file -> file.getFileName().toString()).toList()));
        }
    }

    private static byte @NotNull [] jar(@NotNull String mainClass, @Nullable String build) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(mainClass));
            if (build != null) {
                zip.putNextEntry(new ZipEntry("hawkeye-build.json"));
                zip.write(build.getBytes(StandardCharsets.UTF_8));
            }
        }
        return bytes.toByteArray();
    }

    private static @NotNull String build(@NotNull String version, long committed, @NotNull String minecraft,
            int java) {
        return "{\"version\":\"" + version + "\",\"committed\":" + committed + ",\"minecraft\":\"" + minecraft
                + "\",\"java\":" + java + "}";
    }

    /** A plugin whose jar says it is {@link #RUNNING}; not final, because MockBukkit extends it. */
    public static class RunningPlugin extends JavaPlugin {

        @Override
        public @Nullable InputStream getResource(@NotNull String name) {
            return name.equals("hawkeye-build.json")
                    ? new ByteArrayInputStream(RUNNING.getBytes(StandardCharsets.UTF_8)) : super.getResource(name);
        }
    }

    private static final class MovableClock extends Clock {

        private Instant now = Instant.EPOCH;

        private void pass(@NotNull Duration time) {
            now = now.plus(time);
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
