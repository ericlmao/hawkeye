package gg.moonrise.hawkeye.core.storage.benchmark;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.service.rollback.RollbackMode;
import gg.moonrise.hawkeye.core.service.rollback.apply.HolderBlocks;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlanBuilder;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlanOptions;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlan;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlanner;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.util.event.EventIds;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * Opt-in benchmark of what planning a rollback reads (the work of {@code RollbackService.plan}): the exact count,
 * then every matching event oldest first, fed into a {@link PlanBuilder}. It reads the database
 * {@link ArchiveReadBenchmark} built and kept (run that first); a player's whole history, a box of radius 40 and
 * two hours of one world, as {@link RollbackPlanner#query} narrows them for a rollback.
 *
 * <p>Run with {@code HAWKEYE_BENCH_ARCHIVE=<the same folder>}; results are appended to {@code rollback-plan.tsv}
 * there (name, median ms, runs, note); the note of each "plan" line describes the plan, so two builds can be
 * compared by it.
 */
@Order(2)
public class RollbackPlanBenchmark {

    private static final ShardScope SCOPE = new ShardScope.All();
    private static final long START = EventIds.EPOCH_MILLIS + Duration.ofDays(600).toMillis();

    /** {@link HolderBlocks} creates block data, which needs a server. */
    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void planRollbacksOfArchivedEvents() throws Exception {
        String directory = System.getenv("HAWKEYE_BENCH_ARCHIVE");
        assumeTrue(directory != null && !directory.isBlank(), "HAWKEYE_BENCH_ARCHIVE is not set");
        Path folder = Path.of(directory);
        Path databaseFolder = folder.resolve("archive-read");
        assertTrue(Files.exists(databaseFolder.resolve(ArchiveReadBenchmark.TARGETS)),
                "run ArchiveReadBenchmark first: no kept database in " + databaseFolder);
        Properties targets = ArchiveReadBenchmark.targets(databaseFolder);
        BenchResults results = new BenchResults(folder.resolve("rollback-plan.tsv"));
        EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), Archives.create());
        RollbackPlanner planner = new RollbackPlanner(new HolderBlocks());
        PlanOptions options = new PlanOptions(true, true, null);
        try (SqliteHarness harness = SqliteHarness.open(databaseFolder)) {
            for (Map.Entry<String, LookupQuery> entry : queries(targets).entrySet()) {
                LookupQuery query = planner.query(entry.getValue(), RollbackMode.ROLLBACK, options).orElseThrow();
                RollbackPlan plan = plan(store, harness, planner, options, query);
                results.note("plan: " + entry.getKey(), plan.eventIds().size() + " events, " + plan.blocks()
                        + " blocks, ids " + Long.toHexString(plan.eventIds().stream().sorted()
                        .mapToLong(Long::longValue).reduce(1, (hash, id) -> hash * 1_000_003 + id)));
                results.median("plan: " + entry.getKey(), 1, 5, () -> plan(store, harness, planner, options, query)
                        .eventIds().size());
            }
        }
    }

    /** What {@code RollbackService.plan} does with the store: the count, then every event into the builder. */
    private static @NotNull RollbackPlan plan(@NotNull EventStore store, @NotNull SqliteHarness harness,
            @NotNull RollbackPlanner planner, @NotNull PlanOptions options, @NotNull LookupQuery query)
            throws SQLException {
        long count = store.count(harness.shard(), query, SCOPE);
        PlanBuilder builder = planner.builder(RollbackMode.ROLLBACK, options, new UndoLimits());
        List<StoredEvent> events = store.findAll(harness.shard(), query, SCOPE, id -> true);
        events.forEach(builder::add);
        if (events.size() != count) {
            throw new IllegalStateException("counted " + count + " events but read " + events.size());
        }
        return builder.build();
    }

    private static @NotNull Map<String, LookupQuery> queries(@NotNull Properties targets) {
        String world = targets.getProperty("world");
        int x = Integer.parseInt(targets.getProperty("x"));
        int y = Integer.parseInt(targets.getProperty("y"));
        int z = Integer.parseInt(targets.getProperty("z"));
        Map<String, LookupQuery> out = new LinkedHashMap<>();
        out.put("busiest player", new LookupQuery(new ServerScope.Local(), new Area.Everywhere(), TimeWindow.ALL,
                Set.of(targets.getProperty("player")), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY));
        out.put("radius 40 at the busiest block", LookupQuery.at(ArchiveReadBenchmark.box(world, x, y, z, 40)));
        long from = START + Duration.ofHours(10).toMillis();
        out.put("two hours of the world", new LookupQuery(new ServerScope.Local(), new Area.Everywhere(),
                new TimeWindow(from, from + Duration.ofHours(2).toMillis()), Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of(), RollbackState.ANY));
        return out;
    }
}
