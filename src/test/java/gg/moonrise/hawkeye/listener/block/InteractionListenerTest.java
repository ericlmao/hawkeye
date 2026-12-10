package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Door;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

public class InteractionListenerTest {

    private ServerMock server;
    private World world;
    private PlayerMock player;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        TestPlugins.load();
        world = server.addSimpleWorld("world");
        player = server.addPlayer("Alex");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aDoorUseIsRecordedNextTickAndAClickedDragonEggIsABreakAndAPlaceByThePlayerElseTheEgg() {
        Block block = world.getBlockAt(0, 64, 0);
        Door closed = (Door) Material.OAK_DOOR.createBlockData();
        block.setBlockData(closed);
        rightClick(block);
        Door open = (Door) closed.clone();
        open.setOpen(true);
        block.setBlockData(open);
        Block ironDoor = world.getBlockAt(10, 64, 0);
        ironDoor.setType(Material.IRON_DOOR);
        rightClick(ironDoor);
        Block stone = world.getBlockAt(11, 64, 0);
        stone.setType(Material.STONE);
        rightClick(stone);
        stone.setType(Material.COBBLESTONE);
        server.getScheduler().performOneTick();

        StoredEvent event = Recorded.only(Action.INTERACT);
        assertEquals("Alex", event.actor().name());
        assertEquals(0, event.x());
        assertEquals(open.getAsString(), event.subject());
        assertEquals(closed.getAsString(), event.secondary());

        Block egg = world.getBlockAt(20, 64, 0);
        egg.setType(Material.DRAGON_EGG);
        server.getPluginManager().callEvent(new PlayerInteractEvent(player,
                org.bukkit.event.block.Action.LEFT_CLICK_BLOCK, null, egg, BlockFace.NORTH, EquipmentSlot.HAND));
        Block landing = world.getBlockAt(25, 66, -3);
        server.getPluginManager().callEvent(new BlockFromToEvent(egg, landing));
        server.getScheduler().performOneTick();
        List<StoredEvent> events = Recorded.byX(Action.BLOCK_BREAK, Action.BLOCK_PLACE);
        assertEquals(2, events.size(), events.toString());
        assertTrue(events.stream().allMatch(moved -> moved.actor().name().equals("Alex")));
        assertEquals(Action.BLOCK_BREAK, events.get(0).action());
        assertEquals("minecraft:dragon_egg", events.get(0).subject());
        assertEquals(20, events.get(0).x());
        assertEquals(Action.BLOCK_PLACE, events.get(1).action());
        assertEquals("minecraft:dragon_egg", events.get(1).subject());
        assertEquals("minecraft:air", events.get(1).secondary());
        assertEquals(25, events.get(1).x());
        assertEquals(1, Recorded.events(Action.INTERACT).size(), "a clicked egg is no interaction");

        Block unclicked = world.getBlockAt(40, 64, 0);
        unclicked.setType(Material.DRAGON_EGG);
        server.getPluginManager().callEvent(new BlockFromToEvent(unclicked, world.getBlockAt(42, 64, 0)));
        assertEquals("#dragon_egg", Recorded.onlyAt(42, Action.BLOCK_PLACE).actor().name());
    }

    private void rightClick(Block block) {
        server.getPluginManager().callEvent(new PlayerInteractEvent(player,
                org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, block, BlockFace.NORTH, EquipmentSlot.HAND));
    }
}
