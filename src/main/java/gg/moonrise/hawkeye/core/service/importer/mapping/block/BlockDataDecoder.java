package gg.moonrise.hawkeye.core.service.importer.mapping.block;

import gg.moonrise.hawkeye.entity.importer.source.SourceHead;
import gg.moonrise.hawkeye.entity.payload.Payload;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jetbrains.annotations.NotNull;

/**
 * Turns what CoreProtect kept of a block beyond its state into the payload Hawkeye records for such a block itself.
 * The server's implementation is {@link ServerBlockDataDecoder}; tests pass their own. No method throws: what cannot
 * be decoded is empty and counted.
 */
public interface BlockDataDecoder {

    /** Decodes nothing. */
    BlockDataDecoder NONE = new BlockDataDecoder() {
        @Override
        public @NotNull Optional<Payload.Inventory> spawner(@NotNull String entity) {
            return Optional.empty();
        }

        @Override
        public @NotNull Optional<Payload.Inventory> head(@NotNull SourceHead head,
                @NotNull Function<UUID, Optional<String>> players) {
            return Optional.empty();
        }

        @Override
        public @NotNull Optional<Payload.Inventory> stored(@NotNull String material, byte @NotNull [] meta) {
            return Optional.empty();
        }

        @Override
        public long failures() {
            return 0;
        }
    };

    /**
     * A spawner's mob.
     *
     * @param entity the namespaced entity type
     * @return the spawner's data, or empty when the server has no such entity
     */
    @NotNull Optional<Payload.Inventory> spawner(@NotNull String entity);

    /**
     * A player head's owner and skin.
     *
     * @param head    the {@code skull} row
     * @param players the names of players by UUID, for the row holds either of the two
     * @return the head's data, or empty when neither owner nor skin can be used
     */
    @NotNull Optional<Payload.Inventory> head(@NotNull SourceHead head,
            @NotNull Function<UUID, Optional<String>> players);

    /**
     * What {@code block.meta} holds: a banner's patterns, a shulker box's items or a command block's command.
     *
     * @param material the block's namespaced material
     * @param meta     the blob
     * @return the block's data and items, or empty when it holds none or the material is no such block
     */
    @NotNull Optional<Payload.Inventory> stored(@NotNull String material, byte @NotNull [] meta);

    /**
     * How many blocks lost all or part of their data because it could not be decoded so far.
     *
     * @return the count
     */
    long failures();
}
