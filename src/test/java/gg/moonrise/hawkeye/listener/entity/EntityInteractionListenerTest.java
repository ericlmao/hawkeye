package gg.moonrise.hawkeye.listener.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import io.papermc.paper.event.entity.EntityDyeEvent;
import io.papermc.paper.event.player.PlayerNameEntityEvent;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Wolf;
import org.bukkit.event.Event;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.event.player.PlayerUnleashEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class EntityInteractionListenerTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private PlayerMock alex;
    private Sheep sheep;
    private Wolf wolf;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        World world = server.addSimpleWorld("world");
        alex = server.addPlayer("Alex");
        sheep = world.spawn(new Location(world, 2.5, 64, 2.5), Sheep.class);
        wolf = world.spawn(new Location(world, 5.5, 64, 5.5), Wolf.class);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    @SuppressWarnings("deprecation")
    public void shearingNamingLeashingTamingAndDyeingAreThePlayersAtTheEntityUnlessSwitchedOff() {
        shear();
        StoredEvent sheared = Recorded.only(Action.ENTITY_SHEAR);
        assertEquals("Alex", sheared.actor().name());
        assertEquals("minecraft:sheep", sheared.subject());
        assertEquals(2, sheared.x());

        Component name = Component.text("Dinner").append(Component.text("bone", NamedTextColor.RED));
        call(new PlayerNameEntityEvent(alex, sheep, name, true));
        assertEquals(new Payload.Text("Dinnerbone"), Recorded.only(Action.ENTITY_NAME).payload().orElseThrow(),
                "the new name as plain text");

        call(new PlayerLeashEntityEvent(wolf, alex, alex, EquipmentSlot.HAND));
        StoredEvent leashed = Recorded.only(Action.ENTITY_LEASH);
        assertEquals("Alex", leashed.actor().name());
        assertTrue(leashed.payload().isEmpty(), "an unnamed entity keeps nothing");
        wolf.customName(Component.text("Rex", NamedTextColor.GOLD));
        call(new PlayerUnleashEntityEvent(wolf, alex, EquipmentSlot.HAND, true));
        StoredEvent unleashed = Recorded.only(Action.ENTITY_UNLEASH);
        assertEquals("minecraft:wolf", unleashed.subject());
        assertEquals(new Payload.EntityInfo(wolf.getUniqueId(), "Rex", wolf.getMaxHealth()),
                unleashed.payload().orElseThrow());

        call(new EntityTameEvent(wolf, alex));
        StoredEvent tamed = Recorded.only(Action.ENTITY_TAME);
        assertEquals("Alex", tamed.actor().name(), "the new owner");
        assertEquals("minecraft:wolf", tamed.subject());

        call(new EntityDyeEvent(sheep, DyeColor.LIGHT_BLUE, alex));
        call(new EntityDyeEvent(sheep, DyeColor.RED, null));
        StoredEvent dyed = Recorded.only(Action.ENTITY_DYE);
        assertEquals("Alex", dyed.actor().name(), "dyeing needs a player");
        assertEquals(new Payload.Text("light_blue"), dyed.payload().orElseThrow());

        TestPlugins.writeConfig(plugin, "logging:\n  entity-interactions: false\n");
        TestPlugins.reload();
        shear();
        call(new EntityTameEvent(wolf, alex));
        call(new EntityDyeEvent(sheep, DyeColor.RED, alex));
        assertEquals(3, Recorded.events(Action.ENTITY_SHEAR, Action.ENTITY_TAME, Action.ENTITY_DYE).size(),
                "entity-interactions off records nothing");
    }

    private void shear() {
        call(new PlayerShearEntityEvent(alex, sheep, new ItemStack(Material.SHEARS), EquipmentSlot.HAND,
                List.of(new ItemStack(Material.WHITE_WOOL))));
    }

    private void call(Event event) {
        server.getPluginManager().callEvent(event);
    }
}
