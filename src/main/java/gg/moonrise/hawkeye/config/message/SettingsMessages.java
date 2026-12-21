package gg.moonrise.hawkeye.config.message;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.Getter;

/** The {@code settings} section of {@code messages.yml}: {@code /hawkeye settings}, the global settings editor. */
@Getter
@Configuration
public final class SettingsMessages {

    @Comment("Title of the editor's first dialog.")
    private String title = "<#7dd3fc>Hawkeye</#7dd3fc> <gray>global settings";

    @Comment("Line of the first dialog. Placeholder: <seconds> (global-settings.poll-seconds).")
    private String menuHint = "<gray>Shared by every server on this database; they read a change within "
            + "<white><seconds></white> s. Pick a section to edit.";

    @Comment("Button that opens a section. Placeholder: <section> (logging, lookup, ..., commands).")
    private String sectionButton = "<#7dd3fc><section>";

    @Comment("Title of a section's dialog. Placeholder: <section>.")
    private String sectionTitle = "<#7dd3fc>Hawkeye</#7dd3fc> <gray>global settings: <white><section>";

    @Comment("Line above a section's fields.")
    private String sectionHint = "<gray>Numbers, lists and maps are YAML: 8, [login, l], {lookup: [l]}. Save writes "
            + "only what you changed.";

    @Comment("Label of a field. Placeholder: <key> (the key inside the section, as in the file).")
    private String field = "<gray><key>";

    @Comment("What the field of a secret (the webhook URL) shows instead of its value; leave it to keep the value.")
    private String hiddenValue = "(hidden)";

    @Comment("Button that saves a section.")
    private String save = "<#7dd3fc>Save";

    @Comment("Button back to the first dialog.")
    private String back = "<#7dd3fc>< Back";

    @Comment("Button that closes the editor.")
    private String close = "<gray>Close";

    @Comment("After saving. Placeholders: <count>, <keys> (the keys whose value changed).")
    private String saved = "<green>Saved <white><count></white> setting(s) for every server: <white><keys>";

    @Comment("Saving changed nothing.")
    private String unchanged = "<gray>Nothing changed.";

    @Comment("A save that was refused. Placeholder: <reason> (one per problem).")
    private String rejected = "<red>Not saved: <reason>";

    @Comment("The table holds values that cannot be used. Placeholder: <reason>.")
    private String tableInvalid = "<red>The database holds global settings that cannot be used, so the previous "
            + "ones stay active: <reason>";

    @Comment("After saving commands.yml keys.")
    private String restartRequired = "<yellow>Command aliases apply after each server restarts.";

    @Comment("/hawkeye settings while global settings are off.")
    private String disabled = "<red>Global settings are off. Turn on global-settings.enabled in config.yml (with a MYSQL, "
            + "MARIADB or POSTGRESQL storage) and run /hawkeye reload.";

    @Comment("/hawkeye settings with global settings on and a SQLite storage.")
    private String needsDatabaseServer = "<red>Global settings need a MYSQL, MARIADB or POSTGRESQL storage; this "
            + "server stores to SQLite.";

    @Comment("/hawkeye settings before the table was read.")
    private String connecting = "<yellow>The global settings have not been read from the database yet. Try again "
            + "in a moment.";

    @Comment("/hawkeye settings on a server or client that cannot show dialogs.")
    private String noDialog = "<red>The settings editor is a dialog: it needs Paper 1.21.7 or newer and a 1.21.6 or "
            + "newer client.";

    @Comment("A save that failed. Placeholder: <reason>.")
    private String failed = "<red>Could not save: <reason>";
}
