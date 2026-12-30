package gg.moonrise.hawkeye.listener.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.listener.Recorded;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.support.WaxableSign;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.PistonMoveReaction;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.Piston;
import org.bukkit.block.sign.Side;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.block.BlockMock;

public class PistonListenerTest {

    private ServerMock server;
    private World world;
    private Block piston;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        TestPlugins.load();
        world = server.addSimpleWorld("world");
        piston = world.getBlockAt(0, 64, 0);
        Piston data = (Piston) Material.STICKY_PISTON.createBlockData();
        data.setFacing(BlockFace.EAST);
        piston.setBlockData(data);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aPistonMovesBlocksFarthestFirstAndBreaksWhatItDestroysKeepingItsContents() {
        Block stone = block(1, Material.STONE, PistonMoveReaction.MOVE);
        Block dirt = block(2, Material.DIRT, PistonMoveReaction.MOVE);
        world.getBlockAt(3, 64, 0).setType(Material.SHORT_GRASS);
        server.getPluginManager().callEvent(new BlockPistonExtendEvent(piston, List.of(stone, dirt), BlockFace.EAST));
        List<StoredEvent> events = moves(0, 9);
        assertEquals(4, events.size());
        assertTrue(events.stream().allMatch(event -> event.actor().name().equals("#piston")));
        // At x = 2 the dirt leaves before the stone arrives: the farthest block moves first.
        assertMove(events.get(0), Action.BLOCK_BREAK, 1, "minecraft:stone", "minecraft:air");
        assertMove(events.get(1), Action.BLOCK_BREAK, 2, "minecraft:dirt", "minecraft:air");
        assertMove(events.get(2), Action.BLOCK_PLACE, 2, "minecraft:stone", "minecraft:air");
        assertMove(events.get(3), Action.BLOCK_PLACE, 3, "minecraft:dirt", "minecraft:short_grass");

        Block pushing = piston(10);
        Block pushed = block(11, Material.STONE, PistonMoveReaction.MOVE);
        Block torch = block(12, Material.TORCH, PistonMoveReaction.BREAK);
        server.getPluginManager().callEvent(new BlockPistonExtendEvent(pushing, List.of(pushed, torch),
                BlockFace.EAST));
        List<StoredEvent> broken = moves(10, 19);
        assertEquals(3, broken.size(), broken.toString());
        assertTrue(broken.stream().allMatch(event -> event.actor().name().equals("#piston")));
        assertMove(broken.get(0), Action.BLOCK_BREAK, 11, "minecraft:stone", "minecraft:air");
        assertMove(broken.get(1), Action.BLOCK_BREAK, 12, "minecraft:torch", "minecraft:air");
        assertMove(broken.get(2), Action.BLOCK_PLACE, 12, "minecraft:stone", "minecraft:air");
        assertTrue(broken.stream().noneMatch(event -> event.x() == 13), "no torch lands beyond the stone");

        Block pulling = piston(20);
        Block pulled = block(22, Material.STONE, PistonMoveReaction.MOVE);
        Block behind = block(23, Material.DIRT, PistonMoveReaction.MOVE);
        Block sign = WaxableSign.at(block(21, Material.OAK_SIGN, PistonMoveReaction.BREAK), Material.OAK_SIGN);
        ((Sign) sign.getState()).getSide(Side.FRONT).line(0, Component.text("Hi"));
        server.getPluginManager().callEvent(new BlockPistonRetractEvent(pulling, List.of(behind, pulled, sign),
                BlockFace.EAST));
        List<StoredEvent> retracted = moves(20, 29);
        assertEquals(5, retracted.size(), retracted.toString());
        assertMove(retracted.get(0), Action.BLOCK_BREAK, 21, sign.getBlockData().getAsString(), "minecraft:air");
        assertTrue(retracted.get(0).payload().orElseThrow() instanceof Payload.Sign);
        assertMove(retracted.get(1), Action.BLOCK_PLACE, 21, "minecraft:stone", "minecraft:air");
        // A pull orders by the way the blocks move: the stone next to the piston leaves before the dirt arrives.
        assertMove(retracted.get(2), Action.BLOCK_BREAK, 22, "minecraft:stone", "minecraft:air");
        assertMove(retracted.get(3), Action.BLOCK_PLACE, 22, "minecraft:dirt", "minecraft:air");
        assertMove(retracted.get(4), Action.BLOCK_BREAK, 23, "minecraft:dirt", "minecraft:air");
    }

    private List<StoredEvent> moves(int fromX, int toX) {
        return Recorded.byX(Action.BLOCK_BREAK, Action.BLOCK_PLACE).stream()
                .filter(event -> event.x() >= fromX && event.x() <= toX).toList();
    }

    private Block piston(int x) {
        Block block = world.getBlockAt(x, 64, 0);
        Piston data = (Piston) Material.STICKY_PISTON.createBlockData();
        data.setFacing(BlockFace.EAST);
        block.setBlockData(data);
        return block;
    }

    /**
     * A block at a position of the world that reports how a piston treats it; MockBukkit's own blocks
     * do not implement {@link Block#getPistonMoveReaction()}.
     */
    private Block block(int x, Material material, PistonMoveReaction reaction) {
        Location location = new Location(world, x, 64, 0);
        world.getBlockAt(location).setType(material);
        return new BlockMock(material, location) {
            @Override
            public PistonMoveReaction getPistonMoveReaction() {
                return reaction;
            }
        };
    }

    private static void assertMove(StoredEvent event, Action action, int x, String subject, String secondary) {
        assertEquals(action, event.action());
        assertEquals(x, event.x());
        assertEquals(subject, event.subject());
        assertEquals(secondary, event.secondary());
    }
}
