package gg.moonrise.hawkeye.listener.player;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import io.papermc.paper.event.inventory.ItemCraftedEvent;
import io.papermc.paper.event.player.PlayerTradeEvent;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.FireworkMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.entity.SnowballMock;
import org.mockbukkit.mockbukkit.entity.TridentMock;

public class ItemUseListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private World world;
    private PlayerMock player;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        world = server.addSimpleWorld("world");
        player = server.addPlayer("Alex");
        player.teleport(new Location(world, 8, 72, -4));
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void craftsTradesBrokenToolsAndPlayersThrowsAreRecordedWhereThePlayerStandsUnlessSwitchedOff() {
        server.getPluginManager().callEvent(new ItemCraftedEvent(player, new ItemStack(Material.OAK_PLANKS, 4)));
        StoredEvent crafted = Recorded.only(Action.ITEM_CRAFT);
        assertEquals("Alex", crafted.actor().name());
        assertEquals("minecraft:oak_planks", crafted.subject());
        assertEquals(4, crafted.amount(), "the crafted count");
        assertEquals(8, crafted.x());
        assertEquals(72, crafted.y());
        assertEquals(-4, crafted.z());

        Villager villager = world.spawn(new Location(world, 9, 72, -4), Villager.class);
        MerchantRecipe recipe = new MerchantRecipe(new ItemStack(Material.BREAD, 6), 12);
        recipe.addIngredient(new ItemStack(Material.EMERALD));
        server.getPluginManager().callEvent(new PlayerTradeEvent(player, villager, recipe, true, true));
        StoredEvent traded = Recorded.only(Action.ITEM_TRADE);
        assertEquals("minecraft:bread", traded.subject());
        assertEquals(6, traded.amount(), "the bought result");
        assertEquals(8, traded.x());

        server.getPluginManager().callEvent(new PlayerItemBreakEvent(player, new ItemStack(Material.DIAMOND_PICKAXE)));
        StoredEvent broken = Recorded.only(Action.ITEM_BREAK);
        assertEquals("minecraft:diamond_pickaxe", broken.subject());
        assertEquals(1, broken.amount(), "a worn-out tool is one item");

        launch(new SnowballMock(server, UUID.randomUUID()));
        launch(new TridentWithItem(server, new ItemStack(Material.TRIDENT)));
        launch(new FireworkMock(server, UUID.randomUUID()));
        SnowballMock mobSnowball = new SnowballMock(server, UUID.randomUUID());
        mobSnowball.setShooter(world.spawn(new Location(world, 0, 64, 0), Zombie.class));
        server.getPluginManager().callEvent(new ProjectileLaunchEvent(mobSnowball));
        List<StoredEvent> thrown = Recorded.events(Action.ITEM_THROW);
        assertEquals(List.of("minecraft:snowball", "minecraft:trident"), thrown.stream().map(StoredEvent::subject)
                .toList(), "fireworks and projectiles without a player are not throws");
        assertEquals("Alex", thrown.getFirst().actor().name());
        assertEquals(1, thrown.getFirst().amount());
        assertEquals(8, thrown.getFirst().x());

        TestPlugins.writeConfig(plugin, "logging:\n  item-use: false\n");
        TestPlugins.reload();
        launch(new SnowballMock(server, UUID.randomUUID()));
        server.getPluginManager().callEvent(new PlayerItemBreakEvent(player, new ItemStack(Material.IRON_AXE)));
        assertEquals(3, Recorded.events(Action.ITEM_THROW, Action.ITEM_BREAK).size(), "item-use off");
    }

    private void launch(Projectile projectile) {
        projectile.setShooter(player);
        server.getPluginManager().callEvent(new ProjectileLaunchEvent(projectile));
    }

    /** MockBukkit 4.120 does not implement {@code AbstractArrow#getItemStack()}. */
    private static final class TridentWithItem extends TridentMock {

        private final ItemStack item;

        private TridentWithItem(ServerMock server, ItemStack item) {
            super(server, UUID.randomUUID());
            this.item = item;
        }

        @Override
        public @NotNull ItemStack getItemStack() {
            return item.clone();
        }
    }
}
