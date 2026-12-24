package gg.moonrise.hawkeye.core.storage.index;

import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.compound;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.item;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.list;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.str;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.file.ArchiveSettings;
import gg.moonrise.hawkeye.core.repository.archive.CountingSegmentRepository;
import gg.moonrise.hawkeye.core.repository.archive.SegmentRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventFilter;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.index.SegmentIndexRepository;
import gg.moonrise.hawkeye.core.repository.index.TextIndexRepository;
import gg.moonrise.hawkeye.core.sql.SqliteFiles;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.archive.SegmentCache;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.index.place.IdRuns;
import gg.moonrise.hawkeye.core.storage.index.place.SegmentPlaces;
import gg.moonrise.hawkeye.core.storage.segment.Segments;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.entity.server.WorldKey;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The item text part of the segment index and item searches ({@code name:}, {@code lore:}): a search reads only
 * the segments whose items hold the needle's trigrams, and returns what a hot-only reference copy of the same
 * events returns, through purges, rewrites and a rebuild. Events come in segments of 50: blocks, chat that
 * mentions the rare name (never a match: only items are searched), and container moves of items from a pool
 * of names; "Excalibur" is in two segments, the lore "Cursed by Herobrine" (inside a shulker box) in one.
 */
public class TextIndexTest {

    private static final long T0 = EventIds.EPOCH_MILLIS + 86_400_000L * 400;
    private static final long STEP = 7_000;
    private static final int EVENTS = 4_000;
    private static final long END = T0 + EVENTS * STEP;
    private static final ShardScope ALL = new ShardScope.All();
    private static final ArchiveSettings SEGMENTS_OF_50 = new ArchiveSettings().withPacking(50, 60, 1);
    private static final int TRIGRAMS = 2 * TextIndex.MERGE_BATCH + 100;
    private static final List<String> NAMES = List.of("Iron Sword", "Golden Apple", "Builder's Pick", "Ender Bag",
            "Lucky Rod", "Old Map");

    @TempDir
    private static Path template;

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private SqliteHarness reference;
    private EventStore store;
    private EventStore referenceStore;
    private Archive archive;
    private SegmentIndex index;
    private CountingSegmentRepository segments;

    /** Packs the fixture once; every test starts from a copy of it. */
    @BeforeAll
    public static void packOnce() throws SQLException {
        try (SqliteHarness packing = SqliteHarness.open(template.resolve("archived"));
                SqliteHarness hotOnly = SqliteHarness.open(template.resolve("reference"))) {
            Archive packer = Archives.create(new SegmentRepository(), 2, 4);
            EventStore packingStore = new EventStore(new EventRepository(), resolver(), packer);
            EventStore hotStore = new EventStore(new EventRepository(), resolver(), Archives.create());
            ServerNode node = packing.register("survival", "survival");
            ServerNode hotNode = hotOnly.register("survival", "survival");
            Random random = new Random(29);
            List<PendingEvent> events = new ArrayList<>();
            for (int i = 0; i < EVENTS; i++) {
                events.add(event(random, i, T0 + i * STEP));
            }
            hotStore.write(hotOnly.shard(), hotNode, "survival", events);
            packingStore.write(packing.shard(), node, "survival", events);
            int packed = 0;
            int pass;
            while ((pass = packer.compact(packing.shard(), SEGMENTS_OF_50, END + 3 * 3_600_000L)) > 0) {
                packed += pass;
            }
            assertEquals(EVENTS, packed);
            List<PendingEvent> hot = List.of(itemEvent(END + 10_000, "world", named("§6Excalibur", List.of())),
                    itemEvent(END + 20_000, "world", named("Iron Sword", List.of("Soulbound"))));
            hotStore.write(hotOnly.shard(), hotNode, "survival", hot);
            packingStore.write(packing.shard(), node, "survival", hot);
        }
    }

    @BeforeEach
    public void setUp() throws IOException, SQLException {
        SqliteFiles.copy(template.resolve("archived"), folder.resolve("archived"));
        SqliteFiles.copy(template.resolve("reference"), folder.resolve("reference"));
        harness = SqliteHarness.open(folder.resolve("archived"));
        reference = SqliteHarness.open(folder.resolve("reference"));
        referenceStore = new EventStore(new EventRepository(), resolver(), Archives.create());
        freshReaders();
    }

    /** A new archive over the same database, with empty caches and counters: what a separate test starts with. */
    private void freshReaders() {
        segments = new CountingSegmentRepository();
        SegmentCache cache = new SegmentCache();
        index = Archives.index(segments, cache, 2, 4);
        archive = new Archive(new EventRepository(), segments, cache, index);
        store = new EventStore(new EventRepository(), resolver(), archive);
    }

    @AfterEach
    public void tearDown() {
        harness.close();
        reference.close();
    }

    @Test
    public void searchesReadOnlyTheSegmentsHoldingTheirItems() throws SQLException {
        aRareNameReadsOnlyTheSegmentsHoldingIt();
        loreInsideAShulkerBoxIsFoundAndNamesAndLoreMustShareAnItem();
        commonShortAndCombinedSearchesMatchTheReference();
    }

    /** "Excalibur" is in two of 80 segments and one hot event: only those two segments are read. */
    private void aRareNameReadsOnlyTheSegmentsHoldingIt() throws SQLException {
        assertEquals(80, archive.totals(harness.shard()).segments());
        LookupQuery query = search(Set.of("excalibur"), Set.of());
        List<Long> expected = pages(referenceStore, reference, query, true);
        assertEquals(3, expected.size(), "two archived and one hot; the chat lines naming it are not items");
        assertEquals(expected, pages(store, harness, query, true));
        assertEquals(expected.reversed(), pages(store, harness, query, false));
        assertEquals(3, store.count(harness.shard(), query, ALL));
        assertEquals(2, new HashSet<>(segments.takeBodyReads()).size(), "only the two segments holding it are read");
        assertEquals(2, plan(query).orElseThrow().count());
        assertEquals(expected, pages(store, harness, search(Set.of("CALIB"), Set.of()), true), "any part, any case");
    }

    /** Lore inside a shulker box is found, and a name and a lore line must be on one item. */
    private void loreInsideAShulkerBoxIsFoundAndNamesAndLoreMustShareAnItem() throws SQLException {
        freshReaders();
        LookupQuery lore = search(Set.of(), Set.of("herobrine"));
        List<Long> expected = pages(referenceStore, reference, lore, true);
        assertEquals(1, expected.size());
        assertEquals(expected, pages(store, harness, lore, true));
        assertEquals(1, plan(lore).orElseThrow().count());
        assertEquals(List.of(), pages(store, harness, search(Set.of("excalibur"), Set.of("herobrine")), true));
        assertEquals(new IdRuns(), plan(search(Set.of("excalibur"), Set.of("herobrine"))).orElseThrow(),
                "no segment holds both");
        assertEquals(List.of(), pages(store, harness, search(Set.of(), Set.of("excalibur")), true),
                "a name is not lore");
    }

    /** Short needles are not narrowed, and a name narrows an area or a lore search further. */
    private void commonShortAndCombinedSearchesMatchTheReference() throws SQLException {
        freshReaders();
        assertTrue(plan(search(Set.of("ex"), Set.of())).isEmpty(), "a needle under three characters is not narrowed");
        assertSearchesMatchReference("packed");
        LookupQuery both = search(Set.of("iron sword"), Set.of("soulbound"));
        LookupQuery byArea = new LookupQuery(new ServerScope.Local(), new Area.Box("world", -10, 60, -10, 10, 70, 10),
                TimeWindow.ALL, Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), RollbackState.ANY,
                new ItemSearch(Set.of("sword"), Set.of()));
        long nameOnly = plan(search(Set.of("iron sword"), Set.of())).orElseThrow().count();
        long areaAndName = plan(byArea).orElseThrow().count();
        assertTrue(plan(both).orElseThrow().count() <= nameOnly);
        assertTrue(areaAndName <= plan(LookupQuery.at(byArea.area())).orElseThrow().count(),
                "an area and a name read no more than the area alone");
    }

    @Test
    public void purgesAndRewritesKeepSearchesCorrectAndTrimTheRows() throws SQLException {
        while (store.purgeBatch(harness.shard(), T0 + 1_500 * STEP, List.of(), 400) > 0) {
            // Purge until nothing older is left.
        }
        while (referenceStore.purgeBatch(reference.shard(), T0 + 1_500 * STEP, List.of(), 400) > 0) {
            // The same on the hot-only copy.
        }
        long oldest = harness.database().read(connection -> segments.oldestSegmentId(connection,
                harness.database().sql()));
        assertTrue(textRows().values().stream().allMatch(ids -> ids.max() >= oldest), "no row names only deleted segments");
        assertSearchesMatchReference("after a purge");
        purgeWorld("nether", T0 + 3_500 * STEP);
        assertSearchesMatchReference("after a world purge");
    }

    @Test
    public void catchingUpBuildsTheRowsPackingBuiltAndSearchesHoldHalfway() throws SQLException {
        Map<Long, IdRuns> packed = textRows();
        assertTrue(packed.size() > 50, packed.size() + " trigrams");
        harness.database().transaction(connection -> {
            new SegmentIndexRepository().reset(connection, harness.database().sql());
            return null;
        });
        assertEquals(Map.of(), textRows());
        assertSearchesMatchReference("nothing indexed");
        SegmentIndex.CatchUp first = archive.catchUpIndex(harness.shard(), 100);
        assertEquals(new SegmentIndex.CatchUp(80 + TextIndex.CATCH_UP_BATCH, true), first);
        assertSearchesMatchReference("places indexed, texts partly");
        while (archive.catchUpIndex(harness.shard(), 100).more()) {
            // Until every segment's texts are indexed.
        }
        assertEquals(packed, textRows(), "catching up gives the rows packing gave");
        assertSearchesMatchReference("caught up");
        segments.takeBodyReads();
        store.count(harness.shard(), search(Set.of("excalibur"), Set.of()), ALL);
        assertEquals(2, new HashSet<>(segments.takeBodyReads()).size());
    }

    /**
     * More rows than are merged together, by a pack, a catch-up batch, a pack after a purge and an emptying one. A
     * pack adds to the stored bytes: decoding its rows is what took gigabytes a minute on a large archive.
     */
    @Test
    public void everyBatchOfRowsGetsTheSegmentsHoldingItsTrigramsAndAPackDecodesNone() throws SQLException {
        TextIndex texts = new TextIndex(new TextIndexRepository(), new SegmentIndexRepository(), segments,
                new SegmentCache());
        Map<Long, TextRow> expected = new TreeMap<>();
        Random random = new Random(13);
        try (SqliteHarness many = SqliteHarness.open(folder.resolve("many"))) {
            assertEquals(0, merged(many, texts, expected, List.of(trigrams(random, 20)), 20));
            assertEquals(0, merged(many, texts, expected, List.of(trigrams(random, 21)), 20), "a pack");
            assertTrue(merged(many, texts, expected, List.of(trigrams(random, 19), trigrams(random, 18),
                    trigrams(random, 17)), 17) > TextIndex.MERGE_BATCH, "older segments");
            assertEquals(0, merged(many, texts, expected, List.of(trigrams(random, 22)), 19), "a pack after a purge");
            assertTrue(expected.size() > 2 * TextIndex.MERGE_BATCH, expected.size() + " trigrams");
            assertTrue(merged(many, texts, expected, List.of(trigrams(random, 23)), 24) > TextIndex.MERGE_BATCH);
        }
    }

    /**
     * Applies segments to the stored rows and, decoded and one by one, to the expected ones, and compares all.
     *
     * @return how many stored rows the index decoded
     */
    private static int merged(SqliteHarness on, TextIndex texts, Map<Long, TextRow> expected,
            List<SegmentContent> added, long oldest) throws SQLException {
        int decoded = on.database().transaction(connection -> texts.apply(connection, on.database().sql(), added,
                oldest));
        Set<Long> touched = new HashSet<>();
        for (SegmentContent content : added) {
            SegmentTexts held = content.texts();
            for (int i = 0; i < held.grams().length; i++) {
                expected.computeIfAbsent(held.grams()[i], ignored -> TextRow.empty())
                        .add(content.segment(), held.units()[i], held.unitCount());
                touched.add(held.grams()[i]);
            }
        }
        touched.forEach(gram -> expected.get(gram).dropBelow(oldest));
        expected.values().removeIf(TextRow::isEmpty);
        Map<Long, TextRow> stored = on.database().read(connection -> {
            Map<Long, TextRow> rows = new TreeMap<>();
            new TextIndexRepository().read(connection, on.database().sql(), LongStream.range(0, TRIGRAMS).boxed()
                    .toList()).forEach((gram, body) -> rows.put(gram, TextRow.fromBytes(body)));
            return rows;
        });
        assertEquals(expected, stored);
        return decoded;
    }

    /** A segment of 16 units holding about 70% of the trigrams, each in one unit. */
    private static SegmentContent trigrams(Random random, long segment) {
        long[] grams = LongStream.range(0, TRIGRAMS).filter(ignored -> random.nextInt(10) < 7).toArray();
        long[] units = Arrays.stream(grams).map(ignored -> TextGrams.unitBit(random.nextInt(16))).toArray();
        return new SegmentContent(SegmentPlaces.builder(segment).build(), new int[0],
                new SegmentTexts(grams, units, 16));
    }

    @Test
    public void aRareNameInABigSegmentIsReadFromTheOneUnitHoldingIt() throws SQLException {
        try (SqliteHarness big = SqliteHarness.open(folder.resolve("big"));
                ExecutorService pack = Executors.newFixedThreadPool(2)) {
            ServerNode node = big.register("survival", "survival");
            Random random = new Random(5);
            int rows = 5 * Segments.UNIT_ROWS - 100;
            List<PendingEvent> chat = new ArrayList<>();
            for (int i = 0; i < rows; i++) {
                // Unplaced rows are stored by id, so event i is in unit i / UNIT_ROWS.
                byte[] item = i == 2 * Segments.UNIT_ROWS + 7 ? named("Excalibur", List.of())
                        : named(NAMES.get(random.nextInt(NAMES.size())), List.of());
                chat.add(new PendingEvent(EventIds.stamp(T0 + i * 10L, 0), "world", 0, Actor.player(new UUID(0, 1),
                        "player1"), Action.ITEM_DROP, "minecraft:diamond_sword", null, 1,
                        PayloadCodec.encode(new Payload.Item(item))));
            }
            store.writeArchived(big.shard(), node, "survival", chat, pack);
            LookupQuery query = search(Set.of("excalibur"), Set.of());
            ReadPlan plan = big.database().read(connection -> index.readPlan(connection, big.shard(),
                    resolver().resolve(connection, big.shard(), query, ALL).orElseThrow()));
            long segment = plan.segments().orElseThrow().min();
            assertEquals(TextGrams.unitBit(2), plan.units(segment), "only unit 2 can hold it");
            assertEquals(TextRow.EVERY_UNIT, big.database().read(connection -> index.readPlan(connection, big.shard(),
                    resolver().resolve(connection, big.shard(), search(Set.of("iron sword"), Set.of()), ALL)
                            .orElseThrow())).units(segment), "a name in every unit keeps no mask");
            segments.takeBodyReads();
            segments.takeRangeCounts();
            assertEquals(1, store.count(big.shard(), query, ALL));
            assertEquals(List.of(1), segments.takeRangeCounts(), "one statement for one unit's frames");
            assertEquals(1, store.find(big.shard(), query, ALL, 0, 10, true).size());
            assertEquals(1, store.count(big.shard(), search(Set.of("calibu"), Set.of()), ALL));
            segments.takeRangeCounts();
            assertEquals(1, store.count(big.shard(), search(Set.of("xc"), Set.of()), ALL),
                    "a needle too short for trigrams reads every unit");
            assertEquals(List.of(5), segments.takeRangeCounts());
        }
    }

    private void assertSearchesMatchReference(String label) throws SQLException {
        List<LookupQuery> queries = List.of(search(Set.of("excalibur"), Set.of()), search(Set.of(), Set.of("herobrine")),
                search(Set.of("iron sword", "ender"), Set.of()), search(Set.of("pick"), Set.of("soulbound")),
                search(Set.of("ex"), Set.of()), search(Set.of("nothing like this"), Set.of()),
                new LookupQuery(new ServerScope.Local(), new Area.World("nether"), TimeWindow.ALL, Set.of("player2"),
                        Set.of(), Set.of(Action.CONTAINER_WITHDRAW), Set.of(), Set.of(), RollbackState.ANY,
                        new ItemSearch(Set.of("apple"), Set.of())));
        for (int i = 0; i < queries.size(); i++) {
            LookupQuery query = queries.get(i);
            List<Long> expected = pages(referenceStore, reference, query, true);
            assertEquals(expected, pages(store, harness, query, true), label + ": newest-first pages of query " + i);
            assertEquals(expected.reversed(), pages(store, harness, query, false),
                    label + ": oldest-first pages of query " + i);
            assertEquals(expected.size(), store.count(harness.shard(), query, ALL), label + ": count of query " + i);
        }
    }

    private void purgeWorld(String name, long bound) throws SQLException {
        int world = worldId(store, harness, name);
        int referenceWorld = worldId(referenceStore, reference, name);
        while (store.purgeBatch(harness.shard(), bound, List.of(world), 400) > 0) {
            // Purge until nothing older is left.
        }
        while (referenceStore.purgeBatch(reference.shard(), bound, List.of(referenceWorld), 400) > 0) {
            // The same on the hot-only copy.
        }
    }

    private Optional<IdRuns> plan(LookupQuery query) throws SQLException {
        return harness.database().read(connection -> {
            Optional<EventFilter> filter = resolver().resolve(connection, harness.shard(), query, ALL);
            return index.plan(connection, harness.shard(), filter.orElseThrow());
        });
    }

    /** Every text row, decoded, by trigram. */
    private Map<Long, IdRuns> textRows() throws SQLException {
        return harness.database().read(connection -> {
            Map<Long, IdRuns> out = new TreeMap<>();
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery("SELECT gram, newest, body FROM "
                            + harness.database().tables().textSegment())) {
                while (rows.next()) {
                    TextRow row = TextRow.fromBytes(rows.getBytes(3));
                    assertEquals(row.segments().max(), rows.getLong(2), "newest is the row's largest id");
                    assertEquals(Map.of(), row.masks(), "segments of one unit keep no unit masks");
                    out.put(rows.getLong(1), row.segments());
                }
            }
            assertEquals(out.keySet(), new TextIndexRepository().read(connection, harness.database().sql(),
                    out.keySet()).keySet(), "the repository reads every row");
            return out;
        });
    }

    private static int worldId(EventStore on, SqliteHarness harness, String name) throws SQLException {
        Map<Integer, WorldKey> worlds = on.worlds(harness.shard(), List.of("survival"));
        return worlds.entrySet().stream().filter(entry -> entry.getValue().name().equals(name)).findFirst()
                .orElseThrow().getKey();
    }

    private static QueryResolver resolver() {
        return new QueryResolver(new DictionaryRepository(), new ActorRepository());
    }

    private static LookupQuery search(Set<String> names, Set<String> lore) {
        return new LookupQuery(new ServerScope.Local(), new Area.Everywhere(), TimeWindow.ALL, Set.of(), Set.of(),
                Set.of(), Set.of(), Set.of(), RollbackState.ANY, new ItemSearch(names, lore));
    }

    private static PendingEvent event(Random random, int i, long millis) {
        String world = random.nextBoolean() ? "world" : "nether";
        if (i == 700 || i == 3_100) {
            return itemEvent(millis, world, named("§6§lExcalibur", List.of("Legendary")));
        }
        if (i == 2_222) {
            byte[] shulker = item("minecraft:shulker_box", compound("minecraft:container", list(NbtTag.COMPOUND,
                    compound("slot", new NbtTag.NbtInt(0), "item", compound("id", str("minecraft:stick"),
                            "count", new NbtTag.NbtInt(1), "components", compound("minecraft:lore",
                                    list(NbtTag.STRING, str("{\"text\":\"Cursed by Herobrine\"}"))))))));
            return itemEvent(millis, world, shulker);
        }
        int roll = random.nextInt(10);
        Actor actor = Actor.player(new UUID(0, random.nextInt(6) + 1), "player" + random.nextInt(6));
        if (roll < 4) {
            long position = BlockPositions.pack(random.nextInt(80) - 40, 60 + random.nextInt(10),
                    random.nextInt(80) - 40);
            return new PendingEvent(EventIds.stamp(millis, 0), world, position, actor, Action.BLOCK_BREAK,
                    "minecraft:stone", "minecraft:air", 0, null);
        }
        if (roll == 4) {
            return new PendingEvent(EventIds.stamp(millis, 0), world, 0, actor, Action.CHAT, "", null, 0,
                    PayloadCodec.encode(new Payload.Text("selling Excalibur and an Iron Sword")));
        }
        String name = NAMES.get(random.nextInt(NAMES.size()));
        List<String> lore = random.nextInt(3) == 0 ? List.of("Soulbound") : List.of();
        return itemEvent(millis, world, named(name, lore));
    }

    private static PendingEvent itemEvent(long millis, String world, byte[] item) {
        Random random = new Random(millis);
        Actor actor = Actor.player(new UUID(0, (millis / STEP) % 6 + 1), "player" + (millis / STEP) % 6);
        long position = BlockPositions.pack(random.nextInt(80) - 40, 60 + random.nextInt(10), random.nextInt(80) - 40);
        Action action = random.nextBoolean() ? Action.CONTAINER_DEPOSIT : Action.CONTAINER_WITHDRAW;
        return new PendingEvent(EventIds.stamp(millis, 0), world, position, actor, action, "minecraft:diamond_sword",
                null, 1, PayloadCodec.encode(new Payload.Item(item)));
    }

    private static byte[] named(String name, List<String> lore) {
        List<NbtTag> lines = lore.stream().<NbtTag>map(line -> str("{\"text\":\"" + line + "\"}")).toList();
        return item("minecraft:diamond_sword", lore.isEmpty()
                ? compound("minecraft:custom_name", str(name))
                : compound("minecraft:custom_name", str(name), "minecraft:lore",
                        list(NbtTag.STRING, lines.toArray(NbtTag[]::new))));
    }

    /** Every id the query returns, read page by page with a keyset cursor. */
    private static List<Long> pages(EventStore eventStore, SqliteHarness on, LookupQuery query, boolean newestFirst)
            throws SQLException {
        List<Long> ids = new ArrayList<>();
        long cursor = 0;
        while (true) {
            List<StoredEvent> page = eventStore.find(on.shard(), query, ALL, cursor, 37, newestFirst);
            page.forEach(event -> ids.add(event.id()));
            if (page.size() < 37) {
                return ids;
            }
            cursor = page.getLast().id();
        }
    }
}
