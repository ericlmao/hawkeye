package gg.moonrise.hawkeye.util.codec;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.LookupOrder;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TextSearch;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import gg.moonrise.hawkeye.util.text.BoundedPattern;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;

/**
 * A text form of a {@link LookupQuery} for a network job row: one {@code key=value} per line, values
 * URL-encoded. Absolute times are kept, so the target applies exactly the window the issuer asked for.
 * The server scope is not stored: a job always runs on its target server. Versioned: {@code v=1}, or
 * {@code v=2} when the query has an item search by name or lore ({@code n=}, {@code l=}), so a server built before
 * item searches refuses the job instead of running it without the search (a rollback of everything). Jobs in a
 * zoned scope use {@code v=3} with the ownership map ({@code zones=}) so incompatible targets fail closed. A query
 * with a filter added later (enchantments {@code en=}, custom data {@code d=}, custom metadata {@code c=}, a text
 * search {@code tx=}/{@code tp=}, container types {@code ct=}) uses {@code v=4}, zoned or not, so a server built
 * before those filters refuses it the same way. Several worlds ({@code area=worlds:a,b}) need no new version: a
 * server built before them refuses the unknown area. Action exclusions, coordinates, chunk radii and selections need
 * none either: they arrive as an action set and a box. The listing order is not stored.
 */
public final class QueryCodec {

    private static final String VERSION = "1";
    private static final String ITEMS_VERSION = "2";
    private static final String ZONED_VERSION = "3";
    private static final String FILTERS_VERSION = "4";

    private QueryCodec() {
    }

    /**
     * Encodes a query.
     *
     * @param query the query
     * @return the text
     */
    public static @NotNull String encode(@NotNull LookupQuery query) {
        return encode(query, "");
    }

    /** Version 3 (or 4) binds a zoned job to its dispatch-time ownership rules. Old readers reject it. */
    public static @NotNull String encode(@NotNull LookupQuery query, @NotNull String ownership) {
        StringJoiner out = new StringJoiner("\n");
        String version = version(query, ownership);
        out.add("v=" + version);
        if (!ownership.isEmpty()) {
            out.add("zones=" + escape(ownership));
        }
        out.add("from=" + query.time().fromMillis());
        out.add("to=" + query.time().toMillis());
        out.add("area=" + area(query.area()));
        out.add("u=" + list(query.actors()));
        out.add("eu=" + list(query.excludedActors()));
        out.add("a=" + query.actions().stream().map(action -> Integer.toString(action.code()))
                .sorted().collect(Collectors.joining(",")));
        out.add("i=" + list(query.includedTypes()));
        out.add("ei=" + list(query.excludedTypes()));
        out.add("state=" + query.rollbackState().name());
        if (!query.items().isEmpty()) {
            out.add("n=" + list(query.items().names()));
            out.add("l=" + list(query.items().lore()));
        }
        if (FILTERS_VERSION.equals(version)) {
            out.add("en=" + list(query.items().enchantments().stream().map(enchantment -> enchantment.key() + ";"
                    + enchantment.minLevel() + ";" + enchantment.maxLevel()).toList()));
            out.add("d=" + list(query.items().data()));
            out.add("c=" + query.items().custom().name());
            out.add("tx=" + list(query.text().needles()));
            out.add("tp=" + escape(query.text().pattern()));
            out.add("ct=" + list(query.containers()));
        }
        return out.toString();
    }

    private static @NotNull String version(@NotNull LookupQuery query, @NotNull String ownership) {
        if (query.items().needsDetail() || !query.text().isEmpty() || !query.containers().isEmpty()) {
            return FILTERS_VERSION;
        }
        if (!ownership.isEmpty()) {
            return ZONED_VERSION;
        }
        return query.items().isEmpty() ? VERSION : ITEMS_VERSION;
    }

    /**
     * Decodes what {@link #encode} wrote, as a query on the local server.
     *
     * @param text the text
     * @return the query
     * @throws CodecException when the text is not a valid encoded query
     */
    public static @NotNull LookupQuery decode(@NotNull String text) {
        return decode(text, "");
    }

    /** A queued operation must never expand to other zones after a restart or a config mismatch. */
    public static @NotNull LookupQuery decode(@NotNull String text, @NotNull String ownership) {
        Map<String, String> fields = new HashMap<>();
        for (String line : text.split("\n")) {
            int equals = line.indexOf('=');
            if (equals > 0) {
                fields.put(line.substring(0, equals), line.substring(equals + 1));
            }
        }
        String version = fields.get("v");
        if (!VERSION.equals(version) && !ITEMS_VERSION.equals(version) && !ZONED_VERSION.equals(version)
                && !FILTERS_VERSION.equals(version)) {
            throw new CodecException("unsupported query version " + version);
        }
        boolean zoned = fields.containsKey("zones");
        // A zoned job runs only where the ownership map is the same; an unzoned one never on a zoned target.
        if ((ZONED_VERSION.equals(version) && !zoned) || zoned == ownership.isEmpty()
                || (zoned && !escape(ownership).equals(fields.get("zones")))) {
            throw new CodecException("zone ownership differs between issuer and target");
        }
        try {
            TimeWindow time = new TimeWindow(Long.parseLong(require(fields, "from")),
                    Long.parseLong(require(fields, "to")));
            Set<Action> actions = Arrays.stream(require(fields, "a").split(","))
                    .filter(code -> !code.isEmpty())
                    .map(code -> Action.byCode(Integer.parseInt(code))
                            .orElseThrow(() -> new CodecException("unknown action " + code)))
                    .collect(Collectors.toSet());
            boolean filters = FILTERS_VERSION.equals(version);
            ItemSearch items = new ItemSearch(set(fields.getOrDefault("n", "")), set(fields.getOrDefault("l", "")),
                    filters ? enchantments(require(fields, "en")) : Set.of(),
                    filters ? set(require(fields, "d")) : Set.of(),
                    filters ? ItemSearch.Custom.valueOf(require(fields, "c")) : ItemSearch.Custom.ANY);
            String pattern = filters ? URLDecoder.decode(require(fields, "tp"), StandardCharsets.UTF_8) : "";
            if (!pattern.isEmpty() && BoundedPattern.problem(pattern).isPresent()) {
                throw new CodecException("invalid text pattern " + pattern);
            }
            TextSearch search = filters ? new TextSearch(set(require(fields, "tx")), pattern) : TextSearch.NONE;
            return new LookupQuery(new ServerScope.Local(), area(require(fields, "area")), time,
                    set(require(fields, "u")), set(require(fields, "eu")), actions, set(require(fields, "i")),
                    set(require(fields, "ei")), RollbackState.valueOf(require(fields, "state")), items, search,
                    filters ? set(require(fields, "ct")) : Set.of(), LookupOrder.NEWEST_FIRST);
        } catch (IllegalArgumentException e) {
            throw new CodecException("corrupt query: " + e.getMessage(), e);
        }
    }

    private static @NotNull Set<ItemSearch.Enchantment> enchantments(@NotNull String text) {
        return set(text).stream().map(entry -> {
            String[] parts = entry.split(";");
            if (parts.length != 3) {
                throw new CodecException("corrupt enchantment " + entry);
            }
            return new ItemSearch.Enchantment(parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        }).collect(Collectors.toSet());
    }

    private static @NotNull String area(@NotNull Area area) {
        return switch (area) {
            case Area.Everywhere everywhere -> "everywhere";
            case Area.World world -> "world:" + escape(world.world());
            case Area.Worlds worlds -> "worlds:" + list(worlds.worlds());
            case Area.Box box -> "box:" + escape(box.world()) + ":" + box.minX() + ":" + box.minY() + ":" + box.minZ()
                    + ":" + box.maxX() + ":" + box.maxY() + ":" + box.maxZ();
            case Area.Block block -> "block:" + escape(block.world()) + ":" + block.x() + ":" + block.y() + ":"
                    + block.z();
            // Only the inspector asks for one, on its own server; as a box every build can read it.
            case Area.DoubleChest chest -> area(new Area.Box(chest.first().world(), chest.first().x(),
                    chest.first().y(), chest.first().z(), chest.second().x(), chest.second().y(),
                    chest.second().z()));
        };
    }

    private static @NotNull Area area(@NotNull String text) {
        String[] parts = text.split(":");
        return switch (parts[0]) {
            case "everywhere" -> new Area.Everywhere();
            case "world" -> new Area.World(unescape(parts, 1));
            case "worlds" -> new Area.Worlds(set(parts.length > 1 ? parts[1] : ""));
            case "box" -> new Area.Box(unescape(parts, 1), integer(parts, 2), integer(parts, 3), integer(parts, 4),
                    integer(parts, 5), integer(parts, 6), integer(parts, 7));
            case "block" -> new Area.Block(unescape(parts, 1), integer(parts, 2), integer(parts, 3), integer(parts, 4));
            default -> throw new CodecException("unknown area " + parts[0]);
        };
    }

    private static @NotNull String list(@NotNull Collection<String> values) {
        return values.stream().sorted().map(QueryCodec::escape).collect(Collectors.joining(","));
    }

    private static @NotNull Set<String> set(@NotNull String text) {
        return Arrays.stream(text.split(",")).filter(value -> !value.isEmpty())
                .map(value -> URLDecoder.decode(value, StandardCharsets.UTF_8)).collect(Collectors.toSet());
    }

    private static @NotNull String escape(@NotNull String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static @NotNull String unescape(@NotNull String[] parts, int index) {
        if (index >= parts.length) {
            throw new CodecException("area is missing part " + index);
        }
        return URLDecoder.decode(parts[index], StandardCharsets.UTF_8);
    }

    private static int integer(@NotNull String[] parts, int index) {
        if (index >= parts.length) {
            throw new CodecException("area is missing part " + index);
        }
        return Integer.parseInt(parts[index]);
    }

    private static @NotNull String require(@NotNull Map<String, String> fields, @NotNull String key) {
        String value = fields.get(key);
        if (value == null) {
            throw new CodecException("query is missing " + key);
        }
        return value;
    }
}
