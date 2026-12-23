package gg.moonrise.hawkeye.core.service.importer.mapping.block;

import com.destroystokyo.paper.profile.PlayerProfile;
import gg.moonrise.hawkeye.core.service.importer.mapping.item.ItemExtras;
import gg.moonrise.hawkeye.core.service.importer.mapping.item.ServerItemDecoder;
import gg.moonrise.hawkeye.entity.importer.source.SourceHead;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.block.CommandBlock;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.banner.Pattern;
import org.bukkit.entity.EntityType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Builds the item that carries a block's data ({@code util.serialize.TileItems}) from what CoreProtect kept, without a
 * block in the world: the forms are those Hawkeye records itself, so a rollback, a restore and a lookup treat them
 * alike. A blob is a {@code BukkitObjectOutputStream}, read with the limits of {@link ServerItemDecoder}, or the
 * {@link CompactBlockMeta compact form}. What this server cannot rebuild is left out of the block, which is counted and
 * logged at DEBUG.
 */
@Slf4j
public final class ServerBlockDataDecoder implements BlockDataDecoder {

    /**
     * The most item bytes kept of one shulker box: a batch of imported events has to fit a segment's payload frame
     * ({@code Archive.PAYLOAD_BUDGET}) with one block above the budget.
     */
    public static final int MAX_BYTES = 8 * 1024 * 1024;

    /** The slots of a shulker box. */
    private static final int SHULKER_SLOTS = 27;

    /** Entity types CoreProtect wrote under names the game no longer has. */
    private static final Map<String, String> RENAMED = Map.of("minecraft:mushroom_cow", "minecraft:mooshroom",
            "minecraft:snowman", "minecraft:snow_golem", "minecraft:pig_zombie", "minecraft:zombified_piglin");

    private final AtomicLong failures = new AtomicLong();

    @Override
    public @NotNull Optional<Payload.Inventory> spawner(@NotNull String entity) {
        try {
            return Optional.of(data(spawnerItem(entity)));
        } catch (RuntimeException | LinkageError e) {
            return failed(BlockRowMapper.SPAWNER, e.toString(), e);
        }
    }

    /**
     * The item of a spawner.
     *
     * @param entity the namespaced entity type
     * @return a spawner with that mob
     * @throws IllegalArgumentException when the server has no such entity or a spawner cannot spawn it
     */
    @NotNull ItemStack spawnerItem(@NotNull String entity) {
        NamespacedKey key = NamespacedKey.fromString(RENAMED.getOrDefault(entity, entity));
        EntityType type = key == null ? null : Registry.ENTITY_TYPE.get(key);
        if (type == null) {
            throw new IllegalArgumentException("the server has no entity " + entity);
        }
        ItemStack item = new ItemStack(Material.SPAWNER);
        item.editMeta(BlockStateMeta.class, meta -> {
            if (meta.getBlockState() instanceof CreatureSpawner spawner) {
                spawner.setSpawnedType(type);
                meta.setBlockState(spawner);
            }
        });
        return item;
    }

    @Override
    public @NotNull Optional<Payload.Inventory> head(@NotNull SourceHead head,
            @NotNull Function<UUID, Optional<String>> players) {
        String block = "minecraft:player_head";
        try {
            Optional<PlayerProfile> profile = HeadProfiles.of(head, players);
            if (profile.isEmpty()) {
                return failed(block, "neither its owner nor its skin can be used", null);
            }
            ItemStack item = new ItemStack(Material.PLAYER_HEAD);
            item.editMeta(SkullMeta.class, meta -> meta.setPlayerProfile(profile.get()));
            return Optional.of(data(item));
        } catch (RuntimeException | LinkageError e) {
            return failed(block, e.toString(), e);
        }
    }

    @Override
    public @NotNull Optional<Payload.Inventory> stored(@NotNull String material, byte @NotNull [] meta) {
        try {
            if (material.endsWith("_banner")) {
                return banner(material, values(meta));
            }
            if (material.endsWith("shulker_box")) {
                return shulkerBox(material, values(meta));
            }
            if (material.endsWith("command_block")) {
                return commandBlock(material, values(meta));
            }
            return Optional.empty();
        } catch (IOException | ClassNotFoundException | RuntimeException | LinkageError e) {
            return failed(material, e.toString(), e);
        }
    }

    @Override
    public long failures() {
        return failures.get();
    }

    private static @NotNull List<?> values(byte @NotNull [] meta) throws IOException, ClassNotFoundException {
        if (meta.length > ServerItemDecoder.MAX_BYTES) {
            throw new IllegalArgumentException("a blob of " + meta.length + " bytes is too large");
        }
        Object root = CompactBlockMeta.matches(meta) ? CompactBlockMeta.read(meta) : ServerItemDecoder.read(meta);
        if (root instanceof List<?> values) {
            return values;
        }
        throw new IllegalArgumentException("the blob holds no list");
    }

    /** The base colour comes first and is the block's own; the pattern maps follow, bottom to top. */
    private @NotNull Optional<Payload.Inventory> banner(@NotNull String material, @NotNull List<?> values) {
        List<Pattern> patterns = new ArrayList<>();
        Problems problems = new Problems();
        for (Object value : values) {
            if (value instanceof Map<?, ?> map) {
                try {
                    patterns.add(ItemExtras.pattern(ItemExtras.stringKeys(map)));
                } catch (RuntimeException | LinkageError e) {
                    problems.add(e.toString());
                }
            }
        }
        problems.report(material);
        if (patterns.isEmpty()) {
            return Optional.empty();
        }
        ItemStack item = itemOf(material.replace("_wall_banner", "_banner"));
        item.editMeta(BannerMeta.class, meta -> meta.setPatterns(patterns));
        return Optional.of(data(item));
    }

    /** The items in slot order. CoreProtect does not tell the slots, so they fill the box from the first one on. */
    private @NotNull Optional<Payload.Inventory> shulkerBox(@NotNull String material, @NotNull List<?> values) {
        List<Payload.Slot> slots = new ArrayList<>();
        Problems problems = new Problems();
        long size = 0;
        for (Object value : values) {
            try {
                ItemStack item = ItemExtras.stored(ItemExtras.stringKeys(value));
                if (item.isEmpty()) {
                    continue;
                }
                byte[] bytes = ItemBytes.serialize(item);
                if (slots.size() == SHULKER_SLOTS || size + bytes.length > MAX_BYTES) {
                    problems.add("it holds more than a shulker box can");
                    continue;
                }
                size += bytes.length;
                slots.add(new Payload.Slot(slots.size(), bytes));
            } catch (RuntimeException | LinkageError e) {
                problems.add(e.toString());
            }
        }
        problems.report(material);
        return slots.isEmpty() ? Optional.empty() : Optional.of(new Payload.Inventory(slots));
    }

    private static @NotNull Optional<Payload.Inventory> commandBlock(@NotNull String material,
            @NotNull List<?> values) {
        if (values.isEmpty() || !(values.getFirst() instanceof String command) || command.isBlank()) {
            return Optional.empty();
        }
        ItemStack item = itemOf(material);
        item.editMeta(BlockStateMeta.class, meta -> {
            if (meta.getBlockState() instanceof CommandBlock block) {
                block.setCommand(command);
                meta.setBlockState(block);
            }
        });
        return Optional.of(data(item));
    }

    private static @NotNull ItemStack itemOf(@NotNull String material) {
        Material type = Material.matchMaterial(material);
        if (type == null || !type.isItem()) {
            throw new IllegalArgumentException("the server has no such block");
        }
        return new ItemStack(type);
    }

    private static @NotNull Payload.Inventory data(@NotNull ItemStack item) {
        return new Payload.Inventory(List.of(), ItemBytes.serialize(item));
    }

    private @NotNull Optional<Payload.Inventory> failed(@NotNull String material, @NotNull String reason,
            @Nullable Throwable error) {
        failures.incrementAndGet();
        log.debug("Could not decode the CoreProtect data of a {} block: {}", material, reason, error);
        return Optional.empty();
    }

    /** The parts of one block that were left out; the block counts once. */
    private final class Problems {

        private int count;
        private @Nullable String first;

        private void add(@NotNull String reason) {
            count++;
            if (first == null) {
                first = reason;
            }
        }

        private void report(@NotNull String material) {
            if (count > 0) {
                failures.incrementAndGet();
                log.debug("Left {} part(s) out of the CoreProtect data of a {} block: {}", count, material, first);
            }
        }
    }
}
