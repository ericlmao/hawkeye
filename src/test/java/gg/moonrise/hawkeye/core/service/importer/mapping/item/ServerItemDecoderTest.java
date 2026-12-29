package gg.moonrise.hawkeye.core.service.importer.mapping.item;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.profile.PlayerProfile;
import gg.moonrise.hawkeye.util.serialize.ItemBytes;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.FireworkEffect;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.banner.Pattern;
import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.FireworkEffectMeta;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.SuspiciousStewMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.profile.PlayerProfileMock;

/**
 * CoreProtect's item blobs, built the way its {@code ItemMetaHandler} writes them, decoded on
 * MockBukkit.
 */
public class ServerItemDecoderTest {

    /**
     * A list of one modifier map ({@code amount}, {@code name}, {@code slot}, {@code uuid}, {@code operation}) under
     * {@code Attribute.GENERIC_ATTACK_DAMAGE}, written by a {@code BukkitObjectOutputStream} of Paper 1.21.1.
     */
    private static final String CONSTANT_KEYS = "aced0005737200136a6176612e7574696c2e41727261794c6973747881d21d99c7619d03000149000473697a657870000000"
                + "017704000000017371007e000000000001770400000001737200116a6176612e7574696c2e486173684d61700507dac1c316"
                + "60d103000246000a6c6f6164466163746f724900097468726573686f6c6478703f4000000000000c77080000001000000001"
                + "7400096d6f646966696572737371007e0000000000017704000000017371007e00033f4000000000000c7708000000100000"
                + "00017e72001e6f72672e62756b6b69742e6174747269627574652e4174747269627574650000000000000000120000787200"
                + "0e6a6176612e6c616e672e456e756d0000000000000000120000787074001547454e455249435f41545441434b5f44414d41"
                + "4745737200176a6176612e7574696c2e4c696e6b6564486173684d617034c04e5c106cc0fb0200015a000b6163636573734f"
                + "726465727871007e00033f4000000000000c77080000001000000005740006616d6f756e74737200106a6176612e6c616e67"
                + "2e446f75626c6580b3c24a296bfb0402000144000576616c7565787200106a6176612e6c616e672e4e756d62657286ac951d"
                + "0b94e08b0200007870400c0000000000007400046e616d657400056578747261740004736c6f7474000448414e4474000475"
                + "75696474002430303030303030302d303030302d303030312d303030302d3030303030303030303030327400096f70657261"
                + "74696f6e737200116a6176612e6c616e672e496e746567657212e2a0a4f781873802000149000576616c75657871007e0010"
                + "0000000078007878787878";

    private final ServerItemDecoder decoder = new ServerItemDecoder();

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aNamedEnchantedItemKeepsItsMeta() throws IOException {
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        ItemMeta meta = sword.getItemMeta();
        meta.displayName(Component.text("Excalibur"));
        meta.lore(List.of(Component.text("old")));
        meta.addEnchant(Enchantment.SHARPNESS, 5, true);
        sword.setItemMeta(meta);

        ItemStack decoded = decoded("minecraft:diamond_sword", blob(lists(List.of(meta.serialize()))));

        assertEquals(Material.DIAMOND_SWORD, decoded.getType());
        assertEquals(1, decoded.getAmount());
        assertEquals(Component.text("Excalibur"), decoded.getItemMeta().displayName());
        assertEquals(List.of(Component.text("old")), decoded.getItemMeta().lore());
        assertEquals(5, decoded.getEnchantmentLevel(Enchantment.SHARPNESS));
        assertEquals(0, decoder.failures());

        ItemMeta wandMeta = new ItemStack(Material.STICK).getItemMeta();
        wandMeta.displayName(Component.text("Wand"));
        ItemStack wand = decoded("minecraft:stick", blob(lists(List.of(wandMeta.serialize()),
                List.of(map("slot", 3)), List.of(map("facing", "NORTH")), List.of())));
        assertEquals(Component.text("Wand"), wand.getItemMeta().displayName(), "bookkeeping lists are ignored");
        assertEquals(Optional.empty(), decoder.decode("minecraft:stone", blob(new ArrayList<>())),
                "an item without components has no payload");
        assertEquals(0, decoder.failures());
    }

    @Test
    public void aPotionGetsItsColourAndCustomEffects() throws IOException {
        PotionMeta base = (PotionMeta) new ItemStack(Material.POTION).getItemMeta();
        PotionEffect speed = new PotionEffect(PotionEffectType.SPEED, 200, 1);
        PotionEffect haste = new PotionEffect(PotionEffectType.HASTE, 100, 0);

        // MockBukkit's item bytes drop a potion's colour, so the rebuilt item is checked before serializing.
        ItemStack decoded = rebuilt("minecraft:potion", blob(lists(List.of(base.serialize(),
                Color.fromRGB(0x123456).serialize()), List.of(speed.serialize()), List.of(haste.serialize()))));

        PotionMeta meta = (PotionMeta) decoded.getItemMeta();
        assertEquals(Color.fromRGB(0x123456), meta.getColor());
        assertEquals(List.of(speed, haste), meta.getCustomEffects());
    }

    @Test
    @SuppressWarnings("deprecation")
    public void leatherStewBannerAndMapExtrasAreReapplied() throws IOException {
        LeatherArmorMeta leather = (LeatherArmorMeta) new ItemStack(Material.LEATHER_HELMET).getItemMeta();
        ItemStack helmet = decoded("minecraft:leather_helmet", blob(lists(List.of(leather.serialize()),
                List.of(Color.fromRGB(0xAA0000).serialize()))));
        assertEquals(Color.fromRGB(0xAA0000), ((LeatherArmorMeta) helmet.getItemMeta()).getColor());

        SuspiciousStewMeta stewMeta = (SuspiciousStewMeta) new ItemStack(Material.SUSPICIOUS_STEW).getItemMeta();
        PotionEffect night = new PotionEffect(PotionEffectType.NIGHT_VISION, 100, 0);
        ItemStack stew = decoded("minecraft:suspicious_stew", blob(lists(List.of(stewMeta.serialize()),
                List.of(night.serialize()))));
        assertEquals(List.of(night), ((SuspiciousStewMeta) stew.getItemMeta()).getCustomEffects());

        BannerMeta bannerMeta = (BannerMeta) new ItemStack(Material.WHITE_BANNER).getItemMeta();
        Pattern stripe = new Pattern(DyeColor.RED, Registry.BANNER_PATTERN.getOrThrow(
                NamespacedKey.minecraft("stripe_top")));
        ItemStack banner = decoded("minecraft:white_banner", blob(lists(List.of(bannerMeta.serialize()),
                List.of(stripe.serialize()))));
        assertEquals(List.of(stripe), ((BannerMeta) banner.getItemMeta()).getPatterns());

        MapMeta mapMeta = (MapMeta) new ItemStack(Material.FILLED_MAP).getItemMeta();
        ItemStack filledMap = decoded("minecraft:filled_map", blob(lists(List.of(mapMeta.serialize()),
                List.of(Color.fromRGB(0x00FF00).serialize()))));
        assertEquals(Color.fromRGB(0x00FF00), ((MapMeta) filledMap.getItemMeta()).getColor());
    }

    @Test
    public void aFireworkRocketOrStarGetsItsEffects() throws IOException {
        FireworkMeta base = (FireworkMeta) new ItemStack(Material.FIREWORK_ROCKET).getItemMeta();
        base.setPower(2);
        FireworkEffect ball = FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE).withColor(Color.RED)
                .build();
        FireworkEffect star = FireworkEffect.builder().with(FireworkEffect.Type.STAR).flicker(true).trail(true)
                .withColor(Color.BLUE, Color.WHITE).withFade(Color.YELLOW).build();
        List<List<Map<String, Object>>> lists = lists(List.of(base.serialize()));
        lists.addAll(effectLists(ball));
        lists.addAll(effectLists(star));
        lists.add(new ArrayList<>(List.of(map("slot", 0))));

        ItemStack decoded = decoded("minecraft:firework_rocket", blob(lists));

        FireworkMeta meta = (FireworkMeta) decoded.getItemMeta();
        assertEquals(2, meta.getPower());
        assertEquals(List.of(ball, star), meta.getEffects());

        FireworkEffectMeta starBase = (FireworkEffectMeta) new ItemStack(Material.FIREWORK_STAR).getItemMeta();
        FireworkEffect creeper = FireworkEffect.builder().with(FireworkEffect.Type.CREEPER).withColor(Color.LIME)
                .withFade(Color.BLACK).build();
        List<List<Map<String, Object>>> starLists = lists(List.of(starBase.serialize()));
        starLists.addAll(effectLists(creeper));
        ItemStack fireworkStar = decoded("minecraft:firework_star", blob(starLists));
        assertEquals(creeper, ((FireworkEffectMeta) fireworkStar.getItemMeta()).getEffect());
    }

    @Test
    public void aBundleGetsItsItemsAndACrossbowItsChargedProjectiles() throws IOException {
        BundleMeta base = (BundleMeta) new ItemStack(Material.BUNDLE).getItemMeta();
        ItemStack gem = new ItemStack(Material.DIAMOND);
        ItemMeta gemMeta = gem.getItemMeta();
        gemMeta.displayName(Component.text("Gem"));
        gem.setItemMeta(gemMeta);
        ItemStack stone = new ItemStack(Material.STONE, 5);

        ItemStack decoded = decoded("minecraft:bundle", blob(lists(List.of(base.serialize()),
                List.of(contained(stone, lists()), contained(gem, lists(List.of(gemMeta.serialize())))))));

        assertEquals(List.of(stone, gem), ((BundleMeta) decoded.getItemMeta()).getItems());

        CrossbowMeta crossbow = (CrossbowMeta) new ItemStack(Material.CROSSBOW).getItemMeta();
        crossbow.displayName(Component.text("Bolt thrower"));
        ItemStack arrow = new ItemStack(Material.ARROW);
        ItemStack spectral = new ItemStack(Material.SPECTRAL_ARROW);
        // Paper 1.21.4 wrote the items inside as {v, type}; newer servers write a schema_version map instead.
        ItemStack loaded = decoded("minecraft:crossbow", blob(lists(List.of(crossbow.serialize()),
                List.of(contained1214("ARROW"), contained1214("SPECTRAL_ARROW")))));
        CrossbowMeta meta = (CrossbowMeta) loaded.getItemMeta();
        assertEquals(Component.text("Bolt thrower"), meta.displayName());
        assertEquals(List.of(arrow, spectral), meta.getChargedProjectiles());
    }

    @Test
    public void anItemInsideThatTheServerCannotRebuildOrHoldIsLeftOut() throws IOException {
        BundleMeta base = (BundleMeta) new ItemStack(Material.BUNDLE).getItemMeta();
        ItemStack stone = new ItemStack(Material.STONE);

        ItemStack decoded = decoded("minecraft:bundle", blob(lists(List.of(base.serialize()),
                List.of(contained1214("NO_SUCH_ITEM"), contained(stone, lists())))));

        assertEquals(List.of(stone), ((BundleMeta) decoded.getItemMeta()).getItems());
        assertEquals(0, decoder.failures());

        // Paper casts "type" to a String unchecked, so a number ends in a ClassCastException.
        Map<String, Object> item = new HashMap<>();
        item.put("v", 4189);
        item.put("type", 42);
        Map<String, Object> malformed = new HashMap<>();
        malformed.put("0", item);
        malformed.put("1", new ArrayList<>());
        ItemStack withMalformed = decoded("minecraft:bundle", blob(lists(List.of(base.serialize()),
                List.of(malformed, contained(stone, lists())))));
        assertEquals(List.of(stone), ((BundleMeta) withMalformed.getItemMeta()).getItems(), "a malformed map");

        CrossbowMeta crossbow = (CrossbowMeta) new ItemStack(Material.CROSSBOW).getItemMeta();
        ItemStack loaded = decoded("minecraft:crossbow", blob(lists(List.of(crossbow.serialize()),
                List.of(contained1214("STONE"), contained1214("ARROW")))));
        assertEquals(List.of(new ItemStack(Material.ARROW)),
                ((CrossbowMeta) loaded.getItemMeta()).getChargedProjectiles(), "what a crossbow cannot hold");
        assertEquals(0, decoder.failures());
    }

    @Test
    public void attributeModifiersAreReappliedAndKeysOfOlderVersionsResolve() throws IOException {
        ItemMeta base = new ItemStack(Material.IRON_SWORD).getItemMeta();
        base.displayName(Component.text("Heavy"));
        AttributeModifier modifier = new AttributeModifier(NamespacedKey.minecraft("heavy"), 3.0,
                AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND);
        Map<Object, Map<String, Object>> entry = new HashMap<>();
        entry.put("minecraft:attack_damage", modifier.serialize());
        Map<String, Object> modifiers = new HashMap<>();
        modifiers.put("modifiers", new ArrayList<>(List.of(entry)));

        // MockBukkit cannot serialize an item with attribute modifiers (AttributeMock is not Serializable).
        ItemStack decoded = rebuilt("minecraft:iron_sword", blob(lists(List.of(base.serialize()),
                List.of(modifiers))));

        assertEquals(List.of(modifier), List.copyOf(decoded.getItemMeta().getAttributeModifiers(
                Attribute.ATTACK_DAMAGE)));

        // Written with the enum Attribute was until Minecraft 1.21.2, as CoreProtect 22 did.
        ItemStack old = rebuilt("minecraft:iron_sword", HexFormat.of().parseHex(CONSTANT_KEYS));
        assertEquals(List.of(3.5), old.getItemMeta().getAttributeModifiers(Attribute.ATTACK_DAMAGE).stream()
                .map(AttributeModifier::getAmount).toList());

        assertEquals(Optional.of(Attribute.ATTACK_DAMAGE), ItemExtras.attribute("minecraft:attack_damage"));
        assertEquals(Optional.of(Attribute.ATTACK_DAMAGE), ItemExtras.attribute("minecraft:generic.attack_damage"));
        assertEquals(Optional.of(Attribute.ATTACK_DAMAGE), ItemExtras.attribute("GENERIC_ATTACK_DAMAGE"));
        assertEquals(Optional.empty(), ItemExtras.attribute("minecraft:no_such_attribute"));
        // Servers before 1.21.3 know only names with a category.
        for (String key : List.of("GENERIC_JUMP_STRENGTH", "HORSE_JUMP_STRENGTH", "minecraft:jump_strength")) {
            assertTrue(ItemExtras.attributeNames(key).anyMatch("generic.jump_strength"::equals), key);
        }
    }

    @Test
    public void aBlobWithAClassOutsideTheAllowListIsRejected() throws IOException {
        List<Object> hostile = new ArrayList<>();
        hostile.add(new ArrayList<>(List.of(new HashMap<>(Map.of("file", new File("server.properties"))))));

        assertEquals(Optional.empty(), decoder.decode("minecraft:stone", blob(hostile)));
        assertEquals(1, decoder.failures());
    }

    @Test
    @SuppressWarnings("deprecation")
    public void aWrappedValueTheServerRebuildsPassesTheFilter() throws IOException, ClassNotFoundException {
        // Paper rebuilds a head's wrapped skull-owner as its CraftPlayerProfile; MockBukkit's profile is the
        // same kind of class: configuration-serializable, not Serializable, outside org.bukkit.
        ConfigurationSerialization.registerClass(PlayerProfileMock.class);
        try {
            UUID id = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
            List<Object> blob = new ArrayList<>(List.of(new PlayerProfileMock("Notch", id)));
            try (BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(blob(blob)))) {
                in.setObjectInputFilter(ServerItemDecoder.FILTER);
                List<?> read = (List<?>) in.readObject();
                PlayerProfile profile = (PlayerProfile) read.getFirst();
                assertEquals("Notch", profile.getName());
                assertEquals(id, profile.getId());
            }

            ItemMeta meta = new ItemStack(Material.STICK).getItemMeta();
            meta.displayName(Component.text("Wand"));
            Map<String, Object> map = new HashMap<>(meta.serialize());
            map.put("skull-owner", new PlayerProfileMock("Notch", UUID.randomUUID()));
            ItemStack decoded = rebuilt("minecraft:stick", blob(lists(List.of(map))));
            assertEquals(Component.text("Wand"), decoded.getItemMeta().displayName(),
                    "a meta map holding a value the server rebuilt decodes");
        } finally {
            ConfigurationSerialization.unregisterClass(PlayerProfileMock.class);
        }
    }

    @Test
    public void aSerializableValueOutsideTheAllowListIsRejectedEvenWhenConfigurationSerializable()
            throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(new ArrayList<>(List.of(new ArrayList<>(List.of(new HashMap<>(
                    Map.of("value", new SerializableValue("x"))))))));
        }

        assertEquals(Optional.empty(), decoder.decode("minecraft:stick", bytes.toByteArray()));
        assertEquals(1, decoder.failures());
    }

    @Test
    public void truncatedOversizedAndForeignBlobsFailQuietly() throws IOException {
        ItemMeta meta = new ItemStack(Material.STICK).getItemMeta();
        meta.displayName(Component.text("Wand"));
        byte[] blob = blob(lists(List.of(meta.serialize())));

        assertEquals(Optional.empty(), decoder.decode("minecraft:stick", Arrays.copyOf(blob, blob.length / 2)));
        assertEquals(Optional.empty(), decoder.decode("minecraft:stick", new byte[ServerItemDecoder.MAX_BYTES + 1]));
        assertEquals(Optional.empty(), decoder.decode("minecraft:stick", new byte[] {1, 2, 3}));
        assertEquals(Optional.empty(), decoder.decode("minecraft:no_such_item", blob));
        assertEquals(Optional.empty(), decoder.decode("minecraft:stick", blob("not a list")));
        assertEquals(5, decoder.failures());
    }

    @Test
    public void aBlobSeenBeforeIsNotDecodedAgainUnlessItFailedOrIsAnotherItems() throws IOException {
        ItemMeta meta = new ItemStack(Material.STICK).getItemMeta();
        meta.displayName(Component.text("Wand"));
        byte[] blob = blob(lists(List.of(meta.serialize())));

        byte[] first = decoder.decode("minecraft:stick", blob).orElseThrow();
        assertSame(first, decoder.decode("minecraft:stick", blob.clone()).orElseThrow(), "moved on by a hopper");
        assertEquals(Material.BLAZE_ROD, decoded("minecraft:blaze_rod", blob).getType(), "the same meta, another item");

        byte[] broken = Arrays.copyOf(blob, blob.length / 2);
        for (int row = 1; row <= 3; row++) {
            assertEquals(Optional.empty(), decoder.decode("minecraft:stick", broken));
            assertEquals(row, decoder.failures(), "every row that lost its item counts");
        }

        for (int other = 0; other < 300; other++) {
            byte[] another = Arrays.copyOf(blob, blob.length + 2);
            another[blob.length] = (byte) other;
            another[blob.length + 1] = (byte) (other >> 8);
            decoder.decode("minecraft:stick", another);
        }
        byte[] again = decoder.decode("minecraft:stick", blob).orElseThrow();
        assertNotSame(first, again, "only the last ones are kept, however many an import has");
        assertArrayEquals(first, again);
    }

    private @NotNull ItemStack decoded(@NotNull String material, byte @NotNull [] blob) {
        Optional<byte[]> bytes = decoder.decode(material, blob);
        assertTrue(bytes.isPresent(), "the blob decodes (failures: " + decoder.failures() + ")");
        return ItemBytes.deserialize(bytes.get());
    }

    private @NotNull ItemStack rebuilt(@NotNull String material, byte @NotNull [] blob) {
        Optional<ItemStack> item = decoder.rebuild(material, blob);
        assertTrue(item.isPresent(), "the blob decodes (failures: " + decoder.failures() + ")");
        assertEquals(0, decoder.failures());
        return item.get();
    }

    @SafeVarargs
    private static @NotNull List<List<Map<String, Object>>> lists(@NotNull List<Map<String, Object>>... lists) {
        List<List<Map<String, Object>>> out = new ArrayList<>();
        for (List<Map<String, Object>> list : lists) {
            List<Map<String, Object>> copy = new ArrayList<>();
            list.forEach(map -> copy.add(new HashMap<>(map)));
            out.add(copy);
        }
        return out;
    }

    /** A firework effect as CoreProtect's {@code ItemMetaHandler} lists it: flags, colours, fade colours. */
    private static @NotNull List<List<Map<String, Object>>> effectLists(@NotNull FireworkEffect effect) {
        Map<String, Object> flags = new HashMap<>();
        flags.put("type", effect.getType());
        flags.put("flicker", effect.hasFlicker());
        flags.put("trail", effect.hasTrail());
        return new ArrayList<>(List.of(new ArrayList<>(List.of(flags)), colours(effect.getColors()),
                colours(effect.getFadeColors())));
    }

    private static @NotNull List<Map<String, Object>> colours(@NotNull List<Color> colours) {
        List<Map<String, Object>> maps = new ArrayList<>();
        colours.forEach(colour -> maps.add(new HashMap<>(colour.serialize())));
        return maps;
    }

    /** An item inside another, as CoreProtect's {@code ItemUtils.serializeItemStack} writes it. */
    private static @NotNull Map<String, Object> contained(@NotNull ItemStack item,
            @NotNull List<List<Map<String, Object>>> metadata) {
        ItemStack plain = item.clone();
        plain.setItemMeta(null);
        Map<String, Object> map = new HashMap<>();
        map.put("0", new HashMap<>(plain.serialize()));
        map.put("1", metadata);
        return map;
    }

    /** An item inside another without meta, as CoreProtect wrote it on Paper 1.21.4 (data version 4189). */
    private static @NotNull Map<String, Object> contained1214(@NotNull String type) {
        Map<String, Object> item = new HashMap<>();
        item.put("v", 4189);
        item.put("type", type);
        Map<String, Object> map = new HashMap<>();
        map.put("0", item);
        map.put("1", new ArrayList<>());
        return map;
    }

    private static @NotNull Map<String, Object> map(@NotNull String key, @NotNull Object value) {
        Map<String, Object> map = new HashMap<>();
        map.put(key, value);
        return map;
    }

    @SuppressWarnings("deprecation")
    private static byte @NotNull [] blob(@NotNull Object value) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (BukkitObjectOutputStream out = new BukkitObjectOutputStream(bytes)) {
            out.writeObject(value);
        }
        return bytes.toByteArray();
    }

    /** A value the stream itself could construct, so the allow-list decides. */
    private record SerializableValue(@NotNull String value) implements ConfigurationSerializable, Serializable {

        @Override
        public @NotNull Map<String, Object> serialize() {
            return Map.of("value", value);
        }
    }
}
