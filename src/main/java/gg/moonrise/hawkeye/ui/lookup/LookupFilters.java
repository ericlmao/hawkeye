package gg.moonrise.hawkeye.ui.lookup;

import gg.moonrise.hawkeye.core.service.query.syntax.QueryFlag;
import gg.moonrise.hawkeye.core.service.query.syntax.QueryPrefix;
import gg.moonrise.hawkeye.core.service.query.syntax.QuerySyntax;
import gg.moonrise.hawkeye.ui.dialog.DialogAnswers;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;

/**
 * What the lookup dialog's filter form holds: one text per common parameter prefix, one for every other parameter
 * and the {@code #count} switch. It
 * turns a typed parameter list into fields and the fields back into a parameter list. No field but the item
 * name, lore and other parameters ever holds whitespace (list fields are joined by commas, time and radius lose theirs), and
 * those two never hold a double quote and are quoted when they have spaces, so one field cannot add a second
 * parameter to the list.
 *
 * @param players {@code u:} values, comma separated
 * @param time    the {@code t:} value
 * @param radius  the {@code r:} value
 * @param worlds  {@code w:} values, comma separated
 * @param actions {@code a:} values, comma separated
 * @param include {@code i:} values, comma separated
 * @param exclude {@code e:} values, comma separated
 * @param servers {@code s:} values, comma separated
 * @param count   whether {@code #count} is set
 * @param name    the {@code name:} value as written (commas separate texts; quotes keep spaces and commas)
 * @param lore    the {@code lore:} value as written
 * @param more    every other parameter and flag as written ({@code text:}, {@code ench:}, {@code at:}, {@code box:},
 *                {@code #oldest} ...), separated by spaces, so a search from the form keeps what has no field
 */
public record LookupFilters(@NotNull String players, @NotNull String time, @NotNull String radius,
        @NotNull String worlds, @NotNull String actions, @NotNull String include, @NotNull String exclude,
        @NotNull String servers, boolean count, @NotNull String name, @NotNull String lore, @NotNull String more) {

    /** The dialog field key of {@link #players()}. */
    public static final String PLAYERS = "players";
    /** The dialog field key of {@link #time()}. */
    public static final String TIME = "time";
    /** The dialog field key of {@link #radius()}. */
    public static final String RADIUS = "radius";
    /** The dialog field key of {@link #worlds()}. */
    public static final String WORLDS = "worlds";
    /** The dialog field key of {@link #actions()}. */
    public static final String ACTIONS = "actions";
    /** The dialog field key of {@link #include()}. */
    public static final String INCLUDE = "include";
    /** The dialog field key of {@link #exclude()}. */
    public static final String EXCLUDE = "exclude";
    /** The dialog field key of {@link #servers()}. */
    public static final String SERVERS = "servers";
    /** The dialog field key of {@link #name()}. */
    public static final String NAME = "name";
    /** The dialog field key of {@link #lore()}. */
    public static final String LORE = "lore";
    /** The dialog field key of {@link #more()}. */
    public static final String MORE = "more";
    /** The dialog field key of {@link #count()}. */
    public static final String COUNT = "count";

    /** What separates list values. Declared before {@link #NONE}, whose constructor uses it. */
    private static final Pattern LIST_SEPARATOR = Pattern.compile("[\\s,]+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final String QUOTE = "\"";

    /** No filter at all. */
    public static final LookupFilters NONE = new LookupFilters("", "", "", "", "", "", "", false);

    /** Normalises every field: list fields joined by commas, time and radius without whitespace. */
    public LookupFilters {
        players = list(players);
        time = compact(time);
        radius = compact(radius);
        worlds = list(worlds);
        actions = list(actions);
        include = list(include);
        exclude = list(exclude);
        servers = list(servers);
        name = text(name);
        lore = text(lore);
        more = text(more);
    }

    /**
     * Fields without other parameters.
     *
     * @param players {@code u:} values
     * @param time    the {@code t:} value
     * @param radius  the {@code r:} value
     * @param worlds  {@code w:} values
     * @param actions {@code a:} values
     * @param include {@code i:} values
     * @param exclude {@code e:} values
     * @param servers {@code s:} values
     * @param count   whether {@code #count} is set
     * @param name    the {@code name:} value
     * @param lore    the {@code lore:} value
     */
    public LookupFilters(@NotNull String players, @NotNull String time, @NotNull String radius,
            @NotNull String worlds, @NotNull String actions, @NotNull String include, @NotNull String exclude,
            @NotNull String servers, boolean count, @NotNull String name, @NotNull String lore) {
        this(players, time, radius, worlds, actions, include, exclude, servers, count, name, lore, "");
    }

    /**
     * Fields without a world filter or an item search.
     *
     * @param players {@code u:} values
     * @param time    the {@code t:} value
     * @param radius  the {@code r:} value
     * @param actions {@code a:} values
     * @param include {@code i:} values
     * @param exclude {@code e:} values
     * @param servers {@code s:} values
     * @param count   whether {@code #count} is set
     */
    public LookupFilters(@NotNull String players, @NotNull String time, @NotNull String radius,
            @NotNull String actions, @NotNull String include, @NotNull String exclude, @NotNull String servers,
            boolean count) {
        this(players, time, radius, "", actions, include, exclude, servers, count, "", "");
    }

    /**
     * The fields of a typed parameter list. Repeated {@code u:}, {@code w:}, {@code a:}, {@code i:}, {@code e:},
     * {@code name:} and {@code lore:} add up;
     * for {@code t:}, {@code r:} and {@code s:} the last one counts, as in the query syntax. Every other parameter,
     * {@code #oldest} and {@code #worldedit} go to {@link #more()} as written; {@code #preview} and tokens that are
     * no parameter are left out.
     *
     * @param parameters e.g. {@code u:Alex t:3d #count}
     * @return the fields
     */
    public static @NotNull LookupFilters of(@NotNull String parameters) {
        Fields fields = new Fields();
        for (String token : QuerySyntax.tokens(parameters)) {
            fields.accept(token);
        }
        return fields.build();
    }

    /**
     * The fields a player submitted in the filter form.
     *
     * @param answers the form's answers
     * @return the fields
     */
    public static @NotNull LookupFilters of(@NotNull DialogAnswers answers) {
        return new LookupFilters(answers.text(PLAYERS), answers.text(TIME), answers.text(RADIUS),
                answers.text(WORLDS), answers.text(ACTIONS), answers.text(INCLUDE), answers.text(EXCLUDE),
                answers.text(SERVERS), answers.toggle(COUNT), answers.text(NAME), answers.text(LORE),
                answers.text(MORE));
    }

    /**
     * The parameter list these fields stand for.
     *
     * @return one {@code prefix:value} per filled field, then {@code #count} when set, separated by spaces;
     *         {@code ""} when nothing is set
     */
    public @NotNull String parameters() {
        List<String> tokens = new ArrayList<>();
        add(tokens, QueryPrefix.USER, players);
        add(tokens, QueryPrefix.TIME, time);
        add(tokens, QueryPrefix.RADIUS, radius);
        add(tokens, QueryPrefix.WORLD, worlds);
        add(tokens, QueryPrefix.ACTION, actions);
        add(tokens, QueryPrefix.INCLUDE, include);
        add(tokens, QueryPrefix.EXCLUDE, exclude);
        add(tokens, QueryPrefix.SERVER, servers);
        add(tokens, QueryPrefix.NAME, quoted(name));
        add(tokens, QueryPrefix.LORE, quoted(lore));
        if (!more.isEmpty()) {
            tokens.add(more);
        }
        if (count) {
            tokens.add(QueryFlag.COUNT.token());
        }
        return String.join(" ", tokens);
    }

    private static void add(@NotNull List<String> tokens, @NotNull QueryPrefix prefix, @NotNull String value) {
        if (!value.isEmpty()) {
            tokens.add(prefix.token() + value);
        }
    }

    private static @NotNull String list(@NotNull String value) {
        return Arrays.stream(LIST_SEPARATOR.split(Objects.requireNonNull(value, "value")))
                .filter(part -> !part.isEmpty())
                .collect(Collectors.joining(","));
    }

    /** An item text as typed: stripped; quotes kept only when balanced, so a field cannot open one. */
    private static @NotNull String text(@NotNull String value) {
        String stripped = Objects.requireNonNull(value, "value").strip();
        long quotes = stripped.chars().filter(c -> c == '"').count();
        return quotes % 2 == 0 ? stripped : stripped.replace(QUOTE, "");
    }

    /**
     * An item text in a parameter: as written when no whitespace is outside quotes, else every quote removed
     * and the whole text quoted, so it stays one token.
     */
    private static @NotNull String quoted(@NotNull String value) {
        boolean inside = false;
        boolean spaced = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"') {
                inside = !inside;
            } else if (!inside && Character.isWhitespace(c)) {
                spaced = true;
            }
        }
        return spaced ? QUOTE + value.replace(QUOTE, "") + QUOTE : value;
    }

    private static @NotNull String compact(@NotNull String value) {
        return WHITESPACE.matcher(Objects.requireNonNull(value, "value")).replaceAll("");
    }

    /** Collects the fields of a parameter list token by token. */
    private static final class Fields {

        private String players = "";
        private String time = "";
        private String radius = "";
        private String worlds = "";
        private String actions = "";
        private String include = "";
        private String exclude = "";
        private String servers = "";
        private String name = "";
        private String lore = "";
        private boolean count;
        private String more = "";

        private void accept(@NotNull String token) {
            Optional<QueryFlag> flag = QueryFlag.of(token);
            if (flag.isPresent()) {
                switch (flag.get()) {
                    case COUNT -> count = true;
                    case OLDEST, WORLDEDIT -> more = more.isEmpty() ? token : more + " " + token;
                    case PREVIEW -> {
                        // Rollbacks only: a lookup has nothing to preview.
                    }
                }
                return;
            }
            int colon = token.indexOf(':');
            if (colon <= 0) {
                return;
            }
            String value = token.substring(colon + 1);
            QueryPrefix.of(token.substring(0, colon)).ifPresent(prefix -> accept(prefix, token, value));
        }

        private void accept(@NotNull QueryPrefix prefix, @NotNull String token, @NotNull String value) {
            switch (prefix) {
                case USER -> players = join(players, value);
                case TIME -> time = value;
                case RADIUS -> radius = value;
                case ACTION -> actions = join(actions, value);
                case INCLUDE -> include = join(include, value);
                case EXCLUDE -> exclude = join(exclude, value);
                case SERVER -> servers = value;
                case NAME -> name = join(name, value);
                case LORE -> lore = join(lore, value);
                case WORLD -> worlds = join(worlds, value);
                case TEXT, ENCHANT, DATA, CUSTOM, CONTAINER, AT, BOX, CHUNKS ->
                        more = more.isEmpty() ? token : more + " " + token;
            }
        }

        private static @NotNull String join(@NotNull String before, @NotNull String value) {
            return before.isEmpty() ? value : before + "," + value;
        }

        private @NotNull LookupFilters build() {
            return new LookupFilters(players, time, radius, worlds, actions, include, exclude, servers, count, name,
                    lore, more);
        }
    }
}
