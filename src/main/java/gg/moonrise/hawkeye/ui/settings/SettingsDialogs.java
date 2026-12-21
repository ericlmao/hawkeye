package gg.moonrise.hawkeye.ui.settings;

import gg.moonrise.engine.message.Message;
import gg.moonrise.hawkeye.command.registry.HawkeyeCommandRegistry;
import gg.moonrise.hawkeye.config.message.SettingsMessages;
import gg.moonrise.hawkeye.config.permission.Permissions;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.service.settings.GlobalSettingsService;
import gg.moonrise.hawkeye.core.service.settings.GlobalSettingsStatus;
import gg.moonrise.hawkeye.core.service.settings.SettingsSaveOutcome;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.hawkeye.ui.dialog.DialogAnswers;
import gg.moonrise.hawkeye.ui.dialog.DialogScreen;
import gg.moonrise.hawkeye.ui.dialog.DialogScreens;
import gg.moonrise.moss.spring.SpringComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * {@code /hawkeye settings}: the global settings editor, a dialog with one button per shared section and one dialog
 * per section with a field per key. Save writes only the fields that changed ({@link GlobalSettingsService#save}) and
 * shows the section again with the outcome; a refused save keeps what was typed. Every press hops to the player's
 * thread and does nothing when the player lost {@code hawkeye.settings} meanwhile.
 */
@SpringComponent
@RequiredArgsConstructor
public final class SettingsDialogs {

    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull GlobalSettingsService service;
    private final @NotNull ServerThreads threads;
    private final @NotNull DialogScreens screens;
    private final @NotNull HawkeyeCommandRegistry commands;

    /**
     * Opens the editor, or says in chat why it cannot open. Call on the sender's thread.
     *
     * @param sender who ran the command
     */
    public void open(@NotNull CommandSender sender) {
        SettingsMessages messages = messages();
        String refusal = switch (service.status()) {
            case OFF -> messages.getDisabled();
            case NEEDS_DATABASE_SERVER -> messages.getNeedsDatabaseServer();
            case CONNECTING -> messages.getConnecting();
            case ACTIVE -> null;
        };
        if (refusal != null) {
            Message.of(refusal).send(sender);
        } else if (!(sender instanceof Player player)) {
            Message.of(configProvider.messages().getGeneral().getPlayersOnly()).send(sender);
        } else if (!screens.supported()) {
            Message.of(messages.getNoDialog()).send(sender);
        } else {
            showMenu(player);
        }
    }

    private void showMenu(@NotNull Player player) {
        SettingsDialogLayout layout = layout();
        show(player, layout.menu(tableNotices(), configProvider.get().globalSettings().pollSeconds(),
                section -> pressed(player, answers -> showSection(player, section, List.of()))));
    }

    /** Shows a section with the active values. */
    private void showSection(@NotNull Player player, @NotNull String section, @NotNull List<Component> notices) {
        showSection(player, section, notices, null, layout().entries(section, configProvider.activeGlobalValues()));
    }

    /**
     * Shows a section.
     *
     * @param typed   what the player typed, shown instead of the values (after a refused save); null for none
     * @param entries the fields and the values they stand for: after a refused save the ones first shown, so a
     *                value another server saved meanwhile is never written back from a field the player left alone
     */
    private void showSection(@NotNull Player player, @NotNull String section, @NotNull List<Component> notices,
            @Nullable DialogAnswers typed, @NotNull List<SettingsDialogLayout.Entry> entries) {
        SettingsDialogLayout layout = layout();
        List<Component> body = new ArrayList<>(tableNotices());
        body.addAll(notices);
        show(player, layout.section(section, body, entries, typed,
                pressed(player, answers -> save(player, section, entries, answers)),
                pressed(player, answers -> showMenu(player))));
    }

    private void save(@NotNull Player player, @NotNull String section,
            @NotNull List<SettingsDialogLayout.Entry> shown, @NotNull DialogAnswers answers) {
        SettingsDialogLayout layout = layout();
        SettingsMessages messages = messages();
        SettingsDialogLayout.Edits edits = layout.edits(shown,
                SettingsDialogLayout.broken(shown, service.problems()), answers);
        if (!edits.invalid().isEmpty()) {
            showSection(player, section, lines(messages.getRejected(), edits.invalid()), answers, shown);
            return;
        }
        if (edits.changed().isEmpty()) {
            showSection(player, section, List.of(render(messages.getUnchanged())));
            return;
        }
        service.save(edits.changed(), player.getName()).whenComplete((outcome, error) -> threads.runFor(player,
                () -> saved(player, section, shown, answers, error == null ? outcome
                        : new SettingsSaveOutcome.Failed(error.getClass().getSimpleName()))));
    }

    private void saved(@NotNull Player player, @NotNull String section,
            @NotNull List<SettingsDialogLayout.Entry> shown, @NotNull DialogAnswers answers,
            @NotNull SettingsSaveOutcome outcome) {
        SettingsMessages messages = messages();
        switch (outcome) {
            case SettingsSaveOutcome.Saved saved -> {
                List<Component> notices = new ArrayList<>();
                if (saved.changed().isEmpty()) {
                    notices.add(render(messages.getUnchanged()));
                } else {
                    notices.add(Message.of(messages.getSaved()).asComponent(
                            Placeholder.unparsed("count", Integer.toString(saved.changed().size())),
                            Placeholder.unparsed("keys", String.join(", ", saved.changed()))));
                }
                if (!saved.restartRequired().isEmpty()) {
                    notices.add(render(messages.getRestartRequired()));
                }
                showSection(player, section, notices);
            }
            case SettingsSaveOutcome.Rejected rejected ->
                    showSection(player, section, lines(messages.getRejected(), rejected.problems()), answers, shown);
            case SettingsSaveOutcome.Unavailable unavailable -> open(player);
            case SettingsSaveOutcome.Failed failed -> showSection(player, section,
                    lines(messages.getFailed(), List.of(failed.reason())), answers, shown);
        }
    }

    private @NotNull List<Component> tableNotices() {
        List<String> problems = service.problems();
        return problems.isEmpty() ? List.of() : lines(messages().getTableInvalid(), problems);
    }

    /** Shows a screen; when it cannot be shown, says so in chat. */
    private void show(@NotNull Player player, @NotNull DialogScreen screen) {
        if (!screens.show(player, screen)) {
            Message.of(messages().getNoDialog()).send(player);
        }
    }

    /** A button's handler: on the player's thread, and only while the player may still edit the settings. */
    private @NotNull Consumer<DialogAnswers> pressed(@NotNull Player player, @NotNull Consumer<DialogAnswers> work) {
        return answers -> threads.runFor(player, () -> {
            if (player.hasPermission(Permissions.SETTINGS) && service.status() == GlobalSettingsStatus.ACTIVE) {
                work.accept(answers);
            }
        });
    }

    private @NotNull SettingsDialogLayout layout() {
        return new SettingsDialogLayout(messages(), commands.subcommands());
    }

    private @NotNull SettingsMessages messages() {
        return configProvider.messages().getSettings();
    }

    private static @NotNull List<Component> lines(@NotNull String template, @NotNull List<String> reasons) {
        return reasons.stream().map(reason -> Message.of(template).asComponent(Placeholder.unparsed("reason",
                reason))).toList();
    }

    private static @NotNull Component render(@NotNull String template) {
        return Message.of(template).asComponent();
    }
}
