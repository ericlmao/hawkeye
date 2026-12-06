package gg.moonrise.hawkeye.util.serialize;

import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.compound;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.list;
import static gg.moonrise.hawkeye.util.serialize.ItemDetailsTest.str;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.util.nbt.NbtGzip;
import gg.moonrise.hawkeye.util.nbt.NbtRoot;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import java.util.Optional;
import org.junit.jupiter.api.Test;

public class EntityDetailsTest {

    @Test
    public void aModernSnapshotGivesItsNameAndMaxHealth() {
        byte[] bytes = entity(compound("id", str("minecraft:zombie"),
                "CustomName", compound("text", str("Bob"), "color", str("red")),
                "attributes", list(NbtTag.COMPOUND,
                        compound("id", str("minecraft:movement_speed"), "base", NbtTag.NbtDouble.of(0.23)),
                        compound("id", str("minecraft:max_health"), "base", NbtTag.NbtDouble.of(20)))));

        EntityDetails details = EntityDetails.of(bytes).orElseThrow();
        assertEquals(Optional.of("Bob"), details.name());
        assertEquals(20, details.maxHealth());
        assertEquals(details, EntityDetails.of(NbtGzip.gzip(bytes)).orElseThrow());
    }

    @Test
    public void aMinecraft1211SnapshotHoldsJsonAndTheGenericAttribute() {
        byte[] bytes = entity(compound("id", str("minecraft:wolf"),
                "CustomName", str("{\"text\":\"Rex\"}"),
                "attributes", list(NbtTag.COMPOUND,
                        compound("id", str("minecraft:generic.max_health"), "base", NbtTag.NbtDouble.of(40)))));

        assertEquals(new EntityDetails("Rex", 40), EntityDetails.of(bytes).orElseThrow());
    }

    @Test
    public void anOldSnapshotUsesTheCapitalisedAttributeList() {
        byte[] bytes = entity(compound("id", str("minecraft:cow"), "Attributes", list(NbtTag.COMPOUND,
                compound("Name", str("generic.maxHealth"), "Base", NbtTag.NbtDouble.of(10)))));

        assertEquals(new EntityDetails(null, 10), EntityDetails.of(bytes).orElseThrow());
    }

    @Test
    public void aSnapshotWithoutNameOrAttributesShowsNothingMore() {
        EntityDetails details = EntityDetails.of(entity(compound("id", str("minecraft:pig"),
                "CustomName", str("  ")))).orElseThrow();
        assertTrue(details.name().isEmpty());
        assertEquals(0, details.maxHealth());
        assertTrue(EntityDetails.of(new byte[] {1, 2, 3}).isEmpty());
    }

    private static byte[] entity(NbtTag.NbtCompound root) {
        return new NbtRoot("", root).write();
    }
}
