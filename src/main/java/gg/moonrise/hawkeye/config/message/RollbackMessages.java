package gg.moonrise.hawkeye.config.message;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.Getter;

/** The {@code rollback} section of {@code messages.yml}. */
@Getter
@Configuration
public final class RollbackMessages {

    @Comment("Reply when a rollback or restore starts. Placeholders: <mode> (mode-rollback/-restore), <events>.")
    private String started = "<gray>Starting the <mode> of <white><events></white> event(s)...";

    @Comment("Progress, at most every few seconds. Placeholders: <mode>, <done>, <total>, <percent>.")
    private String progress = "<gray><mode>: <white><percent>%</white> (<done>/<total> chunks)";

    @Comment({"Reply when a rollback or restore is done. Placeholders: <mode>, <events>, <blocks>, <items>,",
            "<entities>, <seconds>."})
    private String finished = "<green>Finished the <mode>:</green> <gray><blocks> block(s), <items> item stack(s), "
            + "<entities> entit(ies) in <seconds>s.";

    @Comment("Reply when nothing matched. Placeholder: <mode>.")
    private String nothingToDo = "<gray>Nothing to <mode>.";

    @Comment("Reply when a rollback would change more than rollback.max-events. Placeholders: <events>, <max>.")
    private String tooLarge = "<red>That would change <events> events (limit <max>); narrow it with t:, r: or u:.";

    @Comment({"Notice when a rollback or restore has neither r: nor u: and so only covers rollback.default-radius",
            "around the player. Placeholder: <radius>."})
    private String defaultRadiusUsed = "<gray>No <white>r:</white> given: only <white><radius></white> block(s) "
            + "around you. Add <white>r:all</white> for every world.";

    @Comment({"Reply when a rollback or restore has neither r: nor u: and would cover every world: it waits for",
            "/hawkeye confirm. Placeholders: <mode>, <seconds> (rollback.confirm-seconds)."})
    private String confirmRequired = "<red>This <mode> has no r: and no u:, so it covers every world.</red> <gray>Run "
            + "<click:run_command:'/hawkeye confirm'><white>/hawkeye confirm</white></click> within "
            + "<white><seconds></white>s to go ahead.";

    @Comment("Reply to /hawkeye confirm when no rollback or restore waits for it, or it waited too long.")
    private String nothingToConfirm = "<red>You have no rollback or restore to confirm.";

    @Comment("Reply when a preview is shown. Placeholders: <mode>, <blocks>, <minutes>.")
    private String previewShown = "<gray>Previewing <white><blocks></white> block(s). "
            + "<click:run_command:'/hawkeye apply'><green>[apply]</green></click> "
            + "<click:run_command:'/hawkeye cancel'><red>[cancel]</red></click> <dark_gray>(expires in <minutes>m)";

    @Comment("Reply to /hawkeye apply or cancel without a preview.")
    private String noPreview = "<red>You have no preview to apply or cancel.";

    @Comment("Reply to /hawkeye cancel.")
    private String previewCancelled = "<gray>Preview cancelled.";

    @Comment("Reply to /hawkeye undo without a previous rollback or restore.")
    private String nothingToUndo = "<red>You have no rollback or restore to undo.";

    @Comment("Reply when another rollback by the same sender is still running.")
    private String alreadyRunning = "<red>Your previous rollback or restore is still running.";

    @Comment("Network job progress. Placeholders: <server>, <mode>, <state>.")
    private String networkJob = "<gray><mode> on <white><server></white>: <state>";

    @Comment("Network job finished on a server. Placeholders: <server>, <mode>, <blocks>, <items>, <entities>.")
    private String networkJobFinished = "<green><mode> done on <server>:</green> <gray><blocks> block(s), "
            + "<items> item stack(s), <entities> entit(ies).";

    @Comment("Network job failed on a server. Placeholders: <server>, <mode>, <reason>.")
    private String networkJobFailed = "<red><mode> failed on <server>: <reason>";

    @Comment("How <mode> reads for a rollback.")
    private String modeRollback = "rollback";

    @Comment("How <mode> reads for a restore.")
    private String modeRestore = "restore";

    @Comment("Reply when a rollback or restore names other servers with s:, which this server cannot change.")
    private String networkUnsupported = "<red>Rollbacks and restores only change this server's worlds; leave out s:.";

    @Comment("Reply when a network rollback or restore was sent. Placeholders: <mode>, <servers>.")
    private String networkDispatched = "<gray>Sent the <mode> to <white><servers></white>; each server reports back "
            + "when it is done.";

    @Comment("Reply when s: matches no registered server.")
    private String networkNoServers = "<red>No registered server matches s:; see /hawkeye network.";

    @Comment("Reply to #preview with s: (a preview only works on this server).")
    private String networkPreview = "<red>#preview only works on this server; leave out s: to preview.";

    @Comment("Sent when a preview was not applied in time. Placeholder: <mode>.")
    private String previewExpired = "<gray>Your <mode> preview expired; the real blocks are back.";
}
