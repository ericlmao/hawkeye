package gg.moonrise.hawkeye.core.service.rollback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import gg.moonrise.hawkeye.command.RollbackTestSupport;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.capture.block.BlockCapture;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.support.ChestWorld;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/**
 * Double chests that were broken and rebuilt half by half: items lie in either half, and their events at the left one
 * while there are two, so what a rollback or undo finds in one half can belong to an event of the other.
 */
public class DoubleChestRollbackTest {

    private ServerMock server;
    private PlayerMock alex;
    private Block left;
    private Block right;
    private RollbackService rollbacks;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        TestPlugins.load();
        TestPlugins.awaitStorage();
        ChestWorld world = new ChestWorld("world");
        server.addWorld(world);
        alex = server.addPlayer("Alex");
        rollbacks = TestPlugins.bean(RollbackService.class);
        left = world.getBlockAt(1, 64, 0);
        right = world.getBlockAt(2, 64, 0);
        set(left, "left");
        set(right, "right");
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void whatCameOutOfOneHalfAgainDoesNotHideADepositInTheOther() {
        moved(left, 11);
        broke(left);
        moved(right, 6);

        rollback();

        assertEquals(0, diamonds(), "all of them were Alex's");
    }

    @Test
    public void itemsMovedBetweenTheHalvesAreFoundThroughEither() {
        broke(left);
        moved(right, 4);
        placed(left);
        moved(left, -4);

        rollback();
        assertEquals(0, diamonds(), "Alex took back what Alex had put in");
        undo();
        undo();
        assertEquals(0, diamonds());
    }

    @Test
    public void anUndoFindsWhatWentWithTheOtherHalf() {
        broke(left);
        moved(right, 7);
        broke(right);
        // Bob's own chest, there before the rollback and after the undo.
        set(right, "single");

        rollback();
        assertEquals(0, diamonds());
        undo();
        assertEquals(Material.AIR, left.getType());
        assertEquals(Material.CHEST, right.getType());
        assertEquals(0, diamonds(), "Alex carries the seven");
    }

    @Test
    public void aRepeatedUndoCreatesNothingInTheHalfThatIsSetFirst() {
        moved(left, 7);
        broke(left);
        moved(right, 5);
        broke(right);

        rollback();
        assertEquals(0, diamonds());
        undo();
        undo();

        assertEquals(Material.CHEST, right.getType());
        assertEquals(0, diamonds());
    }

    private void rollback() {
        TestPlugins.flush();
        await(rollbacks.run(new RollbackRequest(RollbackMode.ROLLBACK, LookupQuery.at(new Area.World("world")),
                RollbackIssuer.of(alex), false, RollbackListener.NONE)));
    }

    private void undo() {
        await(rollbacks.undo(RollbackIssuer.of(alex), RollbackListener.NONE));
    }

    private void await(CompletableFuture<RollbackOutcome> outcome) {
        RollbackTestSupport.tickUntil(server, outcome::isDone, () -> "the operation did not finish");
        assertInstanceOf(RollbackOutcome.Applied.class, outcome.join());
    }

    /** Puts diamonds in, or takes them out when negative, and records it at the given half. */
    private void moved(Block half, int amount) {
        Chest chest = (Chest) half.getState();
        ItemStack diamonds = new ItemStack(Material.DIAMOND, Math.abs(amount));
        if (amount > 0) {
            chest.getInventory().addItem(diamonds);
        } else {
            chest.getInventory().removeItem(diamonds);
        }
        TestPlugins.bean(EventRecorder.class).container(amount > 0 ? Action.CONTAINER_DEPOSIT
                : Action.CONTAINER_WITHDRAW, Actors.of(alex), half.getLocation(), new ItemStack(Material.DIAMOND),
                Math.abs(amount));
    }

    private void broke(Block half) {
        TestPlugins.bean(BlockCapture.class).broken(Actors.of(alex), half);
        half.setType(Material.AIR);
        Block other = half.equals(left) ? right : left;
        if (other.getType() == Material.CHEST) {
            set(other, "single");
        }
    }

    private void placed(Block half) {
        set(left, "left");
        set(right, "right");
        TestPlugins.bean(EventRecorder.class).record(Action.BLOCK_PLACE, Actors.of(alex), half.getWorld(),
                half.getX(), half.getY(), half.getZ(), half.getBlockData().getAsString(), "minecraft:air", 0, null);
    }

    private void set(Block half, String type) {
        half.setBlockData(server.createBlockData("minecraft:chest[facing=north,type=" + type + "]"), false);
    }

    private int diamonds() {
        return ChestWorld.count(left, Material.DIAMOND) + ChestWorld.count(right, Material.DIAMOND);
    }
}
