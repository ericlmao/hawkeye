package gg.moonrise.hawkeye.core.service.capture.edit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignStyle;
import gg.moonrise.hawkeye.util.nbt.NbtRoot;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import gg.moonrise.hawkeye.util.nbt.NbtTag.NbtByte;
import gg.moonrise.hawkeye.util.nbt.NbtTag.NbtCompound;
import gg.moonrise.hawkeye.util.nbt.NbtTag.NbtInt;
import gg.moonrise.hawkeye.util.nbt.NbtTag.NbtList;
import gg.moonrise.hawkeye.util.nbt.NbtTag.NbtString;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

public class TileNbtTest {

    private static final int V1_21_1 = 3955;
    private static final int V1_21_5 = 4325;

    @Test
    public void aContainerKeepsItsItemsBySlotAndItsNameWhereTheServerLooksForIt() {
        NbtCompound diamonds = compound(Map.of("Slot", new NbtByte((byte) 3), "id", new NbtString("minecraft:diamond"),
                "count", new NbtInt(5)));
        Payload.Inventory shop = (Payload.Inventory) payload("barrel", V1_21_1, Map.of("x", new NbtInt(1),
                "id", new NbtString("minecraft:barrel"), "Items", NbtList.of(NbtTag.COMPOUND, diamonds),
                "CustomName", new NbtString("\"Shop\""))).orElseThrow();

        assertEquals(1, shop.slots().size());
        assertEquals(3, shop.slots().getFirst().index());
        assertEquals(compound(Map.of("DataVersion", new NbtInt(V1_21_1), "id", new NbtString("minecraft:diamond"),
                "count", new NbtInt(5))), NbtRoot.read(shop.slots().getFirst().item()).compound());
        NbtCompound components = components(shop);
        assertEquals(new NbtString("\"Shop\""), components.values().get("minecraft:custom_name"),
                "the server takes the name from the component alone");
        NbtCompound data = components.compound("minecraft:block_entity_data").orElseThrow();
        assertFalse(data.values().containsKey("Items"), "items are not stored twice");
        assertFalse(data.values().containsKey("x"));

        assertTrue(payload("furnace", V1_21_1, Map.of("id", new NbtString("minecraft:furnace"),
                "BurnTime", new NbtInt(0), "Items", NbtList.of(NbtTag.END))).isEmpty(),
                "an empty container has nothing worth keeping");
    }

    @Test
    public void foodOnACampfireIsTheBlocksOwnDataNotAnInventory() {
        NbtCompound beef = compound(Map.of("Slot", new NbtByte((byte) 1), "id", new NbtString("minecraft:beef"),
                "count", new NbtInt(1)));
        Payload.Inventory campfire = (Payload.Inventory) payload("soul_campfire", V1_21_1,
                Map.of("Items", NbtList.of(NbtTag.COMPOUND, beef))).orElseThrow();

        assertTrue(campfire.slots().isEmpty());
        assertTrue(payload("campfire", V1_21_1, Map.of("id", new NbtString("minecraft:campfire"),
                "Items", NbtList.of(NbtTag.END))).isEmpty(), "one without food loses nothing");
        assertEquals(NbtList.of(NbtTag.COMPOUND, compound(Map.of("slot", new NbtInt(1), "item",
                        compound(Map.of("id", new NbtString("minecraft:beef"), "count", new NbtInt(1)))))),
                components(campfire).values().get("minecraft:container"));
        assertEquals(Optional.of(new NbtString("minecraft:campfire")), components(campfire)
                .compound("minecraft:block_entity_data").orElseThrow().get("id"), "NBT typed by hand has no id");
    }

    @Test
    public void aSignIsReadInTheTextFormOfEachVersionWithItsCommands() {
        String json = "{\"text\":\"warp\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/warp\"}}";
        Payload.Sign old = sign(V1_21_1, new NbtString(json), new NbtString("\"[1]\""));
        assertEquals(List.of("warp", "[1]"), plain(old));
        assertTrue(component(old, 0).clickEvent() != null, "a sign that runs a command still does after a rollback");
        assertEquals(new SignStyle("red", true, "black", false, true), old.style());
        NbtCompound shop = compound(Map.of("shops:price", new NbtInt(5)));
        Payload.Sign blank = (Payload.Sign) payload("oak_sign", V1_21_1, Map.of("front_text", compound(Map.of()),
                "PublicBukkitValues", shop)).orElseThrow();
        assertEquals(shop, NbtRoot.read(blank.data()).compound(), "what a plugin stored on a sign without text");

        Payload.Sign recent = sign(V1_21_5, compound(Map.of("", new NbtString("warp"))), compound(Map.of(
                "", new NbtString("[1]"))));
        assertEquals(List.of("warp", "[1]"), plain(recent), "since 1.21.5 a string is plain text, never JSON");
    }

    private static @NotNull Payload.Sign sign(int dataVersion, @NotNull NbtTag... lines) {
        NbtCompound front = compound(Map.of("messages", NbtList.of(lines[0].id(), lines), "color",
                new NbtString("red"), "has_glowing_text", new NbtByte((byte) 1)));
        return (Payload.Sign) payload("oak_sign", dataVersion, Map.of("front_text", front, "is_waxed",
                new NbtByte((byte) 1))).orElseThrow();
    }

    private static @NotNull List<String> plain(@NotNull Payload.Sign sign) {
        return List.of(PlainTextComponentSerializer.plainText().serialize(component(sign, 0)),
                PlainTextComponentSerializer.plainText().serialize(component(sign, 1)));
    }

    private static @NotNull Component component(@NotNull Payload.Sign sign, int line) {
        return GsonComponentSerializer.gson().deserialize(sign.before().front().get(line));
    }

    private static @NotNull NbtCompound components(@NotNull Payload.Inventory inventory) {
        return NbtRoot.read(inventory.data()).compound().compound("components").orElseThrow();
    }

    private static @NotNull Optional<Payload> payload(@NotNull String block, int dataVersion,
            @NotNull Map<String, NbtTag> tile) {
        return TileNbt.payload(block, "minecraft:" + block, new NbtRoot("", compound(tile)).write(), dataVersion);
    }

    private static @NotNull NbtCompound compound(@NotNull Map<String, NbtTag> values) {
        return new NbtCompound(values);
    }
}
