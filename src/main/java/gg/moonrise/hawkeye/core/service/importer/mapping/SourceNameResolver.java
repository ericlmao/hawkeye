package gg.moonrise.hawkeye.core.service.importer.mapping;

import gg.moonrise.hawkeye.core.service.importer.mapping.block.BlockRowMapper;
import gg.moonrise.hawkeye.core.service.importer.mapping.block.BlockStates;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.importer.source.SourceDictionary;
import gg.moonrise.hawkeye.entity.importer.source.SourceNames;
import gg.moonrise.hawkeye.entity.importer.source.SourceReference;
import gg.moonrise.hawkeye.entity.importer.source.SourceRow;
import gg.moonrise.hawkeye.entity.importer.source.SourceUser;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedSet;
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

    /**
     * How many missing ids are remembered. A broken source can have millions. The oldest is forgotten first, and one
     * that is forgotten has the dictionaries read again like one never seen.
     */
    public static final int MAX_MISSED = 1_000;

    private final @NotNull BlockStates blockStates;
    private final Map<Integer, Actor> actors = new HashMap<>();
    /** The players' names, filled when one is first asked for. */
    private final Map<UUID, String> players = new HashMap<>();
    /** What the dictionaries lacked when they were last read, the newest {@link #MAX_MISSED} of it in that order. */
    private final SequencedSet<SourceReference> missed = new LinkedHashSet<>();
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
        missed.removeIf(reference -> known(reference.dictionary(), reference.id()));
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
     * Remembers every id of a row that the snapshot lacks, so that the run first asks for just those ids when rows name
     * them again, before it reads all dictionaries. They stay unknown until a snapshot has them.
     *
     * @param row a row the dictionaries were just read for
     */
    public void missed(@NotNull SourceRow row) {
        complete(row, (dictionary, id) -> {
            if (!known(dictionary, id) && missed.add(new SourceReference(dictionary, id))
                    && missed.size() > MAX_MISSED) {
                missed.removeFirst();
            }
            return true;
        });
    }

    /**
     * Whether every id of a row that the snapshot lacks was missed before.
     *
     * @param row the row
     * @return {@code false} when it names one that no dictionaries were read for yet
     */
    public boolean missedBefore(@NotNull SourceRow row) {
        return complete(row, (dictionary, id) -> known(dictionary, id)
                || missed.contains(new SourceReference(dictionary, id)));
    }

    /**
     * The ids missed before that the snapshot still lacks.
     *
     * @return the ids, at most {@link #MAX_MISSED}
     */
    public @NotNull Set<SourceReference> missed() {
        return Set.copyOf(missed);
    }

    private boolean complete(@NotNull SourceRow row, @NotNull Lookup lookup) {
        if (!lookup.knows(SourceDictionary.USER, row.user())
                || row.world() != SourceRow.NO_WORLD && !lookup.knows(SourceDictionary.WORLD, row.world())) {
            return false;
        }
        return switch (row) {
            case SourceRow.Block block -> blockKnown(block, lookup);
            case SourceRow.Container container -> lookup.knows(SourceDictionary.MATERIAL, container.type());
            case SourceRow.Item item -> lookup.knows(SourceDictionary.MATERIAL, item.type());
            case SourceRow.EntityInteraction interaction -> lookup.knows(SourceDictionary.ENTITY, interaction.type());
            case SourceRow.Sign sign -> true;
            case SourceRow.Message message -> true;
            case SourceRow.Session session -> true;
        };
    }

    private boolean known(@NotNull SourceDictionary dictionary, int id) {
        Map<Integer, ?> ids = switch (dictionary) {
            case USER -> names.users();
            case WORLD -> names.worlds();
            case MATERIAL -> names.materials();
            case BLOCK_DATA -> names.blockData();
            case ENTITY -> names.entities();
        };
        return ids.containsKey(id);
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
        if (block.action() == BlockRowMapper.KILL && block.type() == 0) {
            // A killed player's data is the id of the user.
            return dataKnown(SourceDictionary.USER, block.data(), lookup);
        }
        if (BlockRowMapper.namesEntity(block.action())) {
            return lookup.knows(SourceDictionary.ENTITY, block.type());
        }
        if (!lookup.knows(SourceDictionary.MATERIAL, block.type()) || !blockDataKnown(block.blockData(), lookup)) {
            return false;
        }
        String material = names.materials().get(block.type());
        // A spawner's data is the id of its mob.
        return material == null || !namespaced(material).equals(BlockRowMapper.SPAWNER)
                || dataKnown(SourceDictionary.ENTITY, block.data(), lookup);
    }

    /** Whether the id that a block row has in its data is known; 0 and what is no id name nothing. */
    private static boolean dataKnown(@NotNull SourceDictionary dictionary, long data, @NotNull Lookup lookup) {
        return data <= 0 || data > Integer.MAX_VALUE || lookup.knows(dictionary, (int) data);
    }

    private static boolean blockDataKnown(int @NotNull [] blockData, @NotNull Lookup lookup) {
        for (int id : blockData) {
            if (!lookup.knows(SourceDictionary.BLOCK_DATA, id)) {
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

    /** Whether an id is taken for known. */
    @FunctionalInterface
    private interface Lookup {

        boolean knows(@NotNull SourceDictionary dictionary, int id);
    }
}
