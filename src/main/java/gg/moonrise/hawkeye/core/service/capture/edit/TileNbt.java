package gg.moonrise.hawkeye.core.service.capture.edit;

import gg.moonrise.hawkeye.core.service.capture.text.SignText;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignSides;
import gg.moonrise.hawkeye.entity.payload.SignStyle;
import gg.moonrise.hawkeye.util.nbt.NbtRoot;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import gg.moonrise.hawkeye.util.nbt.NbtTag.NbtCompound;
import gg.moonrise.hawkeye.util.serialize.NbtText;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What a block entity holds, read from its NBT instead of from the world: an edit replaces blocks on threads that
 * may not touch the world, and an edit tool hands over the NBT of both sides. The result is the payload
 * {@code BlockContents} would record for the same block: its items slot by slot, its own data as the item that
 * places it ({@code TileItems}), or a sign's text and style. Unlike a broken block, a replaced one drops nothing,
 * so the bees of a hive and the food on a campfire are kept too.
 */
final class TileNbt {

    /** The data version of Minecraft 1.21.5, where text components in NBT stopped being JSON strings. */
    private static final int TEXT_AS_NBT = 4325;
    private static final String CUSTOM_NAME = "CustomName";
    private static final String PLUGIN_DATA = "PublicBukkitValues";
    /** Where the block entity is and what it is called: part of the event, not of its data. */
    private static final Set<String> PLACE = Set.of("id", "x", "y", "z", "keepPacked");
    /** Block entities whose own data is always worth keeping, by the block (the wall and coloured kinds apart). */
    private static final Set<String> ALWAYS = Set.of("spawner", "trial_spawner", "vault", "command_block",
            "chain_command_block", "repeating_command_block", "structure_block", "jigsaw", "beacon",
            "suspicious_sand", "suspicious_gravel", "decorated_pot", "beehive", "bee_nest");
    /** Keys that make any other block entity's data worth keeping: a name, a lock, plugin data, unopened loot. */
    private static final List<String> MARKS = List.of(CUSTOM_NAME, "lock", "Lock", PLUGIN_DATA, "LootTable");

    /**
     * Block entity data the server keeps in a component of its own on the item that places the block. It takes these
     * from the components alone: without them, a name or a lock in the block entity's data is dropped.
     */
    private static final Map<String, String> COMPONENTS = Map.of(CUSTOM_NAME, "minecraft:custom_name",
            "lock", "minecraft:lock", "Lock", "minecraft:lock", "sherds", "minecraft:pot_decorations",
            "bees", "minecraft:bees");

    private final @NotNull String block;
    private final @NotNull String item;
    private final int dataVersion;

    private TileNbt(@NotNull String block, @NotNull String item, int dataVersion) {
        this.block = block;
        this.item = item;
        this.dataVersion = dataVersion;
    }

    /**
     * Reads a block entity.
     *
     * @param block       the block's key without its namespace ({@code oak_wall_sign})
     * @param item        the namespaced key of the item that places the block
     * @param tile        the block entity's uncompressed NBT, as this server's version writes it
     * @param dataVersion the server's data version
     * @return the payload, or empty when the block entity holds nothing worth keeping
     * @throws RuntimeException when the NBT cannot be read
     */
    static @NotNull Optional<Payload> payload(@NotNull String block, @NotNull String item, byte @NotNull [] tile,
            int dataVersion) {
        return new TileNbt(block, item, dataVersion).payload(NbtRoot.read(tile).compound());
    }

    private @NotNull Optional<Payload> payload(@NotNull NbtCompound tile) {
        if (tile.compound("front_text").isPresent() || tile.compound("back_text").isPresent()) {
            return sign(tile);
        }
        Map<String, NbtTag> own = new LinkedHashMap<>(tile.values());
        own.keySet().removeAll(PLACE);
        List<Payload.Slot> slots = takeSlots(own);
        byte[] data = data(own, tile);
        return slots.isEmpty() && data.length == 0 ? Optional.empty() : Optional.of(new Payload.Inventory(slots, data));
    }

    /** Takes the items out of a block entity's NBT: everything the block's inventory shows as a slot. */
    private @NotNull List<Payload.Slot> takeSlots(@NotNull Map<String, NbtTag> own) {
        List<Payload.Slot> slots = new ArrayList<>();
        // The food on a campfire is not an inventory: it stays with the block's own data.
        if (!block.endsWith("campfire") && own.remove("Items") instanceof NbtTag.NbtList items) {
            for (NbtTag entry : items.values()) {
                if (entry instanceof NbtCompound stack) {
                    addSlot(slots, number(stack, "Slot"), stack);
                }
            }
        }
        String single = switch (block) {
            case "jukebox" -> "RecordItem";
            case "lectern" -> "Book";
            case "decorated_pot" -> "item";
            default -> null;
        };
        if (single != null && own.remove(single) instanceof NbtCompound stack) {
            addSlot(slots, 0, stack);
        }
        return slots;
    }

    private void addSlot(@NotNull List<Payload.Slot> slots, int index, @NotNull NbtCompound stack) {
        if (index < 0 || stack.get("id").isEmpty()) {
            return;
        }
        Map<String, NbtTag> values = new LinkedHashMap<>(stack.values());
        values.remove("Slot");
        slots.add(new Payload.Slot(index, stack(values)));
    }

    /** The block's own data as the item that places it, or nothing. */
    private byte @NotNull [] data(@NotNull Map<String, NbtTag> own, @NotNull NbtCompound tile) {
        Map<String, NbtTag> components = new LinkedHashMap<>();
        if (block.endsWith("_head") || block.endsWith("_skull")) {
            move(own, "profile", components, "minecraft:profile");
            move(own, "note_block_sound", components, "minecraft:note_block_sound");
            addPluginData(own, components);
        } else if (block.endsWith("_banner")) {
            move(own, "patterns", components, "minecraft:banner_patterns");
            move(own, CUSTOM_NAME, components, "minecraft:custom_name");
            addPluginData(own, components);
        } else if (ALWAYS.contains(block) || hasFood(own) || MARKS.stream().anyMatch(own::containsKey)) {
            Map<String, NbtTag> data = new LinkedHashMap<>();
            data.put("id", tile.get("id").orElseGet(this::blockEntity));
            data.putAll(own);
            components.put("minecraft:block_entity_data", new NbtCompound(data));
            COMPONENTS.forEach((key, component) -> move(own, key, components, component));
            addLoot(own, components);
            addFood(own, components);
        }
        if (components.isEmpty()) {
            return new byte[0];
        }
        Map<String, NbtTag> stack = new LinkedHashMap<>();
        stack.put("id", new NbtTag.NbtString(item));
        stack.put("count", new NbtTag.NbtInt(1));
        stack.put("components", new NbtCompound(components));
        return stack(stack);
    }

    /** The block entity's id when the NBT names none (typed by hand): the block's, for all but a few blocks. */
    private @NotNull NbtTag blockEntity() {
        String id = switch (block) {
            case "spawner" -> "mob_spawner";
            case "suspicious_sand", "suspicious_gravel" -> "brushable_block";
            case "chain_command_block", "repeating_command_block" -> "command_block";
            case "bee_nest" -> "beehive";
            case "soul_campfire" -> "campfire";
            default -> block.endsWith("shulker_box") ? "shulker_box" : block;
        };
        return new NbtTag.NbtString("minecraft:" + id);
    }

    private static void move(@NotNull Map<String, NbtTag> from, @NotNull String key, @NotNull Map<String, NbtTag> to,
            @NotNull String component) {
        NbtTag value = from.get(key);
        if (value != null && !(value instanceof NbtTag.NbtList list && list.values().isEmpty())) {
            to.put(component, value);
        }
    }

    private static void addPluginData(@NotNull Map<String, NbtTag> own, @NotNull Map<String, NbtTag> components) {
        if (own.get(PLUGIN_DATA) instanceof NbtCompound data && !data.values().isEmpty()) {
            components.put("minecraft:custom_data", new NbtCompound(Map.of(PLUGIN_DATA, data)));
        }
    }

    private static void addLoot(@NotNull Map<String, NbtTag> own, @NotNull Map<String, NbtTag> components) {
        NbtTag table = own.get("LootTable");
        if (table != null) {
            NbtTag seed = own.getOrDefault("LootTableSeed", new NbtTag.NbtLong(0));
            components.put("minecraft:container_loot", new NbtCompound(Map.of("loot_table", table, "seed", seed)));
        }
    }

    private boolean hasFood(@NotNull Map<String, NbtTag> own) {
        return block.endsWith("campfire") && own.get("Items") instanceof NbtTag.NbtList items
                && !items.values().isEmpty();
    }

    /** The food on a campfire, the one kind of items still among the block's own data. */
    private static void addFood(@NotNull Map<String, NbtTag> own, @NotNull Map<String, NbtTag> components) {
        if (!(own.get("Items") instanceof NbtTag.NbtList items)) {
            return;
        }
        List<NbtTag> slots = new ArrayList<>();
        for (NbtTag entry : items.values()) {
            if (entry instanceof NbtCompound stack && number(stack, "Slot") >= 0) {
                Map<String, NbtTag> food = new LinkedHashMap<>(stack.values());
                food.remove("Slot");
                slots.add(new NbtCompound(Map.of("slot", new NbtTag.NbtInt(number(stack, "Slot")),
                        "item", new NbtCompound(food))));
            }
        }
        if (!slots.isEmpty()) {
            components.put("minecraft:container", new NbtTag.NbtList(NbtTag.COMPOUND, slots));
        }
    }

    /** A stack in the form Paper reads items from ({@code ItemBytes}). */
    private byte @NotNull [] stack(@NotNull Map<String, NbtTag> values) {
        Map<String, NbtTag> stack = new LinkedHashMap<>();
        stack.put("DataVersion", new NbtTag.NbtInt(dataVersion));
        stack.putAll(values);
        return new NbtRoot("", new NbtCompound(stack)).write();
    }

    private @NotNull Optional<Payload> sign(@NotNull NbtCompound tile) {
        NbtCompound front = tile.compound("front_text").orElse(null);
        NbtCompound back = tile.compound("back_text").orElse(null);
        SignSides sides = new SignSides(lines(front), lines(back));
        SignStyle style = new SignStyle(color(front), flag(front, "has_glowing_text"), color(back),
                flag(back, "has_glowing_text"), flag(tile, "is_waxed"));
        byte[] data = tile.values().get(PLUGIN_DATA) instanceof NbtCompound values && !values.values().isEmpty()
                ? new NbtRoot("", values).write() : new byte[0];
        return sides.isEmpty() && style.equals(SignStyle.PLAIN) && data.length == 0 ? Optional.empty()
                : Optional.of(new Payload.Sign(sides, SignSides.EMPTY, style, data));
    }

    private @NotNull List<String> lines(@Nullable NbtCompound side) {
        if (side == null || !(side.values().get("messages") instanceof NbtTag.NbtList messages)) {
            return List.of();
        }
        return SignText.lines(messages.values().stream().map(this::line).toList());
    }

    private @NotNull Component line(@NotNull NbtTag message) {
        if (dataVersion >= TEXT_AS_NBT && NbtText.unwrap(message) instanceof NbtTag.NbtString plain) {
            // Plain text, even when it looks like JSON ("[1]").
            return Component.text(plain.value());
        }
        return NbtText.textWithClicks(message).orElse(Component.empty());
    }

    private static @NotNull String color(@Nullable NbtCompound side) {
        return side != null && side.values().get("color") instanceof NbtTag.NbtString color ? color.value()
                : SignStyle.PLAIN.frontColor();
    }

    private static boolean flag(@Nullable NbtCompound tag, @NotNull String key) {
        return tag != null && number(tag, key) > 0;
    }

    private static int number(@NotNull NbtCompound tag, @NotNull String key) {
        return switch (tag.values().get(key)) {
            case NbtTag.NbtByte value -> value.value();
            case NbtTag.NbtShort value -> value.value();
            case NbtTag.NbtInt value -> value.value();
            case null, default -> -1;
        };
    }
}
