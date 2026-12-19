package gg.moonrise.hawkeye.command;

import gg.moonrise.engine.message.Message;
import gg.moonrise.engine.paper.command.PaperCommand;
import gg.moonrise.hawkeye.config.message.GeneralMessages;
import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.service.give.GiveResult;
import gg.moonrise.hawkeye.core.service.give.ItemGiveService;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.ui.lookup.EventLines;
import gg.moonrise.hawkeye.ui.lookup.LookupReplies;
import gg.moonrise.moss.spring.SpringComponent;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.incendo.cloud.annotations.Argument;
import org.incendo.cloud.annotations.Command;
import org.incendo.cloud.annotations.CommandDescription;
import org.incendo.cloud.annotations.Permission;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * {@code /hawkeye give <event> [server]}: gives the player the item an event moved (what was dropped, picked
 * up or put into a container), so staff can hand back what a lookup shows. The give button on a result line
 * runs it with the line's event id and the server that recorded it; an event outside this server's world
 * scope needs {@code hawkeye.network} as well, like every other read of another server.
 */
@SpringComponent
@RequiredArgsConstructor
public final class GiveCommand implements PaperCommand {

    private final @NotNull ItemGiveService giveService;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull LookupReplies replies;
    private final @NotNull ServerThreads threads;

    @Command(Permissions.ROOT + " give <event> [server]")
    @CommandDescription("Gives you the item of a lookup result")
    @Permission(Permissions.GIVE)
    public void give(@NotNull CommandSourceStack source, @Argument("event") long event,
            @Argument("server") @Nullable String server) {
        CommandSender sender = source.getSender();
        if (!(sender instanceof Player player)) {
            Message.of(configProvider.messages().getGeneral().getPlayersOnly()).send(sender);
            return;
        }
        // Server names are lower case (server.name), as in s:<server>.
        String recorder = server == null ? null : server.toLowerCase(Locale.ROOT);
        giveService.give(player, event, recorder, player.hasPermission(Permissions.NETWORK))
                .thenAccept(result -> threads.runFor(player, () -> player.sendMessage(reply(player, result))));
    }

    private @NotNull Component reply(@NotNull Player player, @NotNull GiveResult result) {
        GeneralMessages messages = configProvider.messages().getGeneral();
        return switch (result) {
            case GiveResult.Given given -> Message.of(messages.getGave()).asComponent(
                    Placeholder.unparsed("amount", Integer.toString(given.amount())),
                    Placeholder.unparsed("item", EventLines.shortName(given.material())));
            case GiveResult.NoItem noItem -> Message.of(messages.getGiveNoItem()).asComponent();
            case GiveResult.Unreadable unreadable -> Message.of(messages.getGiveUnreadable()).asComponent();
            case GiveResult.Unavailable unavailable -> replies.lines(player).problem(unavailable.problem());
        };
    }
}
