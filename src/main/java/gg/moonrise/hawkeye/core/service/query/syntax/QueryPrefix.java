package gg.moonrise.hawkeye.core.service.query.syntax;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

/** A {@code prefix:} in a parameter list, with the names it can be written as. */
public enum QueryPrefix {

    /** {@code u:}: who did it, players by name and sources with {@code #}. */
    USER("u", "user", "users", "p", "player"),
    /** {@code t:}: how far back, or between two ages. */
    TIME("t", "time"),
    /** {@code r:}: how far around the sender, or a world. */
    RADIUS("r", "radius"),
    /** {@code a:}: which actions. */
    ACTION("a", "action", "actions"),
    /** {@code i:}: only these blocks, items or entities. */
    INCLUDE("i", "include", "b", "block", "blocks"),
    /** {@code e:}: except these types or actors. */
    EXCLUDE("e", "exclude"),
    /** {@code s:}: which servers. */
    SERVER("s", "server", "servers"),
    /** {@code name:}: items whose name contains one of these texts. */
    NAME("name", "n", "itemname"),
    /** {@code lore:}: items with a lore line containing one of these texts. */
    LORE("lore", "l"),
    /** {@code w:}: only these worlds. */
    WORLD("w", "world", "worlds"),
    /** {@code text:}: chat messages and commands containing one of these texts, or matching a {@code /pattern/}. */
    TEXT("text", "content", "message", "msg"),
    /** {@code ench:}: items with one of these enchantments ({@code sharpness}, {@code sharpness=5}). */
    ENCHANT("ench", "enchant", "enchantment", "enchantments"),
    /** {@code data:}: items whose custom data holds one of these texts. */
    DATA("data", "customdata", "itag", "itags"),
    /** {@code custom:}: items with ({@code yes}) or without ({@code no}) custom metadata. */
    CUSTOM("custom", "cu"),
    /** {@code ct:}: container transactions at these container block types. */
    CONTAINER("ct", "container", "containers"),
    /** {@code at:}: one block, or the centre of {@code r:} or {@code cr:} ({@code at:100,64,-20}). */
    AT("at", "pos", "position"),
    /** {@code box:}: every block between two corners ({@code box:0,60,0,40,90,40}). */
    BOX("box", "cuboid"),
    /** {@code cr:}: whole chunks around the sender (or {@code at:}), top to bottom. */
    CHUNKS("cr", "chunkradius", "chunks");

    private final @NotNull List<String> names;

    private QueryPrefix(@NotNull String @NotNull ... names) {
        this.names = List.of(names);
    }

    /**
     * The short form of this prefix.
     *
     * @return e.g. {@code u:}
     */
    public @NotNull String token() {
        return names.getFirst() + ":";
    }

    /**
     * The prefix a name stands for.
     *
     * @param name e.g. {@code user}, any case, without the colon
     * @return the prefix, or empty when no prefix has that name
     */
    public static @NotNull Optional<QueryPrefix> of(@NotNull String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (QueryPrefix prefix : values()) {
            if (prefix.names.contains(lower)) {
                return Optional.of(prefix);
            }
        }
        return Optional.empty();
    }
}
