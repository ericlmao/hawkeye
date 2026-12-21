package gg.moonrise.hawkeye.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.core.repository.network.ServerRepository;
import gg.moonrise.hawkeye.core.service.capture.Actors;
import gg.moonrise.hawkeye.core.service.capture.EventRecorder;
import gg.moonrise.hawkeye.core.service.give.ItemGiveService;
import gg.moonrise.hawkeye.core.service.lookup.LookupFixtures;
import gg.moonrise.hawkeye.core.service.lookup.LookupOutcome;
import gg.moonrise.hawkeye.core.service.lookup.LookupService;
import gg.moonrise.hawkeye.core.storage.event.EventStore;
import gg.moonrise.hawkeye.core.storage.shard.Shard;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.server.ServerNode;
import gg.moonrise.hawkeye.support.TestCommandManager;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import gg.moonrise.hawkeye.ui.lookup.AwaitReplies;
import gg.moonrise.hawkeye.util.event.EventIds;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** {@code /hawkeye give} and the give button of a lookup, end to end on a mocked server. */
public class GiveCommandTest {

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private TestCommandManager commands;
    private ConsoleCommandSenderMock console;
    private World world;
    private PlayerMock alex;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        // The remote item below was recorded by creative before a different server took over its block.
        plugin = LookupFixtures.loadWith(server, """
                network:
                  zones:
                    - {scope: creative, server: creative, world: world, max-x: -1}
                    - {scope: creative, server: east, world: world, min-x: 0}
                """);
        // Only the events the test records: no join events for the players added below.
        TestPlugins.writeConfig(plugin, "logging:\n  sessions: false\n  join-snapshots: false\n");
        TestPlugins.reload();
        TestPlugins.awaitStorage();
        commands = TestPlugins.commands();
        console = server.getConsoleSender();
        world = server.addSimpleWorld("world");
        alex = server.addPlayer("Alex");
        alex.setOp(true);
        alex.setLocation(new Location(world, 0, 64, 0));
        TestPlugins.drain(alex);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void giveHandsAPlayerTheItemOfAnEventAndOnlyThoseWhoMayGiveSeeTheButton() throws Exception {
        commands.run(console, "hawkeye give 5");
        assertEquals(List.of("Only players can do that."), TestPlugins.drain(console));
        commands.run(alex, "hawkeye give 5");
        assertEquals(List.of("There is no item to give for that event."), AwaitReplies.reply(server, alex),
                "an id that is no event");

        EventRecorder recorder = TestPlugins.bean(EventRecorder.class);
        Location at = new Location(world, 3, 64, 0);
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        sword.editMeta(meta -> meta.displayName(Component.text("Excalibur")));
        recorder.item(Action.ITEM_DROP, Actors.of(alex), at, new ItemStack(Material.SPRUCE_FENCE, 3));
        recorder.item(Action.ITEM_DROP, Actors.of(alex), at, sword);
        recorder.record(Action.ITEM_PICKUP, Actors.of(alex), world, 3, 64, 0, "minecraft:dirt", null, 5000, null);
        recorder.record(Action.ITEM_DROP, Actors.of(alex), world, 3, 64, 0, "oldmod:gone", null, 1, null);
        LookupFixtures.breaks(Actors.of(alex), world, 1);
        Map<String, StoredEvent> events = events();
        // A second server with its own world scope in the same database: a lookup here does not see its events.
        Shard home = TestPlugins.awaitStorage().home();
        ServerNode creative = home.database().read(connection -> new ServerRepository().register(connection,
                home.database().sql(), "creative", "creative", System.currentTimeMillis()));
        long stamp = EventIds.stamp(System.currentTimeMillis() - 60_000, 0);
        TestPlugins.bean(EventStore.class).write(home, creative, "creative", List.of(new PendingEvent(stamp, "world",
                BlockPositions.pack(0, 64, 0), Actors.of(alex), Action.ITEM_DROP, "minecraft:emerald", null, 2,
                null)));
        long remote = EventIds.fromStamp(stamp, creative.node());

        commands.run(alex, "hawkeye give " + events.get("minecraft:stone").id());
        assertEquals(List.of("There is no item to give for that event."), AwaitReplies.reply(server, alex),
                "a block event");
        commands.run(alex, "hawkeye give " + events.get("oldmod:gone").id());
        assertEquals(List.of("That item cannot be created on this server."), AwaitReplies.reply(server, alex));
        assertTrue(alex.getInventory().isEmpty());

        StoredEvent fences = events.get("minecraft:spruce_fence");
        commands.run(alex, "hawkeye give " + fences.id() + " elsewhere");
        assertEquals(List.of("There is no item to give for that event."), AwaitReplies.reply(server, alex),
                "an id is one server's: another server's event with it is another event");
        commands.run(alex, "hawkeye give " + fences.id() + " " + fences.server());
        assertEquals(List.of("Gave you 3x spruce_fence."), AwaitReplies.reply(server, alex));
        assertEquals(new ItemStack(Material.SPRUCE_FENCE, 3), alex.getInventory().getItem(0));

        commands.run(alex, "hawkeye give " + events.get("minecraft:diamond_sword").id());
        assertEquals(List.of("Gave you 1x diamond_sword."), AwaitReplies.reply(server, alex));
        assertEquals(sword, alex.getInventory().getItem(1), "the item's data comes back with it");

        // Two free slots (MockBukkit's addItem also fills armour slots, so every other slot is taken): an amount
        // no inventory holds is cut to a full one, and what does not fit is dropped at the player's feet.
        for (int slot = 4; slot < alex.getInventory().getSize(); slot++) {
            alex.getInventory().setItem(slot, new ItemStack(Material.STONE));
        }
        commands.run(alex, "hawkeye give " + events.get("minecraft:dirt").id());
        int most = ItemGiveService.MAX_STACKS * 64;
        assertEquals(List.of("Gave you " + most + "x dirt."), AwaitReplies.reply(server, alex));
        assertEquals(2 * 64, alex.getInventory().all(Material.DIRT).values().stream()
                .mapToInt(ItemStack::getAmount).sum());
        assertEquals(most - 2 * 64, world.getEntitiesByClass(Item.class).stream()
                .mapToInt(item -> item.getItemStack().getAmount()).sum());

        // The stacks drop at Alex's feet: the inventory is full.
        commands.run(alex, "hawkeye give " + remote + " Creative");
        assertEquals(List.of("Gave you 2x emerald."), AwaitReplies.reply(server, alex),
                "another server's event, for a player who may read other servers");

        commands.run(alex, "hawkeye lookup a:drop");
        List<String> shown = AwaitReplies.reply(server, alex);
        assertTrue(shown.toString().contains("diamond_sword [give]"), shown.toString());
        commands.run(console, "hawkeye lookup a:drop");
        assertFalse(AwaitReplies.reply(server, console).toString().contains("[give]"), "the console cannot hold items");
        PlayerMock steve = server.addPlayer("Steve");
        steve.addAttachment(plugin, Permissions.LOOKUP, true);
        TestPlugins.drain(steve);
        commands.run(steve, "hawkeye lookup a:drop");
        assertFalse(AwaitReplies.reply(server, steve).toString().contains("[give]"), "a player without hawkeye.give");

        // Without hawkeye.network only this server's world scope is read, for the server the button names.
        steve.addAttachment(plugin, Permissions.GIVE, true);
        commands.run(steve, "hawkeye give " + fences.id() + " " + fences.server());
        assertEquals(List.of("Gave you 3x spruce_fence."), AwaitReplies.reply(server, steve));
        commands.run(steve, "hawkeye give " + remote + " creative");
        assertEquals(List.of("There is no item to give for that event."), AwaitReplies.reply(server, steve),
                "another server's event without hawkeye.network");
    }

    /** Every recorded event by its subject. */
    private static @NotNull Map<String, StoredEvent> events() {
        LookupOutcome outcome = TestPlugins.bean(LookupService.class)
                .page(LookupQuery.at(new Area.Everywhere()), 0, 10).join();
        return ((LookupOutcome.Page) outcome).events().stream()
                .collect(Collectors.toMap(StoredEvent::subject, Function.identity()));
    }
}
