package gg.moonrise.hawkeye.command;

import gg.moonrise.engine.paper.command.PaperCommand;
import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.ui.settings.SettingsDialogs;
import gg.moonrise.moss.spring.SpringComponent;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import lombok.RequiredArgsConstructor;
import org.incendo.cloud.annotations.Command;
import org.incendo.cloud.annotations.CommandDescription;
import org.incendo.cloud.annotations.Permission;
import org.jetbrains.annotations.NotNull;

/** {@code /hawkeye settings}: the editor of the global settings (config.yml {@code global-settings}). */
@SpringComponent
@RequiredArgsConstructor
public final class SettingsCommand implements PaperCommand {

    private final @NotNull SettingsDialogs dialogs;

    @Command(Permissions.ROOT + " settings")
    @CommandDescription("Edits the global settings every server on the database shares")
    @Permission(Permissions.SETTINGS)
    public void settings(@NotNull CommandSourceStack source) {
        dialogs.open(source.getSender());
    }
}
