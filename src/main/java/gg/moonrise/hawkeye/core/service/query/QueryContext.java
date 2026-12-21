package gg.moonrise.hawkeye.core.service.query;

import java.util.function.Predicate;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What {@link QueryBuilder} needs to know about the sender and the command.
 *
 * @param position       where the sender stands, or {@code null} for the console
 * @param networkAllowed whether the sender may use {@code s:}
 * @param defaultRadius  the radius around the sender when the list has neither {@code r:} nor {@code u:}; 0
 *                       means every world, as a list that names actors always does
 * @param maxRadius      the largest {@code r:} the sender may use; 0 means no limit
 * @param worldExists    whether this server has a world of a name ({@code r:#world}, {@code w:})
 * @param selection      the sender's WorldEdit selection, read only for {@code #worldedit}
 */
public record QueryContext(
        @Nullable SenderPosition position,
        boolean networkAllowed,
        int defaultRadius,
        int maxRadius,
        @NotNull Predicate<String> worldExists,
        @NotNull Supplier<WorldSelection> selection) {

    /**
     * A context for a sender without a selection source (WorldEdit unavailable).
     *
     * @param position       where the sender stands, or {@code null}
     * @param networkAllowed whether the sender may use {@code s:}
     * @param defaultRadius  the default radius
     * @param maxRadius      the largest radius
     * @param worldExists    whether a world exists
     */
    public QueryContext(@Nullable SenderPosition position, boolean networkAllowed, int defaultRadius, int maxRadius,
            @NotNull Predicate<String> worldExists) {
        this(position, networkAllowed, defaultRadius, maxRadius, worldExists, WorldSelection.Unavailable::new);
    }

    /**
     * A block position of the sender.
     *
     * @param world the world name
     * @param x     block x
     * @param y     block y
     * @param z     block z
     */
    public record SenderPosition(@NotNull String world, int x, int y, int z) {
    }
}
