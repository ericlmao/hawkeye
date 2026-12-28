package gg.moonrise.hawkeye.core.storage.disk;

import gg.moonrise.hawkeye.entity.disk.DiskSample;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

/**
 * Keeps the measured free space across restarts, in {@value #FILE} in the plugin folder: servers restart daily, and a
 * trend needs days. The file belongs to one disk (its key); the history of another one is not read. Losing it costs the
 * trend only, so a file that cannot be read or written is no error.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class DiskHistoryFile {

    /** The file inside the plugin folder. */
    public static final String FILE = "disk-history.txt";

    private static final String HEADER = "# Written by Hawkeye: free space of the database's disk (milliseconds, bytes)";
    private static final String KEY = "disk ";

    private final @NotNull JavaPlugin plugin;

    /**
     * Reads the history of a disk.
     *
     * @param key the disk's key
     * @return its samples as written; empty when the file is missing, unreadable or another disk's
     */
    public @NotNull List<DiskSample> read(@NotNull String key) {
        List<DiskSample> samples = new ArrayList<>();
        try {
            List<String> lines = Files.readAllLines(file(), StandardCharsets.UTF_8);
            if (!lines.contains(KEY + key)) {
                return List.of();
            }
            for (String line : lines) {
                String[] parts = line.split(" ");
                if (parts.length == 2 && Character.isDigit(line.charAt(0))) {
                    samples.add(new DiskSample(Long.parseLong(parts[0]), Long.parseLong(parts[1])));
                }
            }
            return samples;
        } catch (NoSuchFileException e) {
            return List.of();
        } catch (IOException | NumberFormatException e) {
            log.debug("Could not read {}; the disk's trend starts again", FILE, e);
            return List.of();
        }
    }

    /**
     * Writes the history of a disk in place of what the file held.
     *
     * @param key     the disk's key, without a line break
     * @param samples its samples
     */
    public void write(@NotNull String key, @NotNull List<DiskSample> samples) {
        StringBuilder text = new StringBuilder(HEADER).append('\n').append(KEY).append(key).append('\n');
        samples.forEach(sample -> text.append(sample.millis()).append(' ').append(sample.freeBytes()).append('\n'));
        Path file = file();
        Path temporary = file.resolveSibling(FILE + ".tmp");
        try {
            Files.writeString(temporary, text, StandardCharsets.UTF_8);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // A full disk, say: the samples are still in memory.
            log.debug("Could not write {}", FILE, e);
        }
    }

    private @NotNull Path file() {
        return plugin.getDataPath().resolve(FILE);
    }
}
