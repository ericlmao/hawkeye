package gg.moonrise.hawkeye.config.message;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.Getter;

/** The {@code settings} section of {@code messages.yml}: {@code /hawkeye settings}, the global settings editor. */
@Getter
@Configuration
public final class SettingsMessages {

    @Comment("Title of the editor's first dialog.")
    private String title = "<#7dd3fc><bold>Hawkeye</bold></#7dd3fc> <white>Global settings";

    @Comment("Line of the first dialog. Placeholder: <seconds> (global-settings.poll-seconds).")
    private String menuHint = "<gray>Shared by every server on this database; they read a change within "
            + "<white><seconds></white> s. Pick a section to edit.";

    @Comment({"Button that opens a section. Placeholders: <name> (Logging, Error reports, ...), <section> (logging,",
            "error-reports, ..., commands)."})
    private String sectionButton = "<#7dd3fc><name>";

    @Comment({"Tooltip of each section's button, by section (logging, lookup, ..., commands); a section left out has",
            "none."})
    private Map<String, String> sectionTooltips = sectionTooltips();

    @Comment("Title of a section's dialog. Placeholders: <name>, <section>.")
    private String sectionTitle = "<#7dd3fc><bold>Hawkeye</bold></#7dd3fc> <dark_gray>›</dark_gray> <white><name>";

    @Comment("Line above a section's fields.")
    private String sectionHint = "<gray>Only the values you change are written, for every server.";

    @Comment("Line above the fields of a section with a list (one box per entry).")
    private String listHint = "<gray>One box per entry: empty a box to remove it, fill the last one to add.";

    @Comment("Line above the fields of a section with groups of names (commands.subcommand-aliases).")
    private String groupHint = "<gray>Several aliases in one box: <white>l, search";

    @Comment({"Label of a field. Placeholders: <name> (the key in words: Page size), <key> (the key inside the",
            "section, as in the file: page-size)."})
    private String field = "<white><name>";

    @Comment({"Label of one group's box (a subcommand's aliases). Placeholders: <name>, <key> (of the field), <group>",
            "(lookup)."})
    private String fieldGroup = "<white><name></white> <dark_gray>›</dark_gray> <#7dd3fc><group>";

    @Comment("What the field of a secret (the webhook URL) shows instead of its value; leave it to keep the value.")
    private String hiddenValue = "(hidden)";

    @Comment("Button that saves a section.")
    private String save = "<green>✔ Save";

    @Comment("Button back to the first dialog.")
    private String back = "<gray>← Back";

    @Comment("Button that closes the editor.")
    private String close = "<gray>Close";

    @Comment("After saving. Placeholders: <count>, <keys> (the keys written).")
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

    private static Map<String, String> sectionTooltips() {
        Map<String, String> tooltips = new LinkedHashMap<>();
        tooltips.put("logging", "What is recorded: a switch per kind of event, and the worlds and commands left out.");
        tooltips.put("lookup", "Lookup pages, radius limits, sessions and coordinate clicks.");
        tooltips.put("rollback", "Rollback and restore radius, speed, size limit, preview and confirmation.");
        tooltips.put("purge", "Deleting old history: how long it is kept, batch size and how often.");
        tooltips.put("archive", "Moving older history into compact archive segments.");
        tooltips.put("error-reports", "Error and crash files: the Discord webhook and the staff join notice.");
        tooltips.put("disk-monitor", "The disk the database is on: when staff are warned, and the Discord webhook.");
        tooltips.put("experimental", "Features still being tried out.");
        tooltips.put("dev-mode", "For developing Hawkeye only: never on a real server.");
        tooltips.put("commands", "Extra names for /hawkeye and its subcommands; they apply after a restart.");
        return tooltips;
    }
}
