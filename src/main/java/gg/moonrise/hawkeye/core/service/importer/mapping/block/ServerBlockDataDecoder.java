package gg.moonrise.hawkeye.core.service.importer.mapping.block;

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

    /**
     * Other names of entities: CoreProtect writes Bukkit's, which differed from the game's until 1.20.5, and a few of
     * the game's own changed since. Used for a name the server does not know.
     */
    private static final Map<String, String> RENAMED = Map.ofEntries(Map.entry("mushroom_cow", "mooshroom"),
            Map.entry("snowman", "snow_golem"), Map.entry("pig_zombie", "zombified_piglin"),
            Map.entry("zombie_pigman", "zombified_piglin"), Map.entry("primed_tnt", "tnt"),
            Map.entry("ender_crystal", "end_crystal"), Map.entry("minecart_chest", "chest_minecart"),
            Map.entry("minecart_command", "command_block_minecart"),
            Map.entry("minecart_furnace", "furnace_minecart"), Map.entry("minecart_hopper", "hopper_minecart"),
            Map.entry("minecart_mob_spawner", "spawner_minecart"), Map.entry("minecart_tnt", "tnt_minecart"),
            Map.entry("dropped_item", "item"), Map.entry("firework", "firework_rocket"),
            Map.entry("thrown_exp_bottle", "experience_bottle"), Map.entry("lightning", "lightning_bolt"),
            Map.entry("ender_signal", "eye_of_ender"), Map.entry("leash_hitch", "leash_knot"),
            Map.entry("fishing_hook", "fishing_bobber"), Map.entry("splash_potion", "potion"),
            Map.entry("potion", "splash_potion"), Map.entry("boat", "oak_boat"),
            Map.entry("chest_boat", "oak_chest_boat"));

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
        EntityType type = entityType(entity).or(() -> Optional.ofNullable(RENAMED.get(entity.substring(
                entity.indexOf(':') + 1))).flatMap(ServerBlockDataDecoder::entityType)).orElseThrow(() ->
                new IllegalArgumentException("the server has no entity " + entity));
        ItemStack item = new ItemStack(Material.SPAWNER);
        item.editMeta(BlockStateMeta.class, meta -> {
            if (meta.getBlockState() instanceof CreatureSpawner spawner) {
                spawner.setSpawnedType(type);
                meta.setBlockState(spawner);
            }
        });
        return item;
    }

    private static @NotNull Optional<EntityType> entityType(@NotNull String name) {
        return Optional.ofNullable(NamespacedKey.fromString(name)).map(Registry.ENTITY_TYPE::get);
    }

    @Override
    public @NotNull Optional<Payload.Inventory> head(@NotNull SourceHead head,
            @NotNull Function<UUID, Optional<String>> players) {
        String block = "minecraft:player_head";
        try {
            Optional<byte[]> item = HeadItem.of(head, players);
            return item.isEmpty() ? failed(block, "neither its owner nor its skin can be used", null)
                    : Optional.of(new Payload.Inventory(List.of(), item.get()));
        } catch (RuntimeException e) {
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
            if (slots.size() == SHULKER_SLOTS) {
                problems.add("it holds more than a shulker box can");
                break;
            }
            try {
                ItemStack item = ItemExtras.stored(ItemExtras.stringKeys(value));
                if (item.isEmpty()) {
                    continue;
                }
                byte[] bytes = ItemBytes.serialize(item);
                if (size + bytes.length > MAX_BYTES) {
                    problems.add("its items are too large");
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
        return values.isEmpty() || !(values.getFirst() instanceof String command) || command.isBlank()
                ? Optional.empty() : Optional.of(data(commandBlockItem(material, command)));
    }

    /**
     * The item of a command block.
     *
     * @param material the block's namespaced material
     * @param command  its command
     * @return a command block with that command
     */
    static @NotNull ItemStack commandBlockItem(@NotNull String material, @NotNull String command) {
        ItemStack item = itemOf(material);
        item.editMeta(BlockStateMeta.class, meta -> {
            if (meta.getBlockState() instanceof CommandBlock block) {
                block.setCommand(command);
                meta.setBlockState(block);
            }
        });
        return item;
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
