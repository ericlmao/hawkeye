package gg.moonrise.hawkeye.bench;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.ShulkerBox;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

/**
 * Times capture on a real Paper server's main thread: {@code /hopperbench <plain|sword|shulker|chest|all> [ops]}.
 * The item scenarios fire {@link InventoryMoveItemEvent}s from a placed hopper into a placed chest through the
 * plugin manager, as Paper's hopper does; {@code chest} fires a {@link BlockBurnEvent} at a chest holding 27 named,
 * enchanted swords (recorded as a break with its contents; the chest stays). One round per second (so the writer
 * drains between rounds), 5 warm-up rounds and 11 measured. It prints the median, minimum and maximum nanoseconds
 * per operation, and the median nanoseconds of {@code ItemStack#serializeAsBytes} for the scenario's item (the
 * work Hawkeye used to do in the handler, per item).
 */
public final class HopperBench extends JavaPlugin {

    private static final int WARMUP = 5;
    private static final int ROUNDS = 11;

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label,
            @NotNull String @NotNull [] args) {
        String scenario = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "all";
        int moves = args.length > 1 ? Integer.parseInt(args[1]) : 5_000;
        List<String> scenarios = scenario.equals("all") ? List.of("plain", "sword", "shulker", "chest")
                : List.of(scenario);
        World world = Bukkit.getWorlds().getFirst();
        Block hopperBlock = world.getBlockAt(0, 100, 0);
        Block chestBlock = world.getBlockAt(0, 99, 0);
        Block scratchBlock = world.getBlockAt(2, 100, 0);
        hopperBlock.setType(Material.HOPPER);
        chestBlock.setType(Material.CHEST);
        scratchBlock.setType(Material.CHEST);
        Inventory hopper = ((Container) hopperBlock.getState()).getInventory();
        Inventory chest = ((Container) chestBlock.getState()).getInventory();
        Inventory scratch = ((Container) scratchBlock.getState()).getInventory();
        Block burning = world.getBlockAt(4, 100, 0);
        burning.setType(Material.CHEST);
        Inventory burningChest = ((Container) burning.getState()).getInventory();
        for (int slot = 0; slot < burningChest.getSize(); slot++) {
            burningChest.setItem(slot, sword());
        }
        run(sender, scenarios, 0, moves, hopper, chest, scratch, burning);
        return true;
    }

    private void run(CommandSender sender, List<String> scenarios, int index, int moves, Inventory hopper,
            Inventory chest, Inventory scratch, Block burning) {
        if (index >= scenarios.size()) {
            getLogger().info("hopper-bench done");
            return;
        }
        String scenario = scenarios.get(index);
        // A CraftItemStack mirror, like the stack Paper's hopper hands to the event.
        boolean burn = scenario.equals("chest");
        scratch.setItem(0, item(burn ? "sword" : scenario));
        ItemStack item = scratch.getItem(0);
        int ops = burn ? Math.max(1, moves / 10) : moves;
        long[] perMove = new long[ROUNDS];
        long[] serialize = new long[ROUNDS];
        int[] round = {0};
        Bukkit.getScheduler().runTaskTimer(this, task -> {
            int r = round[0]++;
            long start = System.nanoTime();
            for (int i = 0; i < ops; i++) {
                Bukkit.getPluginManager().callEvent(burn ? new BlockBurnEvent(burning, null)
                        : new InventoryMoveItemEvent(hopper, item, chest, true));
            }
            long elapsed = System.nanoTime() - start;
            long serializeStart = System.nanoTime();
            int serialized = Math.min(moves, 1_000);
            long sink = 0;
            for (int i = 0; i < serialized; i++) {
                sink += item.serializeAsBytes().length;
            }
            long serializeElapsed = System.nanoTime() - serializeStart;
            if (sink == 42) {
                getLogger().info("unlikely");
            }
            if (r >= WARMUP) {
                perMove[r - WARMUP] = elapsed / ops;
                serialize[r - WARMUP] = serializeElapsed / serialized;
            }
            if (r == WARMUP + ROUNDS - 1) {
                task.cancel();
                long[] sorted = perMove.clone();
                Arrays.sort(sorted);
                long[] serialSorted = serialize.clone();
                Arrays.sort(serialSorted);
                getLogger().info(String.format(Locale.ROOT,
                        "hopper-bench %s ops=%d median_ns=%d min_ns=%d max_ns=%d serialize_median_ns=%d", scenario,
                        ops, sorted[ROUNDS / 2], sorted[0], sorted[ROUNDS - 1], serialSorted[ROUNDS / 2]));
                run(sender, scenarios, index + 1, moves, hopper, chest, scratch, burning);
            }
        }, 20L, 20L);
    }

    private static ItemStack item(String scenario) {
        return switch (scenario) {
            case "plain" -> new ItemStack(Material.COBBLESTONE);
            case "sword" -> sword();
            case "shulker" -> {
                ItemStack box = new ItemStack(Material.SHULKER_BOX);
                BlockStateMeta meta = (BlockStateMeta) box.getItemMeta();
                ShulkerBox state = (ShulkerBox) meta.getBlockState();
                List<ItemStack> contents = new ArrayList<>();
                for (int i = 0; i < 27; i++) {
                    contents.add(sword());
                }
                state.getInventory().setContents(contents.toArray(ItemStack[]::new));
                meta.setBlockState(state);
                box.setItemMeta(meta);
                yield box;
            }
            default -> throw new IllegalArgumentException("plain, sword, shulker or all");
        };
    }

    private static ItemStack sword() {
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        sword.editMeta(meta -> {
            meta.displayName(Component.text("Bench Sword"));
            meta.addEnchant(Enchantment.SHARPNESS, 5, true);
            meta.addEnchant(Enchantment.UNBREAKING, 3, true);
        });
        return sword;
    }
}
