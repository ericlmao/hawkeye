package gg.moonrise.hawkeye.core.service.capture;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import gg.moonrise.hawkeye.core.service.rollback.apply.RunState;
import gg.moonrise.hawkeye.core.service.rollback.apply.WorldWriter;
import gg.moonrise.hawkeye.core.service.rollback.plan.ContainerSwap;
import gg.moonrise.hawkeye.core.service.rollback.plan.PlannedChange;
import gg.moonrise.hawkeye.core.service.rollback.plan.SignPatch;
import gg.moonrise.hawkeye.core.service.rollback.plan.UndoLimits;
import gg.moonrise.hawkeye.core.storage.benchmark.BenchResults;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.listener.HeldInventories;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.nbt.NbtGzip;
import gg.moonrise.hawkeye.util.nbt.NbtRoot;
import gg.moonrise.hawkeye.util.nbt.NbtTag;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.hawkeye.util.serialize.EntityBytes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.zip.CRC32;
import lombok.extern.slf4j.Slf4j;
import net.kyori.adventure.text.Component;
import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredListener;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/**
 * Opt-in benchmark of the work capture and rollbacks do on the server thread, on MockBukkit with the whole
 * plugin loaded: per block a player breaks (a stone cube, including the next-tick rechecks), per block an
 * explosion destroys, per hopper move while players have containers open, per hopper move recorded with an
 * item that has meta, per killed mob's payload, per broken chest's payload and per rolled-back block. Each
 * scenario runs 5 warm-up rounds and 11 measured rounds and reports the median
 * nanoseconds per operation; payload scenarios also report a CRC32 of every payload they produced, which must
 * match between builds. Run with {@code HAWKEYE_BENCH_CAPTURE=<report file>}; each scenario appends a
 * {@code capture-bench} line to it.
 */
@Slf4j
public class CaptureBenchmark {

    private static final int ROUNDS = BenchResults.rounds(11);
    private static final int WARMUP = Math.min(ROUNDS, 5);
    private static final int CUBE = 16;
    private static final int BREAKS_PER_TICK = 20;
    private static final int OPEN_CONTAINERS = 50;
    private static final int MOVES = 20_000;
    private static final int KILLS = 20_000;
    private static final int CHESTS = 2_000;
    private static final int ROLLED_BACK = 20_000;

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private PlayerMock player;
    private Path report;

    @BeforeEach
    public void setUp() {
        String configured = System.getenv("HAWKEYE_BENCH_CAPTURE");
        assumeTrue(configured != null && !configured.isBlank(), "HAWKEYE_BENCH_CAPTURE is not set");
        report = Path.of(configured);
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        TestPlugins.awaitStorage();
        world = server.addSimpleWorld("world");
        player = server.addPlayer("Alex");
    }

    @AfterEach
    public void tearDown() {
        if (MockBukkit.isMocked()) {
            MockBukkit.unmock();
        }
    }

    /**
     * A player breaking a 16-block stone cube across four chunks. Only the break events are timed: MockBukkit's
     * scheduler copies every pending task on each tick, which would swamp them, so the next-tick rechecks a
     * break schedules are counted instead ({@code tasksPerOp}).
     */
    @Test
    public void blockBreaks() throws IOException {
        long[] tasks = new long[1];
        measure("block break (stone cube)", CUBE * CUBE * CUBE, () -> {
            fill(8, 64, 8, CUBE, Material.STONE);
            tasks[0] = 0;
            return () -> {
                long timed = 0;
                int broken = 0;
                for (int y = 64 + CUBE - 1; y >= 64; y--) {
                    for (int x = 8; x < 8 + CUBE; x++) {
                        for (int z = 8; z < 8 + CUBE; z++) {
                            Block block = world.getBlockAt(x, y, z);
                            long began = System.nanoTime();
                            fire(new BlockBreakEvent(block, player));
                            timed += System.nanoTime() - began;
                            block.setType(Material.AIR);
                            if (++broken % BREAKS_PER_TICK == 0) {
                                tick(tasks);
                            }
                        }
                    }
                }
                tick(tasks);
                return timed;
            };
        }, -1, () -> Map.of("tasksPerOp", String.format("%.2f", (double) tasks[0] / (CUBE * CUBE * CUBE))));
    }

    private void tick(long @NotNull [] tasks) {
        tasks[0] += server.getScheduler().getPendingTasks().size();
        server.getScheduler().performOneTick();
    }

    /** Creepers blowing up ten stone balls of radius 3 (123 blocks each). */
    @Test
    public void explosions() throws IOException {
        Creeper creeper = world.spawn(new Location(world, 0, 100, 0), Creeper.class);
        List<List<Block>> balls = new ArrayList<>();
        for (int ball = 0; ball < 10; ball++) {
            balls.add(ball(ball * 16 + 8, 70, 8, 3));
        }
        measure("explosion (per destroyed block)", balls.stream().mapToInt(List::size).sum(), () -> {
            // What the last round left for the next tick runs outside the timing (see blockBreaks).
            server.getScheduler().performOneTick();
            balls.forEach(blocks -> blocks.forEach(block -> block.setType(Material.STONE)));
            return () -> {
                for (List<Block> blocks : balls) {
                    fire(new EntityExplodeEvent(creeper, creeper.getLocation(),
                            new ArrayList<>(blocks), 1, ExplosionResult.DESTROY));
                    blocks.forEach(block -> block.setType(Material.AIR));
                }
            };
        });
    }

    /** Hopper moves between containers nobody looks at, while 50 players have other chests open. */
    @Test
    public void hopperMovesWithOpenContainers() throws IOException {
        for (int viewer = 0; viewer < OPEN_CONTAINERS; viewer++) {
            PlayerMock other = server.addPlayer("Viewer" + viewer);
            other.openInventory(HeldInventories.chest(holder(100 + viewer, 64, 0, Material.CHEST)));
        }
        Inventory hopper = HeldInventories.hopper(holder(200, 65, 0, Material.HOPPER));
        Inventory chest = HeldInventories.chest(holder(200, 64, 0, Material.CHEST));
        ItemStack item = new ItemStack(Material.IRON_INGOT);
        measure("hopper move (" + OPEN_CONTAINERS + " containers open)", MOVES, () -> () -> {
            for (int move = 0; move < MOVES; move++) {
                fire(new InventoryMoveItemEvent(hopper, item, chest, true));
            }
        });
    }

    /** Hopper moves recorded ({@code logging.hoppers}) of a named, enchanted sword. */
    @Test
    public void recordedHopperMoves() throws IOException {
        TestPlugins.writeConfig(plugin, "logging:\n  hoppers: true\n");
        TestPlugins.reload();
        Inventory hopper = HeldInventories.hopper(holder(200, 65, 0, Material.HOPPER));
        Inventory chest = HeldInventories.chest(holder(200, 64, 0, Material.CHEST));
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        ItemMeta meta = sword.getItemMeta();
        meta.displayName(Component.text("Frostmourne"));
        meta.addEnchant(Enchantment.SHARPNESS, 5, true);
        sword.setItemMeta(meta);
        measure("recorded hopper move (item with meta)", MOVES, () -> () -> {
            for (int move = 0; move < MOVES; move++) {
                fire(new InventoryMoveItemEvent(hopper, sword, chest, true));
            }
        });
    }

    /** The payload of a killed zombie after Paper's serializer: Paper-sized gzip NBT, normalized and rewritten. */
    @Test
    public void killPayloads() throws IOException {
        byte[] paper = NbtGzip.gzip(new NbtRoot("", zombie()).write());
        EntityBytes bytes = new EntityBytes(entity -> paper);
        Zombie zombie = world.spawn(new Location(world, 0, 64, 0), Zombie.class);
        zombie.setHealth(0);
        CRC32 checksum = new CRC32();
        checksum.update(bytes.serialize(zombie));
        measure("kill payload", KILLS, () -> () -> {
            for (int kill = 0; kill < KILLS; kill++) {
                bytes.serialize(zombie);
            }
        }, checksum.getValue());
    }

    /** A broken chest's payload after Paper's item serializer: 27 gzip items made raw and encoded together. */
    @Test
    public void chestPayloads() throws IOException {
        List<byte[]> items = new ArrayList<>();
        for (int slot = 0; slot < 27; slot++) {
            items.add(NbtGzip.gzip(item(slot)));
        }
        CRC32 checksum = new CRC32();
        checksum.update(chest(items));
        measure("chest break payload (27 items)", CHESTS, () -> () -> {
            for (int chest = 0; chest < CHESTS; chest++) {
                chest(items);
            }
        }, checksum.getValue());
    }

    /** A rollback writing 20,000 blocks of 30 different states. */
    @Test
    public void rolledBackBlocks() throws IOException {
        WorldWriter writer = TestPlugins.bean(WorldWriter.class);
        List<String> states = new ArrayList<>();
        for (Material material : List.of(Material.STONE, Material.DIRT, Material.OAK_PLANKS, Material.COBBLESTONE,
                Material.GLASS, Material.OAK_LOG, Material.SAND, Material.GRAVEL, Material.OAK_STAIRS,
                Material.OAK_SLAB, Material.TORCH, Material.WALL_TORCH, Material.REDSTONE_WIRE, Material.OAK_FENCE,
                Material.WATER)) {
            states.add(material.createBlockData().getAsString());
            states.add(material.createBlockData().getAsString(true));
        }
        List<PlannedChange> changes = new ArrayList<>();
        for (int index = 0; index < ROLLED_BACK; index++) {
            changes.add(new PlannedChange.SetBlock(BlockPositions.pack(index % 100, 64 + index / 10_000,
                    (index / 100) % 100), states.get(index % states.size()), new byte[0], SignPatch.NONE,
                    ContainerSwap.NONE, true, List.of((long) index)));
        }
        measure("rolled-back block", ROLLED_BACK, () -> () -> {
            for (PlannedChange change : changes) {
                writer.apply(world, change, new RunState(new UndoLimits()));
            }
        });
    }

    private void measure(@NotNull String scenario, int operations, @NotNull TimedRound round) throws IOException {
        measure(scenario, operations, round, -1);
    }

    private void measure(@NotNull String scenario, int operations, @NotNull TimedRound round, long checksum)
            throws IOException {
        measure(scenario, operations, () -> {
            Runnable timed = round.prepare();
            return () -> {
                long began = System.nanoTime();
                timed.run();
                return System.nanoTime() - began;
            };
        }, checksum, Map::of);
    }

    private void measure(@NotNull String scenario, int operations, @NotNull Round round, long checksum,
            @NotNull Supplier<Map<String, String>> extra) throws IOException {
        double[] nanosPerOperation = new double[ROUNDS];
        for (int index = -WARMUP; index < ROUNDS; index++) {
            // MockBukkit keeps every event fired during setup and ticks; start each round without them.
            server.getPluginManager().clearEvents();
            LongSupplier timed = round.prepare();
            long elapsed = timed.getAsLong();
            // Lets the writer catch up outside the timed part, so every round starts with an empty queue.
            TestPlugins.flush();
            if (index >= 0) {
                nanosPerOperation[index] = (double) elapsed / operations;
            }
        }
        double[] sorted = nanosPerOperation.clone();
        Arrays.sort(sorted);
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("scenario", scenario);
        line.put("nsPerOp", Math.round(sorted[ROUNDS / 2]));
        line.put("min", Math.round(sorted[0]));
        line.put("max", Math.round(sorted[ROUNDS - 1]));
        line.put("ops", operations);
        line.put("rounds", ROUNDS);
        if (checksum >= 0) {
            line.put("crc32", Long.toHexString(checksum));
        }
        line.putAll(extra.get());
        StringBuilder text = new StringBuilder("capture-bench");
        line.forEach((key, value) -> text.append(' ').append(key).append('=')
                .append(value instanceof String string && string.contains(" ") ? '"' + string + '"' : value));
        log.info("{}", text);
        Files.writeString(report, text + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }

    /**
     * Runs an event's registered listeners as the server does. MockBukkit's own {@code callEvent} also appends the
     * event to a copy-on-write list, which copies every event fired so far and would dominate the timing.
     */
    private static void fire(@NotNull Event event) {
        for (RegisteredListener listener : event.getHandlers().getRegisteredListeners()) {
            try {
                listener.callEvent(event);
            } catch (EventException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private void fill(int fromX, int fromY, int fromZ, int size, @NotNull Material material) {
        for (int x = fromX; x < fromX + size; x++) {
            for (int y = fromY; y < fromY + size; y++) {
                for (int z = fromZ; z < fromZ + size; z++) {
                    world.getBlockAt(x, y, z).setType(material);
                }
            }
        }
    }

    private @NotNull List<Block> ball(int centerX, int centerY, int centerZ, int radius) {
        List<Block> blocks = new ArrayList<>();
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    if (x * x + y * y + z * z <= radius * radius) {
                        blocks.add(world.getBlockAt(centerX + x, centerY + y, centerZ + z));
                    }
                }
            }
        }
        return blocks;
    }

    private @NotNull InventoryHolder holder(int x, int y, int z, @NotNull Material material) {
        Block block = world.getBlockAt(x, y, z);
        block.setType(material);
        return (InventoryHolder) block.getState();
    }

    private static byte @NotNull [] chest(@NotNull List<byte[]> items) {
        List<Payload.Slot> slots = new ArrayList<>(items.size());
        for (int slot = 0; slot < items.size(); slot++) {
            slots.add(new Payload.Slot(slot, NbtGzip.raw(items.get(slot))));
        }
        return PayloadCodec.encode(new Payload.Inventory(slots));
    }

    /** An item as Paper writes it: id, count, a few components and the data version. */
    private static byte @NotNull [] item(int slot) {
        Map<String, NbtTag> components = new LinkedHashMap<>();
        components.put("minecraft:custom_name", string("{\"text\":\"Blade of the North " + slot
                + "\",\"italic\":false,\"color\":\"#3366ff\"}"));
        components.put("minecraft:enchantments", compound("levels", compound("minecraft:sharpness",
                new NbtTag.NbtInt(5), "minecraft:unbreaking", new NbtTag.NbtInt(3))));
        components.put("minecraft:damage", new NbtTag.NbtInt(slot * 7));
        components.put("minecraft:lore", new NbtTag.NbtList(NbtTag.STRING, List.of(string("Forged in ice"),
                string("Owned by player" + slot))));
        Map<String, NbtTag> root = new LinkedHashMap<>();
        root.put("id", string("minecraft:diamond_sword"));
        root.put("count", new NbtTag.NbtInt(1));
        root.put("components", compound(components));
        root.put("DataVersion", new NbtTag.NbtInt(4440));
        return new NbtRoot("", compound(root)).write();
    }

    /** A zombie as Paper serializes it in its death event (about 60 keys and strings). */
    private static @NotNull NbtTag.NbtCompound zombie() {
        Map<String, NbtTag> root = new LinkedHashMap<>();
        root.put("AbsorptionAmount", new NbtTag.NbtFloat(Float.floatToRawIntBits(0)));
        root.put("Air", new NbtTag.NbtShort((short) 300));
        List<NbtTag> attributes = new ArrayList<>();
        for (String id : List.of("minecraft:follow_range", "minecraft:movement_speed", "minecraft:attack_damage",
                "minecraft:armor", "minecraft:spawn_reinforcements", "minecraft:max_health", "minecraft:step_height")) {
            Map<String, NbtTag> attribute = new LinkedHashMap<>();
            attribute.put("id", string(id));
            attribute.put("base", new NbtTag.NbtDouble(Double.doubleToRawLongBits(id.length() / 10.0)));
            attributes.add(compound(attribute));
        }
        root.put("attributes", new NbtTag.NbtList(NbtTag.COMPOUND, attributes));
        root.put("Brain", compound("memories", compound()));
        root.put("CanBreakDoors", new NbtTag.NbtByte((byte) 0));
        root.put("CanPickUpLoot", new NbtTag.NbtByte((byte) 0));
        root.put("DeathTime", new NbtTag.NbtShort((short) 0));
        root.put("DrownedConversionTime", new NbtTag.NbtInt(-1));
        root.put("FallDistance", new NbtTag.NbtDouble(Double.doubleToRawLongBits(0)));
        root.put("FallFlying", new NbtTag.NbtByte((byte) 0));
        root.put("Fire", new NbtTag.NbtShort((short) -1));
        root.put("Health", new NbtTag.NbtFloat(Float.floatToRawIntBits(0)));
        root.put("HurtByTimestamp", new NbtTag.NbtInt(1200));
        root.put("HurtTime", new NbtTag.NbtShort((short) 10));
        root.put("InWaterTime", new NbtTag.NbtInt(-1));
        root.put("Invulnerable", new NbtTag.NbtByte((byte) 0));
        root.put("IsBaby", new NbtTag.NbtByte((byte) 0));
        root.put("LeftHanded", new NbtTag.NbtByte((byte) 0));
        root.put("Motion", doubles(0.0, -0.0784, 0.0));
        root.put("OnGround", new NbtTag.NbtByte((byte) 1));
        root.put("PersistenceRequired", new NbtTag.NbtByte((byte) 0));
        root.put("PortalCooldown", new NbtTag.NbtInt(0));
        root.put("Pos", doubles(104.5, 64.0, -230.5));
        root.put("Rotation", new NbtTag.NbtList(NbtTag.FLOAT, List.of(new NbtTag.NbtFloat(Float.floatToRawIntBits(
                91.5f)), new NbtTag.NbtFloat(0))));
        root.put("UUID", new NbtTag.NbtIntArray(new int[] {12, -34, 56, -78}));
        root.put("equipment", compound("head", compound("id", string("minecraft:iron_helmet"), "count",
                new NbtTag.NbtInt(1))));
        root.put("drop_chances", compound("head", new NbtTag.NbtFloat(Float.floatToRawIntBits(0.085f))));
        root.put("id", string("minecraft:zombie"));
        root.put("Paper.Origin", doubles(100.5, 64.0, -228.5));
        root.put("Paper.OriginWorld", new NbtTag.NbtIntArray(new int[] {1, 2, 3, 4}));
        root.put("Paper.SpawnReason", string("NATURAL"));
        root.put("Spigot.ticksLived", new NbtTag.NbtInt(4000));
        root.put("Bukkit.updateLevel", new NbtTag.NbtInt(2));
        root.put("WorldUUIDLeast", new NbtTag.NbtLong(-123456789L));
        root.put("WorldUUIDMost", new NbtTag.NbtLong(987654321L));
        root.put("DataVersion", new NbtTag.NbtInt(4440));
        return compound(root);
    }

    private static @NotNull NbtTag.NbtList doubles(double @NotNull ... values) {
        List<NbtTag> tags = new ArrayList<>();
        for (double value : values) {
            tags.add(new NbtTag.NbtDouble(Double.doubleToRawLongBits(value)));
        }
        return new NbtTag.NbtList(NbtTag.DOUBLE, tags);
    }

    private static @NotNull NbtTag.NbtString string(@NotNull String value) {
        return new NbtTag.NbtString(value);
    }

    private static @NotNull NbtTag.NbtCompound compound(@NotNull Map<String, NbtTag> values) {
        return new NbtTag.NbtCompound(new LinkedHashMap<>(values));
    }

    /** A compound of key and tag pairs, in the order given (so the bytes are the same in every run). */
    private static @NotNull NbtTag.NbtCompound compound(@NotNull Object @NotNull ... pairs) {
        Map<String, NbtTag> values = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            values.put((String) pairs[index], (NbtTag) pairs[index + 1]);
        }
        return new NbtTag.NbtCompound(values);
    }

    /** One measured round: prepares the world (not timed) and returns the timed part. */
    @FunctionalInterface
    private interface TimedRound {

        @NotNull Runnable prepare();
    }

    /** One measured round that times itself: prepares the world and returns the part that reports nanoseconds. */
    @FunctionalInterface
    private interface Round {

        @NotNull LongSupplier prepare();
    }
}
