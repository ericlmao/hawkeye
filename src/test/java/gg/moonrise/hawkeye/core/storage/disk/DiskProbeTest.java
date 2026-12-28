package gg.moonrise.hawkeye.core.storage.disk;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import java.util.List;
import java.util.stream.Stream;
import org.jetbrains.annotations.NotNull;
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
}
