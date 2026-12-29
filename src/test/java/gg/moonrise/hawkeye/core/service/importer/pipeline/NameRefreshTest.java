package gg.moonrise.hawkeye.core.service.importer.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.importer.mapping.RowMapper;
import gg.moonrise.hawkeye.core.service.importer.mapping.block.ServerBlockDataDecoder;
import gg.moonrise.hawkeye.core.service.importer.mapping.item.ItemDecoder;
import gg.moonrise.hawkeye.entity.importer.source.SourceDictionary;
import gg.moonrise.hawkeye.entity.importer.source.SourceNames;
import gg.moonrise.hawkeye.entity.importer.source.SourceReference;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import gg.moonrise.hawkeye.entity.importer.source.SourceUser;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

public class NameRefreshTest {

    private final Source source = new Source();
    private final RowMapper mapper = new RowMapper(source.read(), state -> state, ItemDecoder.NONE,
            new ServerBlockDataDecoder(), Long.MAX_VALUE);
    private final NameRefresh names = new NameRefresh(source, mapper);

    /** All names of a large server take longer to read than a batch to write. */
    @Test
    public void idsWithoutANameCostABatchOneQuestionInsteadOfAllNames() throws SQLException {
        source.reads = 0;
        for (int batch = 0; batch < 10; batch++) {
            names.batch();
            for (int row = 0; row < 5; row++) {
                names.before(by(1));
                names.before(by(2));
            }
        }
        assertEquals(1, source.reads);
        assertEquals(9, source.questions);
    }

    @Test
    public void aNameIsFoundInTheBatchAfterItWasWrittenHoweverLongItWasMissing() throws SQLException {
        for (int batch = 0; batch < 50; batch++) {
            names.batch();
            names.before(by(1));
            names.before(by(2));
        }
        source.users.put(2, new SourceUser("#late", null));
        names.batch();
        names.before(by(1));
        assertTrue(mapper.knows(by(2)), "asked for together with the one that is still missing");
        assertFalse(mapper.knows(by(1)));

        source.users.put(3, new SourceUser("#new", null));
        names.batch();
        names.before(by(1));
        names.before(by(3));
        assertTrue(mapper.knows(by(3)), "an id never seen before, after a question that found nothing");
    }

    private static @NotNull SourceRow by(int user) {
        return new SourceRow.Session(1, 1, user, SourceRow.NO_WORLD, 0, 0, 0, 1);
    }

    /** Dictionaries that count how they are read. */
    private static final class Source implements NameRefresh.Names {

        private final Map<Integer, SourceUser> users = new HashMap<>();
        private int reads;
        private int questions;

        @Override
        public @NotNull SourceNames read() {
            reads++;
            return new SourceNames(users, Map.of(), Map.of(), Map.of(), Map.of());
        }

        @Override
        public boolean anyNamed(@NotNull Collection<SourceReference> references) {
            questions++;
            return references.stream().anyMatch(reference -> reference.dictionary() == SourceDictionary.USER
                    && users.containsKey(reference.id()));
        }
    }
}
