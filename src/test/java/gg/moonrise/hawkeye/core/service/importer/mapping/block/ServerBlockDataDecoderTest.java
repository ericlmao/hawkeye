package gg.moonrise.hawkeye.core.service.importer.mapping.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import gg.moonrise.hawkeye.entity.importer.source.SourceHead;
import gg.moonrise.hawkeye.entity.payload.Payload;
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
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.banner.Pattern;
import org.bukkit.entity.EntityType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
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
        assertTrue(decoder.spawner("minecraft:blaze").isPresent());
        assertEquals(0, decoder.failures());
        assertEquals(Optional.empty(), decoder.spawner("minecraft:no_such_mob"));
        assertEquals(1, decoder.failures());
    }

    @Test
    public void aHeadGetsItsOwnerAndSkinFromEveryFormCoreProtectWrote() {
        PlayerProfile byUuid = profile(ALEX.toString(), SKIN);
        assertEquals(ALEX, byUuid.getId());
        assertEquals("Alex", byUuid.getName());
        assertEquals("{\"textures\":{\"SKIN\":{\"url\":\"" + SKIN + "\"}}}", new String(Base64.getDecoder().decode(
                textures(byUuid).getValue()), StandardCharsets.UTF_8));

        PlayerProfile byName = profile("Notch", null);
        assertEquals("Notch", byName.getName());
        assertEquals(Set.of(), byName.getProperties());

        PlayerProfile signed = profile(ALEX.toString(), "profile:e30=:c2ln");
        assertEquals(new ProfileProperty("textures", "e30=", "c2ln"), textures(signed));
        assertNull(textures(profile(ALEX.toString(), "profile:e30=")).getSignature());

        PlayerProfile decoration = profile(null, SKIN);
        assertNull(decoration.getName());
        assertEquals("textures", textures(decoration).getName());
        assertEquals(decoration.getId(), profile(" ", SKIN).getId(), "the same head stays the same");
        assertEquals(0, decoder.failures());

        assertEquals(Set.of(), profile("Notch", "not a skin\"}").getProperties(), "the owner is still good");
        assertEquals(Optional.empty(), decoder.head(new SourceHead("a name that is far too long", "profile:!"),
                PLAYERS));
        assertEquals(1, decoder.failures());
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

        Pattern stripe = pattern(DyeColor.RED, "stripe_top");
        ItemStack banner = data(decoder.stored("minecraft:white_banner", blob(List.of(DyeColor.WHITE,
                Map.of("color", "RED", "pattern", "minecraft:no_such_pattern"), new HashMap<>(stripe.serialize())))));
        assertEquals(List.of(stripe), ((BannerMeta) banner.getItemMeta()).getPatterns());
        assertEquals(3, decoder.failures());

        byte[] whole = blob(List.of(stored(stick)));
        assertEquals(Optional.empty(), decoder.stored(BOX, Arrays.copyOf(whole, whole.length / 2)));
        assertEquals(Optional.empty(), decoder.stored(BOX, new byte[] {'C', 'B', 2, 3, 0}), "a later version");
        assertEquals(5, decoder.failures());
        assertEquals(Optional.empty(), decoder.stored("minecraft:stone", whole), "no block that keeps any");
        assertEquals(5, decoder.failures());
    }

    private @NotNull EntityType mob(@NotNull String entity) {
        BlockStateMeta meta = (BlockStateMeta) decoder.spawnerItem(entity).getItemMeta();
        return ((CreatureSpawner) meta.getBlockState()).getSpawnedType();
    }

    private @NotNull PlayerProfile profile(String owner, String skin) {
        return ((SkullMeta) data(decoder.head(new SourceHead(owner, skin), PLAYERS)).getItemMeta()).getPlayerProfile();
    }

    private static @NotNull ProfileProperty textures(@NotNull PlayerProfile profile) {
        assertEquals(1, profile.getProperties().size());
        return profile.getProperties().iterator().next();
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
