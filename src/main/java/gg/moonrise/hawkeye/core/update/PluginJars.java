package gg.moonrise.hawkeye.core.update;

import gg.moonrise.hawkeye.entity.update.BuildInfo;
import gg.moonrise.hawkeye.entity.update.PublishedBuild;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import lombok.RequiredArgsConstructor;
import org.bukkit.Server;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

/**
 * Hawkeye's jars on this server: the running one, and those in the server's update folder ({@code plugins/update}).
 * At its next start Paper goes through that folder in no particular order, installs the first file whose plugin has
 * the same name, whatever the file is called, and leaves any other one for the start after. So the folder never
 * holds two of ours, and a download only enters it once it is checked.
 */
@SpringComponent
@RequiredArgsConstructor
public final class PluginJars {

    /** What a jar says about itself, at its root. */
    static final String BUILD_INFO = "hawkeye-build.json";

    private final @NotNull JavaPlugin plugin;

    /**
     * The running build.
     *
     * @return the build, empty when the jar was not made by the Gradle build
     * @throws IOException when its description cannot be read
     */
    public @NotNull Optional<BuildInfo> running() throws IOException {
        try (InputStream in = plugin.getResource(BUILD_INFO)) {
            return in == null ? Optional.empty() : Optional.of(read(in));
        }
    }

    /**
     * The folder the server installs updates from.
     *
     * @return the folder, which may not exist yet; empty when {@code bukkit.yml} names none or the plugins folder
     *         itself, which turns updates off in Paper too
     * @throws IOException when the folder cannot be looked at
     */
    public @NotNull Optional<Path> updateFolder() throws IOException {
        Server server = plugin.getServer();
        Path plugins = server.getPluginsFolder().toPath();
        // Resolved as Paper does when it starts: getUpdateFolderFile() puts an absolute path below the plugins folder.
        Path folder = plugins.resolve(server.getUpdateFolder());
        boolean off = server.getUpdateFolder().isBlank() || Files.exists(folder) && Files.isSameFile(folder, plugins);
        return off ? Optional.empty() : Optional.of(folder);
    }

    /**
     * Whether the update folder already holds a build or a newer one, whoever put it there.
     *
     * @param folder the update folder
     * @param build  the build
     * @return {@code true} when the build has nothing to add
     * @throws IOException when the folder cannot be read
     */
    public boolean holds(@NotNull Path folder, @NotNull BuildInfo build) throws IOException {
        for (Path jar : ours(folder)) {
            Optional<BuildInfo> waiting = inside(jar);
            if (waiting.isPresent() && !build.isNewerThan(waiting.get())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Where a jar is downloaded to: outside the update folder, because Paper also looks at files that are not
     * called {@code .jar}. The update folder is checked now, so one Hawkeye cannot write to costs no download.
     *
     * @param folder the update folder the jar will go to
     * @return a file in the plugin's folder
     * @throws IOException when a folder cannot be created or written to
     */
    public @NotNull Path downloadFile(@NotNull Path folder) throws IOException {
        if (!Files.isWritable(Files.createDirectories(folder))) {
            throw new IOException("the server may not write to " + folder);
        }
        return Files.createDirectories(plugin.getDataPath()).resolve("update.part");
    }

    /**
     * Checks a downloaded jar and moves it into the update folder, in place of any Hawkeye jar there.
     *
     * @param download  the downloaded file
     * @param published the build it should be
     * @param folder    the update folder
     * @return the jar in the update folder
     * @throws IOException when it is not that build, or cannot be moved
     */
    public @NotNull Path install(@NotNull Path download, @NotNull PublishedBuild published, @NotNull Path folder)
            throws IOException {
        String sha256 = sha256(download);
        if (!sha256.equals(published.sha256())) {
            throw new IOException("the downloaded jar has SHA-256 " + sha256 + ", expected " + published.sha256());
        }
        if (!inside(download).equals(Optional.of(published.build()))) {
            throw new IOException("the downloaded jar is not Hawkeye " + published.build().version());
        }
        for (Path old : ours(folder)) {
            Files.delete(old);
        }
        // Across file systems this is a copy. One cut short is no valid jar: Paper skips it and the next check
        // replaces it.
        return Files.move(download, folder.resolve(published.build().fileName()), StandardCopyOption.REPLACE_EXISTING);
    }

    /** The files of the folder that hold Hawkeye, older versions without a build description included. */
    private @NotNull List<Path> ours(@NotNull Path folder) throws IOException {
        List<Path> ours = new ArrayList<>();
        if (!Files.isDirectory(folder)) {
            return ours;
        }
        String mainClass = plugin.getPluginMeta().getMainClass().replace('.', '/') + ".class";
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, Files::isRegularFile)) {
            for (Path file : files) {
                try (ZipFile zip = new ZipFile(file.toFile())) {
                    if (zip.getEntry(mainClass) != null) {
                        ours.add(file);
                    }
                } catch (IOException e) {
                    // No jar, or a broken one: Paper skips it too.
                }
            }
        }
        return ours;
    }

    private static @NotNull Optional<BuildInfo> inside(@NotNull Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(BUILD_INFO);
            if (entry == null) {
                return Optional.empty();
            }
            try (InputStream in = zip.getInputStream(entry)) {
                return Optional.of(read(in));
            }
        }
    }

    private static @NotNull BuildInfo read(@NotNull InputStream in) throws IOException {
        return BuildInfoJson.build(new String(in.readAllBytes(), StandardCharsets.UTF_8));
    }

    private static @NotNull String sha256(@NotNull Path file) throws IOException {
        try (DigestInputStream in = new DigestInputStream(Files.newInputStream(file),
                MessageDigest.getInstance("SHA-256"))) {
            in.transferTo(OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(in.getMessageDigest().digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java has SHA-256", e);
        }
    }
}
