package gg.moonrise.hawkeye.core.storage.benchmark;

import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.compound;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.item;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.list;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.str;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.core.queue.id.IdAssigner;
import gg.moonrise.hawkeye.core.repository.archive.CountingSegmentRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.ActorRepository;
import gg.moonrise.hawkeye.core.repository.dictionary.DictionaryRepository;
import gg.moonrise.hawkeye.core.repository.event.EventRepository;
import gg.moonrise.hawkeye.core.repository.index.SegmentIndexRepository;
import gg.moonrise.hawkeye.core.repository.index.TextIndexRepository;
import gg.moonrise.hawkeye.core.service.lookup.page.LookupPager;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.core.storage.archive.Archive;
import gg.moonrise.hawkeye.core.storage.archive.Archives;
import gg.moonrise.hawkeye.core.storage.archive.SegmentCache;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.event.QueryResolver;
import gg.moonrise.hawkeye.core.storage.index.PlaceIndex;
import gg.moonrise.hawkeye.core.storage.index.SegmentIndex;
import gg.moonrise.hawkeye.core.storage.index.TextIndex;
import gg.moonrise.hawkeye.core.storage.index.place.PlaceChunk;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.EventCount;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.nbt.NbtRoot;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/**
 * Opt-in benchmark of item searches ({@code name:}, {@code lore:}) over millions of item events on SQLite.
 * A month of container moves, drops and pickups of named items (a skewed pool of 1,500 names, one in ten a
 * per-letter gradient, lore from a pool with per-player and per-count lines, shulker boxes full of named items)
 * among block breaks, archived in segments of 262,144 like an import, with the last
 * {@link #HOT_EVENTS} left in the hot table. Rare needles are planted at known counts and checked exactly:
 * "Excalibur" (3 archived, 1 hot), the gradient "Frostmourne" (5), the lore "Cursed by Herobrine" inside a
 * shulker box (1).
 *
 * <p>Reports, per search: the first page of 10, opening a lookup (the page, then a count of at most
 * {@link LookupPager#ITEM_COUNT_SEGMENTS} segments) and the exact count, warm, median of repeats, with the segment
 * bodies each read; the same searches with the text index switched off (every segment a candidate, the build
 * without the index); the size of the index and the time to build it again for every segment (catch-up). Run with
 * {@code HAWKEYE_BENCH_ITEM_EVENTS=5000000 HAWKEYE_BENCH_DIR=<folder on disk>} (and {@code SQLITE_TMPDIR} off
 * {@code /tmp}); the report is {@code item-text-report.json} in that folder, progress goes to
 * {@code item-text-progress.log}. The database is kept, and {@code HAWKEYE_BENCH_REUSE=1} measures it again
 * without writing.
 */
@Slf4j
@Order(1)
public class ItemTextBenchmark {

    private static final long START = EventIds.EPOCH_MILLIS + Duration.ofDays(600).toMillis();
    private static final long SPAN = Duration.ofDays(30).toMillis();
    private static final int SEGMENT = 262_144;
    private static final int HOT_EVENTS = 100_000;
    private static final int WRITER_BATCH = 2_000;
    private static final int PAGE = 10;
    private static final int OPEN_COUNT_SEGMENTS = LookupPager.ITEM_COUNT_SEGMENTS;
    private static final ShardScope ALL = new ShardScope.All();
    private static final long SEED = 12_08;
    private static final List<String> ADJECTIVES = List.of("Ancient", "Blazing", "Cursed", "Divine", "Eternal",
            "Frozen", "Gilded", "Hollow", "Iron", "Jade", "Keen", "Lunar", "Mystic", "Noble", "Obsidian", "Phantom",
            "Quiet", "Royal", "Shadow", "Thunder", "Umbral", "Vile", "Wicked", "Young", "Zealous", "Crimson",
            "Emerald", "Storm", "Void", "Golden");
    private static final List<String> NOUNS = List.of("Blade", "Pickaxe", "Shovel", "Axe", "Hoe", "Helmet",
            "Chestplate", "Leggings", "Boots", "Bow", "Crossbow", "Trident", "Shield", "Rod", "Apple", "Totem", "Wand",
            "Staff", "Key", "Coin", "Gem", "Relic", "Charm", "Scroll", "Tome", "Lantern", "Compass", "Map", "Horn",
            "Elytra", "Mace", "Dagger", "Spear", "Hammer", "Sickle", "Shears", "Bucket", "Bottle", "Ingot", "Shard",
            "Feather", "Bone", "Pearl", "Rune", "Sigil", "Crown", "Ring", "Amulet", "Cloak", "Banner");
    private static final List<String> LORE = List.of("Soulbound", "Unbreakable", "Event reward", "Season 4",
            "Vote crate", "Rare drop", "Legendary", "Mythic", "Do not sell", "Untradeable");

    private Path folder;

    @Test
    public void searchesOverMillionsOfItemEvents() throws IOException, SQLException {
        String configured = System.getenv("HAWKEYE_BENCH_ITEM_EVENTS");
        String directory = System.getenv("HAWKEYE_BENCH_DIR");
        assumeTrue(configured != null && !configured.isBlank() && directory != null && !directory.isBlank(),
                "HAWKEYE_BENCH_ITEM_EVENTS and HAWKEYE_BENCH_DIR are not set");
        long events = Long.parseLong(configured.replace("_", ""));
        folder = Path.of(directory);
        Files.createDirectories(folder);
        Path databaseFolder = folder.resolve("item-text");
        boolean reuse = "1".equals(System.getenv("HAWKEYE_BENCH_REUSE")) && Files.exists(databaseFolder);
        if (!reuse) {
            deleteFolder(databaseFolder);
            Files.createDirectories(databaseFolder);
            Files.deleteIfExists(folder.resolve("item-text-progress.log"));
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("events", events);
        CountingSegmentRepository segments = new CountingSegmentRepository();
        SegmentCache cache = new SegmentCache();
        SegmentIndex index = Archives.index(segments, cache, PlaceIndex.BUSY_SEGMENTS, PlaceChunk.EXACT_SEGMENTS);
        Archive archive = new Archive(new EventRepository(), segments, cache, index);
        EventStore store = new EventStore(new EventRepository(), new QueryResolver(new DictionaryRepository(),
                new ActorRepository()), archive);
        try (SqliteHarness harness = SqliteHarness.open(databaseFolder)) {
            if (!reuse) {
                report.put("write", write(store, harness, events));
            }
            Database database = harness.database();
            report.put("storage", storage(database));
            Map<String, Object> searches = new LinkedHashMap<>();
            for (Map.Entry<String, LookupQuery> search : searches().entrySet()) {
                searches.put(search.getKey(), measure(store, harness, segments, search.getValue(), true));
                progress("indexed " + search.getKey() + ": " + searches.get(search.getKey()));
            }
            report.put("indexed", searches);
            checkPlanted(store, harness);

            TextIndex texts = new TextIndex(new TextIndexRepository(), new SegmentIndexRepository(), segments, cache);
            forgetTextIndex(database);
            Map<String, Object> unindexed = new LinkedHashMap<>();
            for (String name : List.of("rare name", "gradient name", "lore in a shulker box", "absent name",
                    "common name")) {
                unindexed.put(name, measure(store, harness, segments, searches().get(name), false));
                progress("without the index " + name + ": " + unindexed.get(name));
            }
            report.put("withoutTextIndex", unindexed);
            checkPlanted(store, harness);

            long began = System.nanoTime();
            int indexed = 0;
            int step;
            while ((step = texts.catchUp(harness.shard(), TextIndex.CATCH_UP_BATCH)) > 0) {
                indexed += step;
            }
            double seconds = seconds(began);
            report.put("textCatchUp", Map.of("segments", indexed, "seconds", seconds,
                    "millisPerSegment", indexed == 0 ? 0 : seconds * 1000 / indexed));
            progress("text catch-up: " + indexed + " segments in " + seconds + " s");
            report.put("storageAfterCatchUp", storage(database));
            checkPlanted(store, harness);
        }
        Files.writeString(folder.resolve("item-text-report.json"), json(report), StandardCharsets.UTF_8);
        progress("done");
    }

    /** The searches measured, by label. */
    private static @NotNull Map<String, LookupQuery> searches() {
        Map<String, LookupQuery> out = new LinkedHashMap<>();
        out.put("rare name", search(Set.of("excalibur"), Set.of()));
        out.put("gradient name", search(Set.of("frostmourne"), Set.of()));
        out.put("lore in a shulker box", search(Set.of(), Set.of("herobrine")));
        out.put("absent name", search(Set.of("nothing like it"), Set.of()));
        out.put("common name", search(Set.of(ADJECTIVES.getFirst() + " " + NOUNS.getFirst()), Set.of()));
        out.put("mid name", search(Set.of(ADJECTIVES.get(14) + " " + NOUNS.get(30)), Set.of()));
        out.put("word in many names", search(Set.of("blade"), Set.of()));
        out.put("lore of one player", search(Set.of(), Set.of("crafted by player137")));
        out.put("name and lore", search(Set.of("pickaxe"), Set.of("soulbound")));
        out.put("short needle (not indexed)", search(Set.of("zz"), Set.of()));
        return out;
    }

    /** The planted needles are found exactly, hot and archived. */
    private static void checkPlanted(@NotNull EventStore store, @NotNull SqliteHarness harness) throws SQLException {
        assertEquals(4, store.count(harness.shard(), searches().get("rare name"), ALL));
        assertEquals(5, store.count(harness.shard(), searches().get("gradient name"), ALL));
        assertEquals(1, store.count(harness.shard(), searches().get("lore in a shulker box"), ALL));
        assertEquals(0, store.count(harness.shard(), searches().get("absent name"), ALL));
    }

    private @NotNull Map<String, Object> write(@NotNull EventStore store, @NotNull SqliteHarness harness, long events)
            throws SQLException, IOException {
        ServerNode node = harness.register("survival", "survival");
        Generator generator = new Generator(events);
        IdAssigner ids = new IdAssigner();
        List<PendingEvent> numbered = new ArrayList<>();
        long archivedEvents = events - HOT_EVENTS;
        long archived = 0;
        long hot = 0;
        long began = System.nanoTime();
        long archiveNanos = 0;
        try (ExecutorService pack = Executors.newFixedThreadPool(3)) {
            for (long made = 0; made < events; ) {
                int size = (int) Math.min(WRITER_BATCH, events - made);
                List<PendingEvent> batch = new ArrayList<>(size);
                for (int i = 0; i < size; i++) {
                    batch.add(generator.next());
                }
                made += size;
                ids.add(batch);
                numbered.addAll(ids.take(batch.getLast().epochMillis(), made >= events));
                while (archived < archivedEvents && numbered.size() >= Math.min(SEGMENT, archivedEvents - archived)) {
                    int take = (int) Math.min(SEGMENT, archivedEvents - archived);
                    long pass = System.nanoTime();
                    store.writeArchived(harness.shard(), node, "survival", List.copyOf(numbered.subList(0, take)),
                            pack);
                    archiveNanos += System.nanoTime() - pass;
                    numbered.subList(0, take).clear();
                    archived += take;
                    progress(String.format("%,d archived", archived));
                }
                if (archived >= archivedEvents && !numbered.isEmpty()) {
                    store.write(harness.shard(), node, "survival", numbered);
                    hot += numbered.size();
                    numbered.clear();
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("archived", archived);
        result.put("hot", hot);
        result.put("itemEvents", generator.itemEvents);
        result.put("itemsWithText", generator.items);
        result.put("totalSeconds", seconds(began));
        result.put("archiveSeconds", archiveNanos / 1e9);
        result.put("archivedPerSecond", archived / (archiveNanos / 1e9));
        return result;
    }

    /** Page, open and exact count, warm, median of repeats, with the segment bodies each read. */
    private static @NotNull Map<String, Object> measure(@NotNull EventStore store, @NotNull SqliteHarness harness,
            @NotNull CountingSegmentRepository segments, @NotNull LookupQuery query, boolean indexed)
            throws SQLException {
        Map<String, Object> result = new LinkedHashMap<>();
        store.find(harness.shard(), query, ALL, 0, PAGE, true);
        segments.takeBodyReads();
        int found = store.find(harness.shard(), query, ALL, 0, PAGE, true).size();
        result.put("pageEvents", found);
        result.put("pageSegmentsRead", new HashSet<>(segments.takeBodyReads()).size());
        long exactStart = System.nanoTime();
        EventCount exact = store.count(harness.shard(), query, ALL, Archive.ALL_SEGMENTS);
        double firstCount = (System.nanoTime() - exactStart) / 1e6;
        result.put("count", exact.total());
        result.put("countSegmentsRead", new HashSet<>(segments.takeBodyReads()).size());
        int repeats = BenchResults.rounds(firstCount < 300 ? 15 : 3);
        result.put("pageMillis", median(repeats, () -> store.find(harness.shard(), query, ALL, 0, PAGE, true)));
        result.put("openMillis", median(repeats, () -> {
            store.find(harness.shard(), query, ALL, 0, PAGE, true);
            store.count(harness.shard(), query, ALL, OPEN_COUNT_SEGMENTS);
        }));
        result.put("exactCountMillis", median(repeats, () -> store.count(harness.shard(), query, ALL,
                Archive.ALL_SEGMENTS)));
        result.put("textIndex", indexed);
        segments.takeBodyReads();
        return result;
    }

    /** Switches the text index off: every segment counts as not indexed, so every one is a candidate. */
    private static void forgetTextIndex(@NotNull Database database) throws SQLException {
        database.transaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("DELETE FROM " + database.tables().textSegment());
                statement.execute("UPDATE " + database.tables().segmentIndex() + " SET indexed_from = (SELECT "
                        + "COALESCE(MAX(id), 0) + 1 FROM " + database.tables().segment() + ") WHERE id = 2");
            }
            return null;
        });
    }

    private static @NotNull Map<String, Object> storage(@NotNull Database database) throws SQLException {
        Map<String, Object> result = new LinkedHashMap<>();
        String text = database.tables().textSegment();
        result.put("segments", count(database, "SELECT COUNT(*) FROM " + database.tables().segment()));
        result.put("archivedEvents", count(database, "SELECT COALESCE(SUM(events), 0) FROM "
                + database.tables().segment()));
        result.put("hotEvents", count(database, "SELECT COUNT(*) FROM " + database.tables().event()));
        result.put("segmentBodyBytes", count(database, "SELECT COALESCE(SUM(LENGTH(body)), 0) FROM "
                + database.tables().segment()));
        result.put("textRows", count(database, "SELECT COUNT(*) FROM " + text));
        result.put("textBodyBytes", count(database, "SELECT COALESCE(SUM(LENGTH(body)), 0) FROM " + text));
        result.put("textLargestRow", count(database, "SELECT COALESCE(MAX(LENGTH(body)), 0) FROM " + text));
        try {
            result.put("textPageBytes", count(database, "SELECT COALESCE(SUM(pgsize), 0) FROM dbstat WHERE name IN ('"
                    + text + "', '" + text + "_newest')"));
            result.put("filePageBytes", count(database, "SELECT COALESCE(SUM(pgsize), 0) FROM dbstat"));
        } catch (SQLException e) {
            log.warn("dbstat is not available", e);
        }
        return result;
    }

    private static @NotNull LookupQuery search(@NotNull Set<String> names, @NotNull Set<String> lore) {
        return new LookupQuery(new ServerScope.Local(), new Area.Everywhere(), TimeWindow.ALL, Set.of(), Set.of(),
                Set.of(), Set.of(), Set.of(), RollbackState.ANY, new ItemSearch(names, lore));
    }

    /** The event stream: item moves of named items among block breaks, with the planted needles. */
    private static final class Generator {

        private final Random random = new Random(SEED);
        private final long events;
        private final double gap;
        private final Set<Long> excalibur;
        private final Set<Long> frostmourne;
        private final long herobrine;
        private long index;
        private long itemEvents;
        private long items;
        private long lastMillis = -1;
        private int sequence;

        private Generator(long events) {
            this.events = events;
            this.gap = SPAN / (double) events;
            long archived = events - HOT_EVENTS;
            this.excalibur = Set.of(archived / 7, archived / 2, archived - archived / 5, events - HOT_EVENTS / 2);
            this.frostmourne = Set.of(archived / 9, archived / 3 + 1, archived / 2 + 7, archived - 3, archived * 5 / 8);
            this.herobrine = archived * 3 / 4;
        }

        private @NotNull PendingEvent next() {
            long i = index++;
            long millis = START + (long) (i * gap);
            sequence = millis == lastMillis ? sequence + 1 : 0;
            lastMillis = millis;
            long stamp = EventIds.stamp(millis, sequence);
            int player = (int) Math.min(499, Math.abs(random.nextGaussian()) * 120);
            Actor actor = Actor.player(new UUID(7, player), "player" + player);
            String world = random.nextInt(10) < 7 ? "world" : random.nextBoolean() ? "world_nether" : "world_the_end";
            long position = BlockPositions.pack(random.nextInt(4_000) - 2_000, 40 + random.nextInt(60),
                    random.nextInt(4_000) - 2_000);
            byte[] planted = planted(i, player);
            if (planted == null && random.nextInt(10) < 3) {
                return new PendingEvent(stamp, world, position, actor, Action.BLOCK_BREAK, "minecraft:stone",
                        "minecraft:air", 0, null);
            }
            itemEvents++;
            byte[] nbt = planted != null ? planted : random.nextInt(50) == 0 ? shulker(player) : namedItem(player);
            Action action = switch (random.nextInt(4)) {
                case 0 -> Action.CONTAINER_DEPOSIT;
                case 1 -> Action.CONTAINER_WITHDRAW;
                case 2 -> Action.ITEM_DROP;
                default -> Action.ITEM_PICKUP;
            };
            return new PendingEvent(stamp, world, position, actor, action, "minecraft:diamond_sword", null, 1,
                    PayloadCodec.encode(new Payload.Item(nbt)));
        }

        private byte @Nullable [] planted(long i, int player) {
            if (excalibur.contains(i)) {
                return named("§6§lExcalibur", List.of("Legendary"), false);
            }
            if (frostmourne.contains(i)) {
                return named("Frostmourne", List.of("Crafted by player" + player), true);
            }
            if (i == herobrine) {
                return item("minecraft:shulker_box", compound("minecraft:container", list(NbtTag.COMPOUND,
                        slot(0, named("Old Stick", List.of("Cursed by Herobrine"), false)))));
            }
            return null;
        }

        /** A name from the pool, skewed so a few names are everywhere and most are rare. */
        private byte @NotNull [] namedItem(int player) {
            items++;
            double skew = Math.pow(random.nextDouble(), 3);
            int pick = (int) (skew * ADJECTIVES.size() * NOUNS.size());
            String name = ADJECTIVES.get(pick % ADJECTIVES.size()) + " " + NOUNS.get(pick / ADJECTIVES.size());
            List<String> lore = new ArrayList<>();
            int lines = random.nextInt(4);
            for (int line = 0; line < lines; line++) {
                lore.add(switch (random.nextInt(3)) {
                    case 0 -> LORE.get(random.nextInt(LORE.size()));
                    case 1 -> "Crafted by player" + player;
                    default -> "Kills: " + random.nextInt(500);
                });
            }
            return named(name, lore, random.nextInt(10) == 0);
        }

        private byte @NotNull [] shulker(int player) {
            int count = 3 + random.nextInt(6);
            NbtTag[] slots = new NbtTag[count];
            for (int i = 0; i < count; i++) {
                slots[i] = slot(i, namedItem(player));
            }
            items++;
            return item("minecraft:shulker_box", compound("minecraft:custom_name", str("Storage"),
                    "minecraft:container", list(NbtTag.COMPOUND, slots)));
        }

        /** A shulker box slot holding an item, from that item's NBT root. */
        private static @NotNull NbtTag slot(int index, byte @NotNull [] nbt) {
            return compound("slot", new NbtTag.NbtInt(index), "item",
                    NbtRoot.read(nbt).compound());
        }

        /** An item with a name (as 1.21.1's JSON string, or a per-letter gradient) and lore lines. */
        private static byte @NotNull [] named(@NotNull String name, @NotNull List<String> lore, boolean gradient) {
            NbtTag customName;
            if (gradient) {
                NbtTag[] letters = new NbtTag[name.length()];
                for (int i = 0; i < letters.length; i++) {
                    letters[i] = compound("text", str(String.valueOf(name.charAt(i))), "color",
                            str(String.format("#%06x", 0x3366ff + i * 0x0f0f)));
                }
                customName = compound("text", str(""), "extra", list(NbtTag.COMPOUND, letters));
            } else {
                customName = str("{\"text\":\"" + name + "\",\"italic\":false}");
            }
            NbtTag[] lines = lore.stream().map(line -> str("{\"text\":\"" + line + "\"}")).toArray(NbtTag[]::new);
            return item("minecraft:diamond_sword", lore.isEmpty()
                    ? compound("minecraft:custom_name", customName)
                    : compound("minecraft:custom_name", customName, "minecraft:lore", list(NbtTag.STRING, lines)));
        }
    }

    private static double median(int repeats, @NotNull Work work) throws SQLException {
        double[] times = new double[repeats];
        for (int i = 0; i < repeats; i++) {
            long began = System.nanoTime();
            work.run();
            times[i] = (System.nanoTime() - began) / 1e6;
        }
        Arrays.sort(times);
        return Math.round(times[repeats / 2] * 100) / 100.0;
    }

    /** Timed work. */
    @FunctionalInterface
    private interface Work {
        void run() throws SQLException;
    }

    private static long count(@NotNull Database database, @NotNull String sql) throws SQLException {
        return database.read(connection -> {
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
                rows.next();
                return rows.getLong(1);
            }
        });
    }

    private static double seconds(long beganNanos) {
        return Math.round((System.nanoTime() - beganNanos) / 1e7) / 100.0;
    }

    private void progress(@NotNull String line) throws IOException {
        log.warn("{}", line);
        Files.writeString(folder.resolve("item-text-progress.log"), line + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static void deleteFolder(@NotNull Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(path)) {
            for (Path file : walk.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
                Files.delete(file);
            }
        }
    }

    /** A small JSON writer for nested maps, lists, numbers, booleans and strings. */
    private static @NotNull String json(@NotNull Object value) {
        return switch (value) {
            case Map<?, ?> map -> map.entrySet().stream()
                    .map(entry -> "\"" + entry.getKey() + "\": " + json(entry.getValue()))
                    .collect(Collectors.joining(",\n", "{\n", "\n}"));
            case List<?> items -> items.stream().map(ItemTextBenchmark::json).collect(Collectors.joining(", ", "[", "]"));
            case String text -> "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
            default -> String.valueOf(value);
        };
    }
}
