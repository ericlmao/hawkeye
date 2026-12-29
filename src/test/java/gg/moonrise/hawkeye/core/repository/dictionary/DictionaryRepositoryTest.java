package gg.moonrise.hawkeye.core.repository.dictionary;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class DictionaryRepositoryTest {

    @TempDir
    private Path folder;

    @Test
    public void aTypeMatchesItselfAndItsBlockStatesOnly() throws SQLException {
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            assertTypesMatchTheirStatesOnly(harness.database());
        }
    }

    /**
     * A type finds its own name and its block states, none of the names next to them in the index and none that a
     * pattern would take for it, also when more types are asked for than one statement holds.
     * {@code ServerDatabaseIntegrationTest} runs it on MySQL, MariaDB and PostgreSQL.
     *
     * @param database a migrated database
     * @throws SQLException when a statement fails
     */
    public static void assertTypesMatchTheirStatesOnly(@NotNull Database database) throws SQLException {
        DictionaryRepository types = new DictionaryRepository();
        List<String> wanted = List.of("my_mod:a_b!%", "my_mod:a_b!%[", "my_mod:a_b!%[axis=y]", "my_mod:a_b!%[~=\u00e9]",
                "other:block");
        List<String> others = List.of("my_mod:a_b!", "my_mod:a_b!%Z", "my_mod:a_b!%\\", "my_mod:a_b!%]", "my_mod:a_b!%_",
                "my_mod:a_b!%c[axis=y]", "my_mod:aXb!%[axis=y]", "my_mod:a_b!c[axis=y]", "MY_MOD:a_b!%[axis=y]",
                "other:block_wall[up=true]");
        List<String> stored = new ArrayList<>(wanted);
        stored.addAll(others);
        Map<String, Integer> ids = database.read(connection -> types.internTypes(connection, database.sql(), stored));

        List<String> keys = new ArrayList<>(List.of("my_mod:a_b!%"));
        for (int i = 0; i < 250; i++) {
            keys.add("none:block_" + i);
        }
        keys.add("other:block");
        assertEquals(names(ids, wanted), database.read(connection -> types.typeIdsOf(connection, database.sql(),
                keys)));
        assertEquals(Set.of(), database.read(connection -> types.typeIdsOf(connection, database.sql(), Set.of())));
    }

    private static @NotNull Set<Integer> names(@NotNull Map<String, Integer> ids, @NotNull List<String> names) {
        return names.stream().map(ids::get).collect(Collectors.toSet());
    }
}
