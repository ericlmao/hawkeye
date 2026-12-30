package gg.moonrise.hawkeye.core.storage.benchmark;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/**
 * Opt-in benchmark of item searches ({@code name:}, {@code lore:}) on a database {@link ItemTextBenchmark} built and
 * kept, without writing to it: pages and exact counts whose cost is reading item payloads (a common name in most
 * segments, a word in many names, a needle too short for the text index, so every segment is read) and the hot
 * table (a name nowhere). Run on a copy: opening the file writes its WAL.
 *
 * <p>Run with {@code HAWKEYE_BENCH_ITEM_DB=<folder holding hawkeye.db>}; results are appended to
 * {@code item-search.tsv} in its parent (name, median ms, runs, note).
 */
@Order(2)
public class ItemSearchBenchmark {

    private static final ShardScope ALL = new ShardScope.All();

    @Test
    public void searchesOnAKeptDatabase() throws Exception {
        String directory = System.getenv("HAWKEYE_BENCH_ITEM_DB");
        assumeTrue(directory != null && !directory.isBlank(), "HAWKEYE_BENCH_ITEM_DB is not set");
        Path folder = Path.of(directory);
        assertTrue(Files.exists(folder.resolve("hawkeye.db")), "no database in " + folder);
        BenchResults results = new BenchResults(folder.toAbsolutePath().getParent().resolve("item-search.tsv"));
        EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create());
        try (SqliteHarness harness = SqliteHarness.open(folder)) {
            Map<String, LookupQuery> searches = new LinkedHashMap<>();
            searches.put("common name", search(Set.of("Ancient Blade"), Set.of()));
            searches.put("mid name", search(Set.of("Obsidian Mace"), Set.of()));
            searches.put("word in many names", search(Set.of("blade"), Set.of()));
            searches.put("name and lore", search(Set.of("pickaxe"), Set.of("soulbound")));
            searches.put("absent name", search(Set.of("nothing like it"), Set.of()));
            searches.put("short needle (not indexed)", search(Set.of("zz"), Set.of()));
            for (Map.Entry<String, LookupQuery> entry : searches.entrySet()) {
                LookupQuery query = entry.getValue();
                List<StoredEvent> page = store.find(harness.shard(), query, ALL, 0, 10, true);
                long start = System.nanoTime();
                long exact = store.count(harness.shard(), query, ALL, Archive.ALL_SEGMENTS).total();
                double first = (System.nanoTime() - start) / 1e6;
                results.note(entry.getKey() + ": rows", "page " + page.size() + ", exact count " + exact);
                int runs = first < 300 ? 15 : 3;
                results.median(entry.getKey() + ": page of 10", 1, runs, () -> store.find(harness.shard(), query, ALL,
                        0, 10, true).size());
                results.median(entry.getKey() + ": exact count", 0, runs, () -> store.count(harness.shard(), query,
                        ALL, Archive.ALL_SEGMENTS).total());
            }
        }
    }

    private static @NotNull LookupQuery search(@NotNull Set<String> names, @NotNull Set<String> lore) {
        return new LookupQuery(new ServerScope.Local(), new Area.Everywhere(), TimeWindow.ALL, Set.of(), Set.of(),
                Set.of(), Set.of(), Set.of(), RollbackState.ANY, new ItemSearch(names, lore));
    }
}
