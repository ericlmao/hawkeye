package gg.moonrise.hawkeye.core.service.query.syntax;

import gg.moonrise.hawkeye.config.file.ServerSettings;
import gg.moonrise.hawkeye.core.service.query.catalog.TypeCatalog;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.query.ItemSearch;
import gg.moonrise.hawkeye.entity.query.TextSearch;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.text.BoundedPattern;
import gg.moonrise.hawkeye.util.text.Durations;
import gg.moonrise.hawkeye.util.text.SearchText;
import gg.moonrise.moss.spring.SpringComponent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Parses the parameter list shared by lookup, rollback, restore and purge. The syntax follows
 * CoreProtect's so staff can switch without relearning:
 * <pre>
 *   u:Alex,#tnt       who (players by name, sources with #)
 *   t:2h | t:1h-3d    how far back, or between two ages
 *   r:10 | r:10x5 | r:#world_nether | r:all (or r:#global)
 *   w:world,world_nether   only these worlds
 *   a:-block,+container
 *   i:diamond_ore     only these blocks, items or entities
 *   e:stone,Steve     except these types or actors
 *   s:survival | s:#network
 *   name:excalibur    items whose name contains the text (any case, without colours)
 *   lore:"soulbound"  items with a lore line containing the text
 *   ench:sharpness=5  items with an enchantment (any level, =N, >=N or <=N)
 *   data:mmoitems     items whose custom data holds the text
 *   custom:yes | no   items with or without custom metadata
 *   text:"free op" | text:/(spam|scam)/   chat and commands containing the text, or matching the pattern
 *   ct:chest,barrel   container transactions at these container blocks
 *   at:100,64,-20 | r:10@100,64,-20 | box:0,60,0,40,90,40 | cr:2 | #worldedit
 *   a:!chat           every action but these
 *   #preview #count #oldest
 * </pre>
 * Prefixes are case-insensitive and have long forms ({@code user:}, {@code time:}, {@code radius:},
 * {@code action:}, {@code include:}, {@code exclude:}, {@code server:}, {@code world:}). Double quotes keep spaces and
 * commas inside one {@code name:} or {@code lore:} value ({@code name:"king's blade"}); outside quotes a
 * comma separates values, any of which may match.
 */
@SpringComponent
@RequiredArgsConstructor
public final class QuerySyntax {

    /** The parameter prefixes, short form first, for suggestions. */
    public static final List<String> PREFIXES = Arrays.stream(QueryPrefix.values()).map(QueryPrefix::token).toList();

    /** The {@code r:} value for every world; CoreProtect's {@code #global} means the same. */
    public static final String EVERYWHERE = "all";

    /**
     * A player name as stored: at most 16 characters, which Floodgate keeps to as well. Its prefix for Bedrock
     * players is the server's choice ({@code .} by default, {@code *}, {@code +}, ...), so only what the syntax uses
     * is refused: whitespace, commas, quotes, colons, a leading {@code #}, and a {@code *} anywhere but in front, which is a
     * wildcard someone expected and not a name.
     */
    private static final Pattern PLAYER_NAME = Pattern.compile("(?!#)(?=.{1,16}$)\\**[^\\s\":*]+");
    /** A name without signs, which is never taken for a mistyped type. */
    private static final Pattern PLAIN_NAME = Pattern.compile("[a-z0-9_.]+");
    private static final Pattern SIGNS = Pattern.compile("[^\\p{L}\\p{N}_]+");
    private static final Pattern LEADING_SIGNS = Pattern.compile("^" + SIGNS.pattern());
    private static final Pattern RADIUS = Pattern.compile("(\\d{1,7})(?:x(\\d{1,4}))?(?:@(.*))?");
    private static final Pattern COORDINATE = Pattern.compile("[+-]?\\d{1,8}");
    private static final Pattern CHUNK_RADIUS = Pattern.compile("\\d{1,5}");
    private static final Pattern ENCHANTMENT = Pattern.compile(
            "([a-z0-9_.\\-]+(?::[a-z0-9_./\\-]+)?)(?:(=|>=|<=)(\\d{1,3}))?");

    private final @NotNull TypeCatalog typeCatalog;

    /**
     * Parses a parameter list.
     *
     * @param input the text after the subcommand, e.g. {@code u:Alex t:2h}
     * @return the parameters, or the first invalid token
     */
    public @NotNull ParseResult parse(@NotNull String input) {
        Builder builder = new Builder();
        for (String token : tokens(input)) {
            if (token.isEmpty()) {
                continue;
            }
            Optional<QueryError> error = builder.accept(token);
            if (error.isPresent()) {
                return new ParseResult.Invalid(error.get());
            }
        }
        Optional<QueryError> conflict = builder.conflict();
        if (conflict.isPresent()) {
            return new ParseResult.Invalid(conflict.get());
        }
        return new ParseResult.Parsed(builder.build());
    }

    private final class Builder {

        private final Set<String> actors = new HashSet<>();
        private final Set<String> excludedActors = new HashSet<>();
        private final Set<Action> actions = EnumSet.noneOf(Action.class);
        private final Set<String> includedTypes = new HashSet<>();
        private final Set<String> excludedTypes = new HashSet<>();
        private final Set<QueryFlag> flags = EnumSet.noneOf(QueryFlag.class);
        private final Set<String> names = new HashSet<>();
        private final Set<String> lore = new HashSet<>();
        private final Set<String> worlds = new HashSet<>();
        private final Set<Action> excludedActions = EnumSet.noneOf(Action.class);
        private final Set<ItemSearch.Enchantment> enchantments = new HashSet<>();
        private final Set<String> data = new HashSet<>();
        private final Set<String> textNeedles = new HashSet<>();
        private final List<String> patterns = new ArrayList<>();
        private final Set<String> containers = new HashSet<>();
        private ItemSearch.Custom custom = ItemSearch.Custom.ANY;
        private QueryParameters.TimeSpec time = new QueryParameters.TimeSpec.Any();
        private QueryParameters.RadiusSpec radius = new QueryParameters.RadiusSpec.Unspecified();
        /** The prefix that set {@link #radius} ({@code r}, {@code box}, {@code cr}), or {@code null}. */
        private @Nullable String areaBy;
        private @Nullable QueryParameters.Coordinates anchor;
        /** The prefix that set {@link #anchor} ({@code r} or {@code at}), or {@code null}. */
        private @Nullable String anchorBy;
        private QueryParameters.ServerSpec servers = new QueryParameters.ServerSpec.Local();

        private @NotNull Optional<QueryError> accept(@NotNull String token) {
            Optional<QueryFlag> flag = QueryFlag.of(token);
            if (flag.isPresent()) {
                flags.add(flag.get());
                return Optional.empty();
            }
            int colon = token.indexOf(':');
            if (colon <= 0) {
                return error(QueryError.Kind.UNKNOWN_PARAMETER, token);
            }
            Optional<QueryPrefix> prefix = QueryPrefix.of(token.substring(0, colon));
            String value = token.substring(colon + 1);
            List<String> values = values(value);
            if (values.isEmpty()) {
                return error(QueryError.Kind.EMPTY_VALUE, token);
            }
            if (prefix.isEmpty()) {
                return error(QueryError.Kind.UNKNOWN_PARAMETER, token);
            }
            return switch (prefix.get()) {
                case USER -> actors(values);
                case TIME -> time(value);
                case RADIUS -> radius(value);
                case ACTION -> actions(values);
                case INCLUDE -> includes(values);
                case EXCLUDE -> excludes(values);
                case SERVER -> servers(values);
                case NAME -> texts(value, names);
                case LORE -> texts(value, lore);
                case WORLD -> worlds(values);
                case TEXT -> text(value);
                case ENCHANT -> enchantments(values);
                case DATA -> texts(value, data);
                case CUSTOM -> custom(value);
                case CONTAINER -> containers(values);
                case AT -> anchor("at", value);
                case BOX -> box(value);
                case CHUNKS -> chunks(value);
            };
        }

        private @NotNull Optional<QueryError> actors(@NotNull List<String> values) {
            for (String value : values) {
                Optional<String> actor = actor(value);
                if (actor.isEmpty()) {
                    return error(QueryError.Kind.INVALID_PLAYER, value);
                }
                actors.add(actor.get());
            }
            return Optional.empty();
        }

        private @NotNull Optional<QueryError> time(@NotNull String value) {
            int dash = value.indexOf('-');
            if (dash < 0) {
                Optional<Duration> age = Durations.parse(value);
                if (age.isEmpty()) {
                    return error(QueryError.Kind.INVALID_TIME, value);
                }
                time = new QueryParameters.TimeSpec.Within(age.get().toMillis());
                return Optional.empty();
            }
            Optional<Duration> first = Durations.parse(value.substring(0, dash));
            Optional<Duration> second = Durations.parse(value.substring(dash + 1));
            if (first.isEmpty() || second.isEmpty()) {
                return error(QueryError.Kind.INVALID_TIME, value);
            }
            long a = first.get().toMillis();
            long b = second.get().toMillis();
            time = new QueryParameters.TimeSpec.Between(Math.min(a, b), Math.max(a, b));
            return Optional.empty();
        }

        private @NotNull Optional<QueryError> radius(@NotNull String value) {
            if (value.equalsIgnoreCase(EVERYWHERE) || value.equalsIgnoreCase("#global")) {
                return area("r", new QueryParameters.RadiusSpec.Global());
            }
            if (value.startsWith("#") && value.length() > 1) {
                return area("r", new QueryParameters.RadiusSpec.World(value.substring(1)));
            }
            Matcher matcher = RADIUS.matcher(value.toLowerCase(Locale.ROOT));
            if (!matcher.matches()) {
                return error(QueryError.Kind.INVALID_RADIUS, value);
            }
            int horizontal = Integer.parseInt(matcher.group(1));
            int vertical = matcher.group(2) == null ? -1 : Integer.parseInt(matcher.group(2));
            if (matcher.group(3) != null) {
                Optional<QueryError> error = anchor("r", matcher.group(3));
                if (error.isPresent()) {
                    return error;
                }
            }
            return area("r", new QueryParameters.RadiusSpec.Blocks(horizontal, vertical));
        }

        /** Sets the area; a second kind of area ({@code r:} and {@code box:}) is a conflict, a repeat replaces. */
        private @NotNull Optional<QueryError> area(@NotNull String by, @NotNull QueryParameters.RadiusSpec spec) {
            if (areaBy != null && !areaBy.equals(by)) {
                return error(QueryError.Kind.CONFLICTING_PARAMETERS, areaBy + ": " + by + ":");
            }
            areaBy = by;
            radius = spec;
            return Optional.empty();
        }

        /** Sets the coordinates an area is centred on; {@code r:N@} and {@code at:} together are a conflict. */
        private @NotNull Optional<QueryError> anchor(@NotNull String by, @NotNull String value) {
            Optional<QueryParameters.Coordinates> point = coordinates(value);
            if (point.isEmpty()) {
                return error(QueryError.Kind.INVALID_COORDINATES, value);
            }
            if (anchorBy != null && !anchorBy.equals(by)) {
                return error(QueryError.Kind.CONFLICTING_PARAMETERS, anchorBy + ": " + by + ":");
            }
            anchorBy = by;
            anchor = point.get();
            return Optional.empty();
        }

        private @NotNull Optional<QueryError> box(@NotNull String value) {
            String[] parts = value.split(",", -1);
            if (parts.length != 6) {
                return error(QueryError.Kind.INVALID_COORDINATES, value);
            }
            Optional<QueryParameters.Coordinates> from = coordinates(String.join(",", parts[0], parts[1], parts[2]));
            Optional<QueryParameters.Coordinates> to = coordinates(String.join(",", parts[3], parts[4], parts[5]));
            if (from.isEmpty() || to.isEmpty()) {
                return error(QueryError.Kind.INVALID_COORDINATES, value);
            }
            return area("box", new QueryParameters.RadiusSpec.Corners(from.get(), to.get()));
        }

        private @NotNull Optional<QueryError> chunks(@NotNull String value) {
            if (!CHUNK_RADIUS.matcher(value).matches()) {
                return error(QueryError.Kind.INVALID_CHUNK_RADIUS, value);
            }
            return area("cr", new QueryParameters.RadiusSpec.Chunks(Integer.parseInt(value)));
        }

        private @NotNull Optional<QueryError> text(@NotNull String value) {
            String unquoted = value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")
                    ? value.substring(1, value.length() - 1) : value;
            if (unquoted.length() >= 2 && unquoted.startsWith("/") && unquoted.endsWith("/")) {
                String pattern = unquoted.substring(1, unquoted.length() - 1);
                if (pattern.isEmpty()) {
                    return error(QueryError.Kind.EMPTY_VALUE, value);
                }
                if (pattern.length() > TextSearch.MAX_PATTERN || BoundedPattern.problem(pattern).isPresent()) {
                    return error(QueryError.Kind.INVALID_PATTERN, pattern);
                }
                patterns.add(pattern);
                return Optional.empty();
            }
            return texts(value, textNeedles);
        }

        private @NotNull Optional<QueryError> enchantments(@NotNull List<String> values) {
            for (String value : values) {
                Matcher matcher = ENCHANTMENT.matcher(value.toLowerCase(Locale.ROOT));
                if (!matcher.matches()) {
                    return error(QueryError.Kind.INVALID_ENCHANTMENT, value);
                }
                Optional<String> key = typeCatalog.resolveEnchantment(matcher.group(1));
                if (key.isEmpty()) {
                    return error(QueryError.Kind.INVALID_ENCHANTMENT, value);
                }
                if (matcher.group(2) == null) {
                    enchantments.add(ItemSearch.Enchantment.any(key.get()));
                    continue;
                }
                int level = Integer.parseInt(matcher.group(3));
                enchantments.add(switch (matcher.group(2)) {
                    case "=" -> new ItemSearch.Enchantment(key.get(), level, level);
                    case ">=" -> new ItemSearch.Enchantment(key.get(), level, Integer.MAX_VALUE);
                    default -> new ItemSearch.Enchantment(key.get(), Integer.MIN_VALUE, level);
                });
            }
            return Optional.empty();
        }

        private @NotNull Optional<QueryError> custom(@NotNull String value) {
            custom = switch (value.toLowerCase(Locale.ROOT)) {
                case "yes", "y", "true" -> ItemSearch.Custom.WITH;
                case "no", "n", "false" -> ItemSearch.Custom.WITHOUT;
                default -> null;
            };
            if (custom == null) {
                custom = ItemSearch.Custom.ANY;
                return error(QueryError.Kind.INVALID_CUSTOM, value);
            }
            return Optional.empty();
        }

        private @NotNull Optional<QueryError> containers(@NotNull List<String> values) {
            for (String value : values) {
                Optional<String> type = typeCatalog.resolve(value);
                if (type.isEmpty()) {
                    return error(QueryError.Kind.UNKNOWN_TYPE, value);
                }
                containers.add(type.get());
            }
            return Optional.empty();
        }

        /** Parameters that each parse but contradict each other. */
        private @NotNull Optional<QueryError> conflict() {
            boolean itemParts = !names.isEmpty() || !lore.isEmpty() || !enchantments.isEmpty() || !data.isEmpty();
            boolean text = !textNeedles.isEmpty() || !patterns.isEmpty();
            if (text && (itemParts || custom != ItemSearch.Custom.ANY)) {
                return error(QueryError.Kind.CONFLICTING_PARAMETERS, "text: " + firstItemPrefix());
            }
            if (custom == ItemSearch.Custom.WITHOUT && itemParts) {
                return error(QueryError.Kind.CONFLICTING_PARAMETERS, "custom:no " + firstItemPrefix());
            }
            // Each pattern compiled alone; together (one alternation) they may still clash, e.g. on a group name.
            if (patterns.size() > 1 && BoundedPattern.problem(pattern()).isPresent()) {
                return error(QueryError.Kind.INVALID_PATTERN, pattern());
            }
            boolean selection = flags.contains(QueryFlag.WORLDEDIT);
            if (selection && areaBy != null) {
                return error(QueryError.Kind.CONFLICTING_PARAMETERS, "#worldedit " + areaBy + ":");
            }
            if (anchor != null && (selection || radius instanceof QueryParameters.RadiusSpec.Corners
                    || radius instanceof QueryParameters.RadiusSpec.World
                    || radius instanceof QueryParameters.RadiusSpec.Global)) {
                return error(QueryError.Kind.CONFLICTING_PARAMETERS, "at: " + (selection ? "#worldedit" : areaBy + ":"));
            }
            return Optional.empty();
        }

        /** Every {@code text:/.../} as one pattern: any of them matches. */
        private @NotNull String pattern() {
            return patterns.size() == 1 ? patterns.getFirst()
                    : String.join("|", patterns.stream().map(each -> "(?:" + each + ")").toList());
        }

        private @NotNull String firstItemPrefix() {
            if (!names.isEmpty()) {
                return "name:";
            }
            if (!lore.isEmpty()) {
                return "lore:";
            }
            if (!enchantments.isEmpty()) {
                return "ench:";
            }
            return !data.isEmpty() ? "data:" : "custom:";
        }

        private @NotNull Optional<QueryError> actions(@NotNull List<String> values) {
            for (String value : values) {
                boolean excluded = value.startsWith("!");
                Optional<Set<Action>> matched = ActionAliases.of(excluded ? value.substring(1) : value);
                if (matched.isEmpty()) {
                    return error(QueryError.Kind.UNKNOWN_ACTION, value);
                }
                (excluded ? excludedActions : actions).addAll(matched.get());
            }
            return Optional.empty();
        }

        private @NotNull Optional<QueryError> includes(@NotNull List<String> values) {
            for (String value : values) {
                Optional<String> type = typeCatalog.resolve(value);
                if (type.isEmpty()) {
                    return error(QueryError.Kind.UNKNOWN_TYPE, value);
                }
                includedTypes.add(type.get());
            }
            return Optional.empty();
        }

        private @NotNull Optional<QueryError> excludes(@NotNull List<String> values) {
            for (String value : values) {
                Optional<String> type = value.startsWith("#") ? Optional.empty() : typeCatalog.resolve(value);
                if (type.isPresent()) {
                    excludedTypes.add(type.get());
                    continue;
                }
                Optional<String> actor = resemblesType(value) ? Optional.empty() : actor(value);
                if (actor.isEmpty()) {
                    return error(QueryError.Kind.UNKNOWN_TYPE, value);
                }
                excludedActors.add(actor.get());
            }
            return Optional.empty();
        }

        /**
         * Whether a value with signs in it is a type written wrongly ({@code *_ore}, {@code !stone},
         * {@code diamond-ore}, {@code stone;dirt}) rather than a Bedrock player's name. Taken as a name it would
         * exclude nobody, and a rollback would change the blocks it was meant to spare.
         */
        private boolean resemblesType(@NotNull String value) {
            String lower = value.toLowerCase(Locale.ROOT);
            if (lower.startsWith(String.valueOf(Actor.SOURCE_PREFIX)) || PLAIN_NAME.matcher(lower).matches()) {
                return false;
            }
            String bare = LEADING_SIGNS.matcher(lower).replaceFirst("");
            if (lower.startsWith("*") && typeCatalog.names().stream().anyMatch(name -> name.endsWith(bare))) {
                return true;
            }
            return Stream.of(bare, bare.replace('-', '_'))
                    .flatMap(SIGNS::splitAsStream)
                    .anyMatch(word -> !word.isEmpty() && typeCatalog.resolve(word).isPresent());
        }

        private @NotNull Optional<QueryError> texts(@NotNull String value, @NotNull Set<String> into) {
            List<String> texts = quotedValues(value);
            // A value of colour codes only would search for nothing, and a search for nothing is no filter.
            if (texts.isEmpty() || texts.stream().anyMatch(text -> SearchText.normalize(text).isBlank())) {
                return error(QueryError.Kind.EMPTY_VALUE, value);
            }
            into.addAll(texts);
            return Optional.empty();
        }

        /** World names keep their case, as {@code r:#world} does; a leading {@code #} is CoreProtect's habit. */
        private @NotNull Optional<QueryError> worlds(@NotNull List<String> values) {
            for (String value : values) {
                String world = value.startsWith("#") ? value.substring(1) : value;
                if (world.isEmpty()) {
                    return error(QueryError.Kind.EMPTY_VALUE, value);
                }
                worlds.add(world);
            }
            return Optional.empty();
        }

        private @NotNull Optional<QueryError> servers(@NotNull List<String> values) {
            if (values.stream().anyMatch(value -> value.equalsIgnoreCase("#network")
                    || value.equalsIgnoreCase("#all"))) {
                servers = new QueryParameters.ServerSpec.Network();
                return Optional.empty();
            }
            Set<String> names = new HashSet<>();
            for (String value : values) {
                String name = value.toLowerCase(Locale.ROOT);
                if (!ServerSettings.NAME.matcher(name).matches()) {
                    return error(QueryError.Kind.INVALID_SERVER, value);
                }
                names.add(name);
            }
            servers = new QueryParameters.ServerSpec.Named(names);
            return Optional.empty();
        }

        private @NotNull QueryParameters build() {
            QueryParameters.RadiusSpec area = flags.contains(QueryFlag.WORLDEDIT)
                    ? new QueryParameters.RadiusSpec.Selection() : radius;
            return new QueryParameters(actors, excludedActors, time, area, worlds, actions, includedTypes,
                    excludedTypes, servers, flags, new ItemSearch(names, lore, enchantments, data, custom),
                    excludedActions, new TextSearch(textNeedles, pattern()), containers, Optional.ofNullable(anchor));
        }
    }

    private static @NotNull Optional<String> actor(@NotNull String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.startsWith(String.valueOf(Actor.SOURCE_PREFIX))) {
            return lower.length() > 1 ? Optional.of(lower) : Optional.empty();
        }
        return PLAYER_NAME.matcher(lower).matches() ? Optional.of(lower) : Optional.empty();
    }

    /**
     * Splits a parameter list at whitespace outside double quotes. The quotes stay in the tokens; only
     * {@code name:}, {@code lore:}, {@code data:} and {@code text:} read them ({@link #quotedValues}).
     *
     * @param input the parameter list
     * @return the tokens, none empty
     */
    public static @NotNull List<String> tokens(@NotNull String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder token = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (!quoted && Character.isWhitespace(c)) {
                if (!token.isEmpty()) {
                    tokens.add(token.toString());
                    token.setLength(0);
                }
                continue;
            }
            token.append(c);
        }
        if (!token.isEmpty()) {
            tokens.add(token.toString());
        }
        return tokens;
    }

    /**
     * The values of a {@code name:} or {@code lore:} parameter: split at commas outside double quotes, the
     * quotes removed, each stripped; blank values are left out. An unclosed quote runs to the end.
     *
     * @param value the text after the prefix
     * @return the values
     */
    public static @NotNull List<String> quotedValues(@NotNull String value) {
        List<String> values = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == ',' && !quoted) {
                values.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        values.add(current.toString());
        return values.stream().map(String::strip).filter(text -> !text.isEmpty()).toList();
    }

    /** {@code x,y,z} as whole numbers. */
    private static @NotNull Optional<QueryParameters.Coordinates> coordinates(@NotNull String value) {
        String[] axes = value.split(",", -1);
        if (axes.length != 3) {
            return Optional.empty();
        }
        for (String axis : axes) {
            if (!COORDINATE.matcher(axis.strip()).matches()) {
                return Optional.empty();
            }
        }
        int x = Integer.parseInt(axes[0].strip());
        int y = Integer.parseInt(axes[1].strip());
        int z = Integer.parseInt(axes[2].strip());
        return BlockPositions.contains(x, y, z) ? Optional.of(new QueryParameters.Coordinates(x, y, z))
                : Optional.empty();
    }

    private static @NotNull List<String> values(@NotNull String value) {
        List<String> values = new ArrayList<>();
        for (String part : value.split(",")) {
            if (!part.isBlank()) {
                values.add(part.trim());
            }
        }
        return values;
    }

    private static @NotNull Optional<QueryError> error(@NotNull QueryError.Kind kind, @NotNull String value) {
        return Optional.of(new QueryError(kind, value));
    }
}
