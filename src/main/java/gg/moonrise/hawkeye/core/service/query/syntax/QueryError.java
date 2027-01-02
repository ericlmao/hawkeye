package gg.moonrise.hawkeye.core.service.query.syntax;

import org.jetbrains.annotations.NotNull;

/**
 * Why a parameter list or the query built from it is invalid. Player-facing code renders each kind
 * with its {@code messages.yml} entry ({@code config.message.QueryMessages}); {@code value} fills the
 * {@code <value>} placeholder.
 *
 * @param kind  what is wrong
 * @param value the offending token or the limit involved
 */
public record QueryError(@NotNull Kind kind, @NotNull String value) {

    /** The kinds of problem. */
    public enum Kind {
        /** A token with an unknown prefix. */
        UNKNOWN_PARAMETER,
        /** A {@code t:} value that is not a duration or range. */
        INVALID_TIME,
        /** An {@code r:} value that is not a number, {@code NxM}, {@code #world} or {@code #global}. */
        INVALID_RADIUS,
        /** An {@code a:} value that is not an action. */
        UNKNOWN_ACTION,
        /** An {@code i:} or {@code e:} value that is no block, item or entity type. */
        UNKNOWN_TYPE,
        /** An {@code s:} value that is not a valid server name. */
        INVALID_SERVER,
        /** A parameter that is empty after its prefix ({@code u:}). */
        EMPTY_VALUE,
        /** A {@code u:} value that can be neither a player name nor a {@code #source}. */
        INVALID_PLAYER,
        /** A radius, box, chunk radius or selection beyond the sender's limit; the value is the limit. */
        RADIUS_TOO_LARGE,
        /** A radius from a sender with no position (the console). */
        RADIUS_NEEDS_POSITION,
        /** {@code r:#world} or {@code w:} naming a world this server does not have. */
        UNKNOWN_WORLD,
        /** {@code s:} without the network permission. */
        NETWORK_NOT_ALLOWED,
        /** An area ({@code r:}) combined with other servers ({@code s:}). */
        AREA_WITH_SERVERS,
        /** A radius or {@code r:#world} in a world {@code w:} leaves out; the value is that world. */
        AREA_OUTSIDE_WORLDS,
        /** A {@code text:} pattern that is not a valid regular expression, or too long; the value is the pattern. */
        INVALID_PATTERN,
        /** An {@code ench:} value that is not an enchantment with an optional level. */
        INVALID_ENCHANTMENT,
        /** A {@code custom:} value that is neither {@code yes} nor {@code no}. */
        INVALID_CUSTOM,
        /** Coordinates ({@code at:}, {@code box:}, {@code r:N@x,y,z}) that are not whole numbers. */
        INVALID_COORDINATES,
        /** A chunk radius ({@code cr:}) that is not a whole number. */
        INVALID_CHUNK_RADIUS,
        /** Two parameters that cannot be combined; the value names them. */
        CONFLICTING_PARAMETERS,
        /** Coordinates without a world: the console names one with {@code w:}. */
        COORDINATES_NEED_WORLD,
        /** {@code #worldedit} without WorldEdit (or FastAsyncWorldEdit) on the server. */
        WORLDEDIT_MISSING,
        /** {@code #worldedit} from a sender without a complete selection (the console has none). */
        NO_SELECTION,
        /** {@code #worldedit} with a selection that is not a cuboid; the value is its kind. */
        SELECTION_NOT_CUBOID,
        /** A filter that keeps no action at all: {@code a:} leaves out every action the value needs. */
        NO_ACTIONS_LEFT
    }
}
