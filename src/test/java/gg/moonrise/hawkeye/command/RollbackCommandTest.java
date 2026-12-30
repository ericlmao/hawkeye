package gg.moonrise.hawkeye.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.rollback.RollbackPreviews;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.StorageState;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.ShardScope;
import gg.moonrise.hawkeye.support.RefusedWrites;
import gg.moonrise.hawkeye.support.TestCommandManager;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import io.papermc.paper.math.Position;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachment;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Rollback, restore, preview, apply, cancel and undo from the command to the world and back. */
public class RollbackCommandTest {

    private static final String ROLLBACK = "hawkeye rollback u:alex t:1h r:10";

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private TestCommandManager commands;
    private World world;
    private RecordingPlayer alex;
    private EventRecorder recorder;
    private StorageState.Ready storage;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        storage = TestPlugins.awaitStorage();
        world = server.addSimpleWorld("world");
        world.loadChunk(0, 0);
        alex = new RecordingPlayer(server, "Alex");
        server.addPlayer(alex);
        alex.teleport(new Location(world, 0.5, 64, 0.5));
        alex.addAttachment(plugin, Permissions.ROLLBACK, true);
        commands = RollbackTestSupport.commands();
        recorder = TestPlugins.bean(EventRecorder.class);
        TestPlugins.drain(alex);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aRollbackRestoreAndUndoChangeOnlyTheNamedPlayersBlocksAndFlagTheirEvents() throws Exception {
        PlayerMock steve = server.addPlayer("Steve");
        Block block = broken(alex, 3, 64, 2, "minecraft:stone");
        Block steveBlock = broken(steve, 2, 64, 1, "minecraft:dirt");
        TestPlugins.flush();
        commands.run(alex, "hawkeye undo");
        RollbackTestSupport.tickUntilReply(server, alex, "You have no rollback or restore to undo.");
        commands.run(alex, "hawkeye rollback u:nobody t:1h r:10");
        RollbackTestSupport.tickUntilReply(server, alex, "Nothing to rollback.");
        commands.run(alex, "hawkeye restore u:alex t:1h r:10");
        RollbackTestSupport.tickUntilReply(server, alex, "Nothing to restore.");

        commands.run(alex, ROLLBACK);
        List<String> replies = RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback");

        assertEquals(Material.STONE, block.getType());
        assertTrue(replies.contains("Starting the rollback of 1 event(s)..."), replies.toString());
        assertTrue(replies.stream().anyMatch(line -> line.startsWith("Finished the rollback: 1 block(s), 0 item "
                + "stack(s), 0 entit(ies) in ")), replies.toString());
        assertTrue(event(3, 64, 2).rolledBack());
        assertEquals(Material.AIR, steveBlock.getType(), "only the named player's changes");
        assertFalse(event(2, 64, 1).rolledBack());

        commands.run(alex, "he rs u:alex t:1h r:10");
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the restore");
        assertEquals(Material.AIR, block.getType());
        assertFalse(event(3, 64, 2).rolledBack());

        // Each undo reverses the operation before it, an undo included.
        commands.run(alex, "hawkeye undo");
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback");
        assertEquals(Material.STONE, block.getType());
        commands.run(alex, "hawkeye undo");
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the restore");
        assertEquals(Material.AIR, block.getType());
        assertFalse(event(3, 64, 2).rolledBack());
    }

    @Test
    public void aPreviewChangesNothingUntilAppliedAndCancellingOrExpiringSendsTheRealBlocksBack() throws Exception {
        Block block = broken(alex, 3, 64, 2, "minecraft:stone");
        TestPlugins.flush();

        commands.run(alex, ROLLBACK + " #preview");
        List<String> replies = RollbackTestSupport.tickUntilReply(server, alex, "Previewing 1 block(s)");
        assertTrue(replies.stream().anyMatch(line -> line.contains("(expires in 5m)")), replies.toString());
        assertEquals(Material.AIR, block.getType());
        assertFalse(event(3, 64, 2).rolledBack());
        assertTrue(alex.sent(3, 64, 2, Material.STONE), alex.changes.toString());
        alex.changes.clear();
        commands.run(alex, "hawkeye cancel");
        assertEquals(List.of("Preview cancelled."), TestPlugins.drain(alex));
        RollbackTestSupport.tickUntil(server, () -> alex.sent(3, 64, 2, Material.AIR), alex.changes::toString);
        assertEquals(Material.AIR, block.getType());
        assertFalse(event(3, 64, 2).rolledBack());
        commands.run(alex, "hawkeye cancel");
        assertEquals(List.of("You have no preview to apply or cancel."), TestPlugins.drain(alex));

        commands.run(alex, ROLLBACK + " #preview");
        RollbackTestSupport.tickUntilReply(server, alex, "Previewing 1 block(s)");
        alex.changes.clear();
        assertEquals(1, TestPlugins.bean(RollbackPreviews.class).expireDue(Long.MAX_VALUE));
        RollbackTestSupport.tickUntilReply(server, alex, "Your rollback preview expired; the real blocks are back.");
        RollbackTestSupport.tickUntil(server, () -> alex.sent(3, 64, 2, Material.AIR), alex.changes::toString);
        commands.run(alex, "hawkeye apply");
        RollbackTestSupport.tickUntilReply(server, alex, "You have no preview to apply or cancel.");

        commands.run(alex, ROLLBACK + " #preview");
        RollbackTestSupport.tickUntilReply(server, alex, "Previewing 1 block(s)");
        commands.run(alex, "hawkeye apply");
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback");
        assertEquals(Material.STONE, block.getType());
        assertTrue(event(3, 64, 2).rolledBack());
        commands.run(alex, "hawkeye apply");
        RollbackTestSupport.tickUntilReply(server, alex, "You have no preview to apply or cancel.");
    }

    @Test
    public void nothingRunsWhileTheNewestEventsAreNotSavedAndAPreviewWaitsForThem() throws Exception {
        alex.addAttachment(plugin, Permissions.NETWORK, true);
        Block done = broken(alex, 3, 64, 2, "minecraft:stone");
        TestPlugins.flush();
        commands.run(alex, ROLLBACK);
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback");
        Block previewed = broken(alex, 4, 64, 2, "minecraft:stone");
        TestPlugins.flush();
        commands.run(alex, ROLLBACK + " #preview");
        RollbackTestSupport.tickUntilReply(server, alex, "Previewing 1 block(s)");
        alex.changes.clear();

        Block unsaved;
        try (RefusedWrites refused = RefusedWrites.ofEvents(storage.home().database())) {
            unsaved = broken(alex, 5, 64, 2, "minecraft:stone");
            for (String command : List.of(ROLLBACK, "hawkeye restore u:alex t:1h r:10", ROLLBACK + " #preview",
                    "hawkeye apply", "hawkeye undo")) {
                commands.run(alex, command);
                List<String> replies = RollbackTestSupport.tickUntilReply(server, alex, "did not run and nothing was "
                        + "changed: the newest events are not saved yet (");
                assertEquals(1, replies.size(), command + ": " + replies);
                assertTrue(replies.getFirst().contains(RefusedWrites.REASON)
                        && replies.getFirst().contains("1 event(s) waiting"), command + ": " + replies);
            }
            commands.run(alex, "hawkeye rollback u:alex t:1h s:#network");
            RollbackTestSupport.tickUntilReply(server, alex, "rollback failed on server: the newest events are not "
                    + "saved yet: ");
        }
        assertEquals(List.of(Material.STONE, Material.AIR, Material.AIR),
                List.of(done.getType(), previewed.getType(), unsaved.getType()));
        assertEquals(List.of(), alex.changes, "the preview is still shown");

        commands.run(alex, "hawkeye apply");
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback: 1 block(s)");
        assertEquals(Material.STONE, previewed.getType());
        commands.run(alex, ROLLBACK);
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback: 1 block(s)");
        assertEquals(Material.STONE, unsaved.getType());
    }

    @Test
    public void anIssuerRunsOneOperationAtATime() {
        broken(alex, 3, 64, 2, "minecraft:stone");
        TestPlugins.flush();

        commands.run(alex, ROLLBACK);
        commands.run(alex, ROLLBACK);

        List<String> replies = RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback");
        assertTrue(replies.contains("Your previous rollback or restore is still running."), replies.toString());
    }

    /** A preview is held to the limit there is when it is applied. What was done can be undone under any. */
    @Test
    public void tooManyEventsAreRefused() throws Exception {
        Block first = broken(alex, 3, 64, 2, "minecraft:stone");
        Block second = broken(alex, 4, 64, 2, "minecraft:stone");
        TestPlugins.flush();
        commands.run(alex, ROLLBACK);
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback: 2 block(s)");
        limit(1);
        commands.run(alex, "hawkeye undo");
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the restore: 2 block(s)");

        for (boolean oneIsDone : new boolean[] {false, true}) {
            limit(2);
            commands.run(alex, ROLLBACK + " #preview");
            RollbackTestSupport.tickUntilReply(server, alex, "Previewing 2 block(s)");
            limit(1);
            if (oneIsDone) {
                TestPlugins.bean(EventStore.class).setRolledBack(storage.home(), List.of(event(4, 64, 2).id()), true);
            }
            commands.run(alex, "hawkeye apply");
            List<String> replies = RollbackTestSupport.tickUntilReply(server, alex, oneIsDone
                    ? "Finished the rollback: 1 block(s)" : "That would change 2 events (limit 1)");
            assertEquals(oneIsDone ? 2 : 1, replies.size(), replies.toString());
            assertEquals(oneIsDone ? Material.STONE : Material.AIR, first.getType());
            assertEquals(Material.AIR, second.getType());
        }
        commands.run(alex, "hawkeye undo");
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the restore: 1 block(s)");
        TestPlugins.bean(EventStore.class).setRolledBack(storage.home(), List.of(event(4, 64, 2).id()), false);

        commands.run(alex, ROLLBACK);

        RollbackTestSupport.tickUntilReply(server, alex, "That would change 2 events (limit 1)");
        assertEquals(Material.AIR, first.getType());
    }

    private void limit(int events) {
        TestPlugins.writeConfig(plugin, "rollback:\n  max-events: " + events + "\n");
        TestPlugins.reload();
    }

    @Test
    public void aTimeIsRequiredButNoAreaACountIsRefusedAndEveryWorldWithoutAPlayerOrAreaWaitsForConfirm() {
        commands.run(alex, "hawkeye rollback u:alex");
        assertEquals(List.of("Add a time, e.g. t:2h."), TestPlugins.drain(alex));
        commands.run(alex, "hawkeye rollback");
        assertEquals(List.of("Add a time, e.g. t:2h."), TestPlugins.drain(alex));
        ConsoleCommandSenderMock console = server.getConsoleSender();
        for (String command : List.of("hawkeye rollback t:1h r:#world #preview", "hawkeye apply", "hawkeye cancel")) {
            commands.run(console, command);
            RollbackTestSupport.tickUntilReply(server, console, "Only players can do that.");
        }
        Block near = broken(alex, 3, 64, 2, "minecraft:stone");
        Block far = broken(alex, 14, 64, 2, "minecraft:stone");
        TestPlugins.flush();

        // A count reads like a question, so it never runs: not at once, after a confirm, elsewhere or as a preview.
        for (String counted : List.of("rollback u:alex t:1h #count", "restore u:alex t:1h #sum", "rollback t:1h #count",
                "rollback u:alex t:1h s:#network #count", "rollback u:alex t:1h #preview #count")) {
            commands.run(console, "hawkeye " + counted);
            assertEquals(List.of("#count and #sum only work in a lookup, so this " + counted.split(" ")[0]
                    + " did not run. Use /hawkeye lookup to count."),
                    TestPlugins.drain(console), counted);
            commands.run(console, "hawkeye confirm");
            assertEquals(List.of("You have no rollback or restore to confirm."), TestPlugins.drain(console), counted);
        }

        // Neither r: nor u:: rollback.default-radius (10) around the player, who is told so.
        commands.run(alex, "hawkeye rollback t:1h");
        List<String> replies = RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback");
        assertTrue(replies.getFirst().startsWith("No r: given: only 10 block(s) around you."), replies.toString());
        assertEquals(Material.STONE, near.getType());
        assertEquals(Material.AIR, far.getType());

        // The console has no position, so the same list covers every world: it asks first, and a newer
        // rollback (which names a player, so it runs at once) drops the question.
        String question = "This rollback has no r: and no u:, so it covers every world. Run /hawkeye confirm "
                + "within 60s to go ahead.";
        commands.run(console, "hawkeye rollback t:1h");
        assertEquals(List.of(question), TestPlugins.drain(console));
        commands.run(console, "hawkeye rollback u:nobody t:1h");
        RollbackTestSupport.tickUntilReply(server, console, "Nothing to rollback.");
        commands.run(console, "hawkeye confirm");
        assertEquals(List.of("You have no rollback or restore to confirm."), TestPlugins.drain(console));
        assertEquals(Material.AIR, far.getType());

        commands.run(console, "hawkeye rollback t:1h");
        assertEquals(List.of(question), TestPlugins.drain(console));
        commands.run(console, "hawkeye confirm");
        RollbackTestSupport.tickUntilReply(server, console, "Finished the rollback");
        assertEquals(Material.STONE, far.getType());

        // r:all says every world outright, so it runs at once.
        commands.run(alex, "hawkeye restore t:1h r:all");
        replies = RollbackTestSupport.tickUntilReply(server, alex, "Finished the restore");
        assertEquals(Material.AIR, far.getType());
        assertTrue(replies.stream().noneMatch(line -> line.startsWith("No r:")), replies.toString());
    }

    @Test
    public void thisServersOwnNameIsLocalAndUnknownServersOrNetworkPreviewsAreRefused() throws Exception {
        alex.addAttachment(plugin, Permissions.NETWORK, true);
        commands.run(alex, "hawkeye rollback u:alex t:1h s:creative");
        RollbackTestSupport.tickUntilReply(server, alex, "No registered server matches");
        commands.run(alex, "hawkeye rollback u:alex t:1h s:#network #preview");
        RollbackTestSupport.tickUntilReply(server, alex, "#preview only works on this server");
        Block block = broken(alex, 3, 64, 2, "minecraft:stone");
        TestPlugins.flush();

        commands.run(alex, "hawkeye rollback u:alex t:1h s:server");

        RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback");
        assertEquals(Material.STONE, block.getType());
    }

    @Test
    public void aNetworkRollbackRunsAsAJobAndReportsEachServer() throws Exception {
        alex.addAttachment(plugin, Permissions.NETWORK, true);
        Block block = broken(alex, 3, 64, 2, "minecraft:stone");
        TestPlugins.flush();

        // As if no server were registered: nothing is sent, so the last operation here can still be undone.
        commands.run(alex, ROLLBACK);
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback: 1 block(s)");
        long seen = serverSeen(0);
        commands.run(alex, "hawkeye rollback u:alex t:1h s:#network");
        RollbackTestSupport.tickUntilReply(server, alex, "No registered server matches");
        serverSeen(seen);
        commands.run(alex, "hawkeye undo");
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the restore: 1 block(s)");
        assertEquals(Material.AIR, block.getType());

        commands.run(alex, "hawkeye rollback u:alex t:1h s:#network");
        // Already while it is being sent.
        commands.run(alex, "hawkeye undo");

        List<String> replies = RollbackTestSupport.tickUntilReply(server, alex, "rollback done on server");
        assertTrue(replies.stream().anyMatch(line -> line.contains("no rollback or restore to undo")),
                replies.toString());
        assertEquals(Material.STONE, block.getType());
        assertTrue(replies.stream().anyMatch(line -> line.contains("Sent the rollback to server")), replies.toString());
        assertTrue(event(3, 64, 2).rolledBack());
    }

    @Test
    public void aRestoreQueuedBehindARollbackOfTheSameSenderIsAppliedAfterIt() throws Exception {
        alex.addAttachment(plugin, Permissions.NETWORK, true);
        Block block = broken(alex, 3, 64, 2, "minecraft:stone");
        TestPlugins.flush();
        CountDownLatch queued = new CountDownLatch(1);
        TestPlugins.bean(HawkeyeExecutors.class).maintenance().submit(() -> queued.await(20, TimeUnit.SECONDS));

        commands.run(alex, "hawkeye rollback u:alex t:1h s:#network");
        RollbackTestSupport.tickUntilReply(server, alex, "Sent the rollback to server");
        commands.run(alex, "hawkeye restore u:alex t:1h s:#network");
        RollbackTestSupport.tickUntilReply(server, alex, "Sent the restore to server");
        queued.countDown();

        List<String> replies = RollbackTestSupport.tickUntilReply(server, alex, "restore done on server");
        assertTrue(replies.stream().anyMatch(line -> line.contains("rollback done on server")), replies.toString());
        assertEquals(Material.AIR, block.getType());
        assertFalse(event(3, 64, 2).rolledBack());
    }

    @Test
    public void aConfirmationNeedsTheNetworkPermissionStillButOnlyForOtherServers() throws Exception {
        TestPlugins.writeConfig(plugin, "rollback:\n  default-radius: 0\n");
        TestPlugins.reload();
        Block block = broken(alex, 3, 64, 2, "minecraft:stone");
        TestPlugins.flush();
        PermissionAttachment network = alex.addAttachment(plugin, Permissions.NETWORK, true);
        commands.run(alex, "hawkeye rollback t:1h s:#network");
        RollbackTestSupport.tickUntilReply(server, alex, "Run /hawkeye confirm");
        alex.removeAttachment(network);

        commands.run(alex, "hawkeye confirm");
        assertEquals(List.of("You may not read or change other servers (s:)."), TestPlugins.drain(alex));

        assertEquals(0, jobs());
        commands.run(alex, "hawkeye confirm");
        assertEquals(List.of("You have no rollback or restore to confirm."), TestPlugins.drain(alex));
        assertEquals(Material.AIR, block.getType());
        commands.run(alex, "hawkeye rollback t:1h");
        RollbackTestSupport.tickUntilReply(server, alex, "Run /hawkeye confirm");
        commands.run(alex, "hawkeye confirm");
        RollbackTestSupport.tickUntilReply(server, alex, "Finished the rollback: 1 block(s)");
        assertEquals(Material.STONE, block.getType());
    }

    @Test
    public void whatCouldNotBeAppliedOrWasAlreadyDoneIsSaid() throws Exception {
        PlayerMock steve = server.addPlayer("Steve");
        broken(alex, 3, 64, 2, "minecraft:stone");
        broken(alex, 4, 64, 2, "minecraft:stone");
        // Six withdrawals from containers that are gone; the reply lists the first five places.
        for (int x = 5; x <= 10; x++) {
            recorder.container(Action.CONTAINER_WITHDRAW, Actors.of(alex), new Location(world, x, 64, 2),
                    new ItemStack(Material.DIAMOND), 3);
        }
        TestPlugins.flush();
        commands.run(alex, ROLLBACK + " #preview");
        RollbackTestSupport.tickUntilReply(server, alex, "Previewing 2 block(s)");
        steve.addAttachment(plugin, Permissions.ROLLBACK, true);
        steve.teleport(new Location(world, 3.5, 64, 2.5));
        commands.run(steve, "hawkeye rollback u:alex t:1h r:0 a:block");
        RollbackTestSupport.tickUntilReply(server, steve, "Finished the rollback: 1 block(s)");

        commands.run(alex, "hawkeye apply");

        List<String> replies = RollbackTestSupport.tickUntilReply(server, alex, "- and 1 more");
        assertEquals("1 event(s) were already changed by another rollback or restore; leaving them out.",
                replies.getFirst());
        assertTrue(replies.stream().anyMatch(line -> line.startsWith("Finished the rollback: 1 block(s), 0 item ")),
                replies.toString());
        assertTrue(replies.contains("6 event(s) could not be applied and stay as they were:"), replies.toString());
        assertTrue(replies.contains("- world 5 64 2: diamond, nothing there to put it in or take it from"),
                replies.toString());
        assertFalse(event(5, 64, 2).rolledBack());
        // Where someone else was faster, the player sees the real block again.
        RollbackTestSupport.tickUntil(server, () -> alex.sent(4, 64, 2, Material.STONE), alex.changes::toString);
    }

    /** Sets when this server was last seen and returns the time before; 0 is a server that never ran here. */
    private long serverSeen(long millis) throws Exception {
        String table = storage.home().database().sql().tables().server();
        return storage.home().database().transaction(connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet row = statement.executeQuery("SELECT last_seen FROM " + table)) {
                long before = row.next() ? row.getLong(1) : 0;
                statement.executeUpdate("UPDATE " + table + " SET last_seen = " + millis);
                return before;
            }
        });
    }

    private long jobs() throws Exception {
        return storage.home().database().read(connection -> {
            try (Statement statement = connection.createStatement(); ResultSet row = statement.executeQuery(
                    "SELECT count(*) FROM " + storage.home().database().sql().tables().job())) {
                row.next();
                return row.getLong(1);
            }
        });
    }

    private @NotNull Block broken(@NotNull Player player, int x, int y, int z, @NotNull String state) {
        recorder.record(Action.BLOCK_BREAK, Actors.of(player), world, x, y, z, state, "minecraft:air", 0, null);
        Block block = world.getBlockAt(x, y, z);
        block.setType(Material.AIR);
        return block;
    }

    private @NotNull StoredEvent event(int x, int y, int z) throws Exception {
        List<StoredEvent> events = TestPlugins.bean(EventStore.class).find(storage.home(),
                LookupQuery.at(new Area.Block("world", x, y, z)), new ShardScope.All(), 0, 10, true);
        assertEquals(1, events.size(), events.toString());
        return events.getFirst();
    }

    /** A player that remembers the fake blocks it was sent. */
    private static final class RecordingPlayer extends PlayerMock {

        private final List<String> changes = new CopyOnWriteArrayList<>();

        private RecordingPlayer(@NotNull ServerMock server, @NotNull String name) {
            super(server, name);
        }

        @Override
        public void sendBlockChange(@NotNull Location location, @NotNull BlockData block) {
            changes.add(key(location.getBlockX(), location.getBlockY(), location.getBlockZ(), block.getMaterial()));
        }

        @Override
        public void sendMultiBlockChange(@NotNull Map<? extends Position, BlockData> blocks) {
            blocks.forEach((at, block) -> changes.add(key(at.blockX(), at.blockY(), at.blockZ(), block.getMaterial())));
        }

        private boolean sent(int x, int y, int z, @NotNull Material material) {
            return changes.contains(key(x, y, z, material));
        }

        private static @NotNull String key(int x, int y, int z, @NotNull Material material) {
            return x + "," + y + "," + z + "=" + material;
        }
    }
}
