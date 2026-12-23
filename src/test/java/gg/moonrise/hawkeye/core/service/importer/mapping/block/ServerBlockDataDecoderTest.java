package gg.moonrise.hawkeye.core.service.importer.mapping.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.service.importer.mapping.item.ServerItemDecoder;
import gg.moonrise.hawkeye.entity.importer.source.SourceHead;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.nbt.NbtRoot;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import org.bukkit.DyeColor;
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
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.io.BukkitObjectOutputStream;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

/** What CoreProtect keeps of a block, in the forms its {@code BlockUtils#processMeta} and {@code skull} rows have. */
public class ServerBlockDataDecoderTest {

    private static final UUID ALEX = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final Function<UUID, Optional<String>> PLAYERS = uuid -> uuid.equals(ALEX) ? Optional.of("Alex")
            : Optional.empty();
    private static final String SKIN = "http://textures.minecraft.net/texture/ab12";
    private static final String BOX = "minecraft:shulker_box";

    private final ServerBlockDataDecoder decoder = new ServerBlockDataDecoder();

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aSpawnerGetsItsMobAlsoUnderANameTheGameDropped() {
        // MockBukkit's item bytes drop a spawner's mob, so the item is checked before serializing.
        assertEquals(EntityType.BLAZE, mob("minecraft:blaze"));
        assertEquals(EntityType.MOOSHROOM, mob("minecraft:mushroom_cow"));
        assertEquals(EntityType.TNT, mob("minecraft:primed_tnt"));
        assertTrue(decoder.spawner("minecraft:blaze").isPresent());
        assertEquals(0, decoder.failures());
        assertEquals(Optional.empty(), decoder.spawner("minecraft:no_such_mob"));
        assertEquals(1, decoder.failures());
    }

    @Test
    public void aHeadGetsItsOwnerAndSkinFromEveryFormCoreProtectWrote() {
        NbtTag alex = new NbtTag.NbtIntArray(new int[] {0, 0, 0, 10});
        String skin = Base64.getEncoder().encodeToString(("{\"textures\":{\"SKIN\":{\"url\":\"" + SKIN + "\"}}}")
                .getBytes(StandardCharsets.UTF_8));
        assertEquals(Map.of("name", text("Alex"), "id", alex, "properties", textures(Map.of("value", skin))),
                profile(ALEX.toString(), SKIN));
        assertEquals(Map.of("name", text("Alex"), "id", alex, "properties", textures(Map.of("value", "e30=",
                "signature", "c2ln"))), profile(ALEX.toString(), "profile:e30=:c2ln"));
        assertEquals(textures(Map.of("value", "e30=")), profile(ALEX.toString(), "profile:e30=").get("properties"));

        // A server looks the skin up for a UUID or a name alone; with both it takes the head for complete.
        assertEquals(Map.of("id", alex), profile(ALEX.toString(), null));
        assertEquals(Map.of("name", text("Notch")), profile("Notch", null));

        Map<String, NbtTag> decoration = profile(null, SKIN);
        assertEquals(Set.of("id", "properties"), decoration.keySet());
        assertEquals(decoration, profile(" ", SKIN), "the same head stays the same");
        assertEquals(0, decoder.failures());

        assertEquals(Map.of("name", text("Notch")), profile("Notch", "not a skin\"}"), "the owner is still good");
        assertEquals(Optional.empty(), decoder.head(new SourceHead("a name that is far too long", "profile:!"),
                PLAYERS));
        assertEquals(1, decoder.failures());
    }

    @Test
    public void aCommandBlockGetsItsCommandFromBothForms() throws IOException {
        // MockBukkit's item bytes drop the command, so the item is checked before serializing.
        BlockStateMeta meta = (BlockStateMeta) ServerBlockDataDecoder.commandBlockItem("minecraft:chain_command_block",
                "say hello world").getItemMeta();
        assertEquals("say hello world", ((CommandBlock) meta.getBlockState()).getCommand());

        // Written by CoreProtect 25's own BlockMetaCodec for the same command.
        byte[] compact = HexFormat.of().parseHex("43420101013c7361792068656c6c6f20776f726c64");
        for (byte[] stored : List.of(blob(List.of("say hello world")), compact)) {
            assertEquals(Material.CHAIN_COMMAND_BLOCK, data(decoder.stored("minecraft:chain_command_block", stored))
                    .getType());
        }
        assertEquals(Optional.empty(), decoder.stored("minecraft:command_block", blob(List.of(""))));
        assertEquals(0, decoder.failures());
    }

    @Test
    public void bannersReadTheSameInBothForms() throws IOException {
        List<Pattern> patterns = List.of(pattern(DyeColor.RED, "stripe_top"), pattern(DyeColor.BLUE, "creeper"));
        List<Object> values = new ArrayList<>(List.of(DyeColor.WHITE));
        patterns.forEach(pattern -> values.add(new HashMap<>(pattern.serialize())));

        // Written by CoreProtect 25's own BlockMetaCodec for the same banner.
        byte[] compact = HexFormat.of().parseHex("4342010200020e2a7374726970655f746f70000b1e6372656570657200");
        for (byte[] meta : List.of(blob(values), compact)) {
            ItemStack banner = data(decoder.stored("minecraft:white_wall_banner", meta));
            assertEquals(Material.WHITE_BANNER, banner.getType());
            assertEquals(patterns, ((BannerMeta) banner.getItemMeta()).getPatterns());
        }
        assertEquals(Optional.empty(), decoder.stored("minecraft:white_banner", blob(List.of(DyeColor.WHITE))),
                "a plain banner has no data");
        assertEquals(0, decoder.failures());
    }

    @Test
    public void aShulkerBoxGetsItsItemsInOrderFromBothForms() throws IOException {
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        ItemMeta meta = sword.getItemMeta();
        meta.displayName(Component.text("Excalibur"));
        sword.setItemMeta(meta);
        ItemStack sticks = new ItemStack(Material.STICK, 3);

        assertEquals(List.of(sticks, sword), items(decoder.stored("minecraft:red_shulker_box",
                blob(List.of(stored(sticks), stored(sword))))));

        // Written by CoreProtect 25's own BlockMetaCodec for three sticks and a sword without meta.
        byte[] compact = HexFormat.of().parseHex("434201030216737469636b0607ba41020500366469616d6f6e645f73776f7264020"
                + "7ba4102" + "0500");
        assertEquals(List.of(sticks, new ItemStack(Material.DIAMOND_SWORD)), items(decoder.stored(BOX, compact)));
        assertEquals(0, decoder.failures());
    }

    @Test
    public void whatCannotBeRebuiltIsLeftOutAndTheBlockCountedOnce() throws IOException {
        ItemStack stick = new ItemStack(Material.STICK);
        Map<Integer, Object> unknown = Map.of(0, new HashMap<>(Map.of("v", 4189, "type", "NO_SUCH_ITEM")), 1,
                new ArrayList<>());
        assertEquals(List.of(stick), items(decoder.stored(BOX, blob(List.of(unknown, unknown, stored(stick))))));
        assertEquals(1, decoder.failures());
        assertEquals(27, items(decoder.stored(BOX, blob(Collections.nCopies(28, stored(stick))))).size());
        assertEquals(2, decoder.failures());
        ItemStack large = new ItemStack(Material.STICK);
        large.editMeta(meta -> meta.displayName(Component.text("x".repeat(500_000))));
        long bytes = decoder.stored(BOX, blob(Collections.nCopies(27, stored(large)))).orElseThrow().slots().stream()
                .mapToLong(slot -> slot.item().length).sum();
        assertTrue(bytes > 1_000_000 && bytes <= ServerBlockDataDecoder.MAX_BYTES, "kept " + bytes);
        assertEquals(3, decoder.failures());

        Pattern stripe = pattern(DyeColor.RED, "stripe_top");
        ItemStack banner = data(decoder.stored("minecraft:white_banner", blob(List.of(DyeColor.WHITE,
                Map.of("color", "RED", "pattern", "minecraft:no_such_pattern"), new HashMap<>(stripe.serialize())))));
        assertEquals(List.of(stripe), ((BannerMeta) banner.getItemMeta()).getPatterns());
        assertEquals(4, decoder.failures());

        byte[] whole = blob(List.of(stored(stick)));
        assertEquals(Optional.empty(), decoder.stored(BOX, Arrays.copyOf(whole, whole.length / 2)));
        assertEquals(Optional.empty(), decoder.stored(BOX, new byte[] {'C', 'B', 2, 3, 0}), "a later version");
        assertEquals(Optional.empty(), decoder.stored(BOX, Arrays.copyOf(whole, ServerItemDecoder.MAX_BYTES + 1)));
        assertEquals(7, decoder.failures());
        assertEquals(Optional.empty(), decoder.stored("minecraft:stone", whole), "no block that keeps any");
        assertEquals(7, decoder.failures());
    }

    private @NotNull EntityType mob(@NotNull String entity) {
        BlockStateMeta meta = (BlockStateMeta) decoder.spawnerItem(entity).getItemMeta();
        return ((CreatureSpawner) meta.getBlockState()).getSpawnedType();
    }

    /** The profile component of a head's item. */
    private @NotNull Map<String, NbtTag> profile(String owner, String skin) {
        Payload.Inventory head = decoder.head(new SourceHead(owner, skin), PLAYERS).orElseThrow();
        NbtTag.NbtCompound item = NbtRoot.read(head.data()).compound();
        assertEquals(Optional.of(text("minecraft:player_head")), item.get("id"));
        return item.compound("components").flatMap(components -> components.compound("minecraft:profile"))
                .orElseThrow().values();
    }

    private static @NotNull NbtTag textures(@NotNull Map<String, String> values) {
        Map<String, NbtTag> property = new HashMap<>(Map.of("name", text("textures")));
        values.forEach((key, value) -> property.put(key, text(value)));
        return NbtTag.NbtList.of(NbtTag.COMPOUND, new NbtTag.NbtCompound(property));
    }

    private static @NotNull NbtTag text(@NotNull String value) {
        return new NbtTag.NbtString(value);
    }

    /** The item that carries a block's data. */
    private @NotNull ItemStack data(@NotNull Optional<Payload.Inventory> decoded) {
        assertTrue(decoded.isPresent(), "the data decodes (failures: " + decoder.failures() + ")");
        assertEquals(List.of(), decoded.get().slots());
        return ItemBytes.deserialize(decoded.get().data());
    }

    /** A block's items, which fill its slots from the first on. */
    private @NotNull List<ItemStack> items(@NotNull Optional<Payload.Inventory> decoded) {
        assertTrue(decoded.isPresent(), "the items decode (failures: " + decoder.failures() + ")");
        List<ItemStack> items = new ArrayList<>();
        for (Payload.Slot slot : decoded.get().slots()) {
            assertEquals(items.size(), slot.index());
            items.add(ItemBytes.deserialize(slot.item()));
        }
        return items;
    }

    private static @NotNull Pattern pattern(@NotNull DyeColor colour, @NotNull String name) {
        return new Pattern(colour, Registry.BANNER_PATTERN.getOrThrow(NamespacedKey.minecraft(name)));
    }

    /** An item in a box, as CoreProtect's {@code ItemUtils#serializeItemStackLegacy} writes it. */
    private static @NotNull Map<Integer, Object> stored(@NotNull ItemStack item) {
        List<Object> lists = new ArrayList<>();
        if (item.hasItemMeta()) {
            lists.add(new ArrayList<>(List.of(new HashMap<>(item.getItemMeta().serialize()))));
        }
        ItemStack plain = item.clone();
        plain.setItemMeta(null);
        Map<Integer, Object> map = new HashMap<>();
        map.put(0, new HashMap<>(plain.serialize()));
        map.put(1, lists);
        return map;
    }

    @SuppressWarnings("deprecation")
    private static byte @NotNull [] blob(@NotNull List<?> values) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (BukkitObjectOutputStream out = new BukkitObjectOutputStream(bytes)) {
            out.writeObject(new ArrayList<>(values));
        }
        return bytes.toByteArray();
    }
}
