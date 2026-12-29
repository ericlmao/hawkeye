package gg.moonrise.hawkeye.core.service.importer.mapping;

import gg.moonrise.hawkeye.core.service.importer.mapping.block.BlockRowMapper;
import gg.moonrise.hawkeye.core.service.importer.mapping.block.BlockStates;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.importer.source.SourceNames;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import gg.moonrise.hawkeye.entity.importer.source.SourceUser;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/**
 * Turns the ids of a CoreProtect row into Hawkeye's names, from a snapshot of the source's dictionaries
 * ({@link SourceNames}) that the run replaces when a row names an id the snapshot lacks.
 */
public final class SourceNameResolver {

    /** The actor of a row whose user is unknown or unusable. */
    public static final String UNKNOWN_ACTOR = "#unknown";

    /** The namespace a CoreProtect name without one gets. */
    public static final String MINECRAFT = "minecraft:";

    private final @NotNull BlockStates blockStates;
    private final Map<Integer, Actor> actors = new HashMap<>();
    /** The players' names, filled when one is first asked for. */
    private final Map<UUID, String> players = new HashMap<>();
    /** What the dictionaries lacked when they were read for it, and are not read for again. */
    private final Set<Reference> absent = new HashSet<>();
    private final Lookup known = this::known;
    private @NotNull SourceNames names;

    /**
     * A resolver over a snapshot.
     *
     * @param names       the source's dictionaries
     * @param blockStates the server's block state normalisation
     */
    public SourceNameResolver(@NotNull SourceNames names, @NotNull BlockStates blockStates) {
        this.names = names;
        this.blockStates = blockStates;
    }

    /**
     * Replaces the snapshot (after the run re-read the source's dictionaries).
     *
     * @param names the new snapshot
     */
    public void names(@NotNull SourceNames names) {
        this.names = names;
        actors.clear();
        players.clear();
    }

    /**
     * Whether the snapshot knows every id a row names: its user, world, material or entity type and
     * block data tokens.
     *
     * @param row the row
     * @return {@code false} when re-reading the source's dictionaries could resolve more
     */
    public boolean complete(@NotNull SourceRow row) {
        return complete(row, known);
    }

    /**
     * Takes every id of a row that the snapshot lacks for one CoreProtect has no name for, so that no later row makes
     * the run read the dictionaries for it again. A snapshot that has it all the same is used.
     *
     * @param row the row
     */
    public void giveUp(@NotNull SourceRow row) {
        complete(row, (dictionary, id) -> {
            if (!known(dictionary, id)) {
                absent.add(new Reference(dictionary, id));
            }
            return true;
        });
    }

    private boolean complete(@NotNull SourceRow row, @NotNull Lookup lookup) {
        if (!lookup.knows(Dictionary.USER, row.user())
                || row.world() != SourceRow.NO_WORLD && !lookup.knows(Dictionary.WORLD, row.world())) {
            return false;
        }
        return switch (row) {
            case SourceRow.Block block -> blockKnown(block, lookup);
            case SourceRow.Container container -> lookup.knows(Dictionary.MATERIAL, container.type());
            case SourceRow.Item item -> lookup.knows(Dictionary.MATERIAL, item.type());
            case SourceRow.EntityInteraction interaction -> lookup.knows(Dictionary.ENTITY, interaction.type());
            case SourceRow.Sign sign -> true;
            case SourceRow.Message message -> true;
            case SourceRow.Session session -> true;
        };
    }

    private boolean known(@NotNull Dictionary dictionary, int id) {
        Map<Integer, ?> ids = switch (dictionary) {
            case USER -> names.users();
            case WORLD -> names.worlds();
            case MATERIAL -> names.materials();
            case BLOCK_DATA -> names.blockData();
            case ENTITY -> names.entities();
        };
        return ids.containsKey(id) || !absent.isEmpty() && absent.contains(new Reference(dictionary, id));
    }

    /**
     * The actor of a user rowid: a player when the user has a UUID, otherwise a source keyed by its
     * name ({@code #tnt}); {@value #UNKNOWN_ACTOR} for an unknown or unusable user.
     *
     * @param user the {@code user.rowid}
     * @return the actor
     */
    public @NotNull Actor actor(int user) {
        return actors.computeIfAbsent(user, this::resolveActor);
    }

    /**
     * The name of a player by UUID: that of the newest user row, when several have the UUID.
     *
     * @param uuid the player's UUID
     * @return the name, or empty when the source never saw the player
     */
    public @NotNull Optional<String> player(@NotNull UUID uuid) {
        if (players.isEmpty()) {
            names.users().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue)
                    .filter(user -> user.uuid() != null && !user.name().isBlank())
                    .forEach(user -> players.put(user.uuid(), user.name().trim()));
        }
        return Optional.ofNullable(players.get(uuid));
    }

    /**
     * A world's name.
     *
     * @param world the {@code world.id}
     * @return the name, or empty when unknown
     */
    public @NotNull Optional<String> world(int world) {
        return Optional.ofNullable(names.worlds().get(world)).filter(name -> !name.isBlank());
    }

    /**
     * A material's namespaced name.
     *
     * @param type the {@code material_map.id}
     * @return {@code minecraft:stone}, or empty when unknown
     */
    public @NotNull Optional<String> material(int type) {
        return Optional.ofNullable(names.materials().get(type)).filter(name -> !name.isBlank())
                .map(SourceNameResolver::namespaced);
    }

    /**
     * An entity type's namespaced name.
     *
     * @param type the {@code entity_map.id}
     * @return {@code minecraft:zombie}, or empty when unknown
     */
    public @NotNull Optional<String> entity(int type) {
        return Optional.ofNullable(names.entities().get(type)).filter(name -> !name.isBlank())
                .map(SourceNameResolver::namespaced);
    }

    /**
     * A block state from a material and its block data ids, normalised by the server. Ids the snapshot
     * lacks are dropped.
     *
     * @param material  the namespaced material
     * @param blockData {@code blockdata_map} ids
     * @return {@code material[token,token]}, or the bare material when no token resolves
     */
    public @NotNull String blockState(@NotNull String material, int @NotNull [] blockData) {
        StringJoiner tokens = new StringJoiner(",", "[", "]");
        tokens.setEmptyValue("");
        for (int id : blockData) {
            String token = names.blockData().get(id);
            if (token != null && !token.isBlank()) {
                tokens.add(token);
            }
        }
        return normalize(material + tokens);
    }

    /**
     * A block state as the server writes it.
     *
     * @param state a namespaced block state
     * @return the normalised state
     */
    public @NotNull String normalize(@NotNull String state) {
        return blockStates.normalize(state);
    }

    private boolean blockKnown(@NotNull SourceRow.Block block, @NotNull Lookup lookup) {
        if (BlockRowMapper.namesEntity(block.action())) {
            return block.action() == BlockRowMapper.KILL && block.type() == 0
                    || lookup.knows(Dictionary.ENTITY, block.type());
        }
        if (!lookup.knows(Dictionary.MATERIAL, block.type()) || !blockDataKnown(block.blockData(), lookup)) {
            return false;
        }
        String material = names.materials().get(block.type());
        // A spawner's data is the id of its mob.
        return material == null || block.data() <= 0 || block.data() > Integer.MAX_VALUE
                || !namespaced(material).equals(BlockRowMapper.SPAWNER)
                || lookup.knows(Dictionary.ENTITY, (int) block.data());
    }

    private static boolean blockDataKnown(int @NotNull [] blockData, @NotNull Lookup lookup) {
        for (int id : blockData) {
            if (!lookup.knows(Dictionary.BLOCK_DATA, id)) {
                return false;
            }
        }
        return true;
    }

    private @NotNull Actor resolveActor(int user) {
        SourceUser source = names.users().get(user);
        if (source == null || source.name().isBlank()) {
            return Actor.source(UNKNOWN_ACTOR);
        }
        try {
            String name = source.name().trim();
            return source.uuid() != null ? Actor.player(source.uuid(), cut(name, Actor.MAX_LENGTH))
                    : Actor.source(cut(name, name.charAt(0) == Actor.SOURCE_PREFIX ? Actor.MAX_LENGTH
                    : Actor.MAX_LENGTH - 1));
        } catch (IllegalArgumentException e) {
            return Actor.source(UNKNOWN_ACTOR);
        }
    }

    private static @NotNull String cut(@NotNull String name, int length) {
        return name.length() <= length ? name : name.substring(0, length);
    }

    private static @NotNull String namespaced(@NotNull String name) {
        return name.indexOf(':') >= 0 ? name : MINECRAFT + name;
    }

    /** CoreProtect's tables of names. */
    private enum Dictionary {
        USER, WORLD, MATERIAL, BLOCK_DATA, ENTITY
    }

    /**
     * An id a row names.
     *
     * @param dictionary the table it is in
     * @param id         the id
     */
    private record Reference(@NotNull Dictionary dictionary, int id) {
    }

    /** Whether an id is taken for known. */
    @FunctionalInterface
    private interface Lookup {

        boolean knows(@NotNull Dictionary dictionary, int id);
    }
}
