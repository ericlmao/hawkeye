package gg.moonrise.hawkeye.core.storage.disk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.file.StorageSettings;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.DatabaseFactory;
import gg.moonrise.hawkeye.entity.disk.DiskReading;
import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class DiskProbeTest {

    private static final List<DiskSpace> MOUNTS = Stream.of("/", "/var", "/var/lib/mysql", "/var/lib/mysql2", "/data")
            .map(path -> new DiskSpace(path, 100, 50, 50)).toList();

    @ParameterizedTest
    @CsvSource({"/var/lib/mysql,/var/lib/mysql", "/var/lib/mysql/sub,/var/lib/mysql", "/var/lib/mysql3,/var",
            "/variable,/", "/data/pg/18,/data"})
    public void theDataIsOnTheMountWithTheLongestPathThatLeadsToIt(@NotNull String folder, @NotNull String mount) {
        assertEquals(mount, DiskProbe.holding(MOUNTS, folder).orElseThrow().place());
    }

    @Test
    public void aSqliteFileIsMeasuredWhereItWillBe(@TempDir Path folder) throws Exception {
        StorageSettings settings = new StorageSettings();
        try (Database database = new DatabaseFactory(name -> Optional.empty()).open("home", settings, folder)) {
            DiskSpace here = assertInstanceOf(DiskReading.Measured.class, new DiskProbe(name -> Optional.empty())
                    .read(database, settings.withSqliteFile("not-there-yet.db"), folder)).space();
            assertEquals(Files.getFileStore(folder).getTotalSpace(), here.totalBytes());
            assertTrue(here.freeBytes() > 0 && here.percentUsed() > 0, here.toString());
        }
    }
}
