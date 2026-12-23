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

    @Comment({"Added to the result when some events were left as they were, because the world no longer allowed the",
            "change. The same command picks them up again. Placeholders: <events>, <mode>."})
    private String unapplied = "<yellow><events> event(s) could not be applied and stay as they were:";

    @Comment({"One of the places behind that notice. Placeholders: <reason> (the reason-... texts), <what> (an item,",
            "block or entity), <amount> (items, 0 otherwise), <world>, <x>, <y>, <z>."})
    private String unappliedPlace = "<dark_gray>- <gray><world> <x> <y> <z>: <white><what></white>, <reason>";

    @Comment("Closes that list when there are more places than it shows. Placeholder: <count>.")
    private String unappliedMore = "<dark_gray>- <gray>and <count> more";

    @Comment("How <reason> reads when the container is full. Placeholder: <amount>.")
    private String reasonNoRoom = "no room for <amount>";

    @Comment("How <reason> reads when the items were taken out since. Placeholder: <amount>.")
    private String reasonItemsGone = "<amount> no longer there";

    @Comment("How <reason> reads when the container, frame, stand or sign is gone.")
    private String reasonBlockGone = "nothing there to put it in or take it from";

    @Comment("How <reason> reads when the world is not loaded.")
    private String reasonWorldNotLoaded = "the world is not loaded";

    @Comment("How <reason> reads when an entity to remove is too far away (Folia).")
    private String reasonOutOfReach = "it moved too far away";

    @Comment("How <reason> reads when this server does not know the block or item, or refused the change.")
    private String reasonFailed = "the server refused it";

    @Comment({"Notice when a rollback or restore waits for another one to finish: they change the world one after the",
            "other. Placeholder: <mode>."})
    private String waiting = "<gray>Another rollback or restore is running; your <mode> starts when it is done.";

    @Comment({"Notice when /hawkeye apply or undo leaves out events that someone else rolled back or restored since.",
            "Placeholders: <mode>, <events>."})
    private String outdated = "<yellow><events> event(s) were already changed by another rollback or restore; "
            + "leaving them out.";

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

    @Comment({"Reply to a rollback or restore with #count or #sum, which never runs. Placeholder: <mode>",
            "(mode-rollback/-restore)."})
    private String countRefused = "<red>#count and #sum only work in a lookup, so this <mode> did not run.</red> "
            + "<gray>Use <white>/hawkeye lookup</white> to count.";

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

    @Comment({"Reply when a rollback, restore, preview, apply or undo does not run because the database does not save",
            "the newest events (a full disk, a locked database). Placeholders: <mode>, <reason> (the database's",
            "error), <events> (how many wait)."})
    private String unsaved = "<red>The <mode> did not run and nothing was changed: the newest events are not saved yet "
            + "(<reason>), and it would miss them.</red> <gray><white><events></white> event(s) waiting. Try again "
            + "when <white>/hawkeye status</white> shows no error.";

    @Comment("Reply when another rollback by the same sender is still running.")
    private String alreadyRunning = "<red>Your previous rollback or restore is still running.";

    @Comment("Network job progress. Placeholders: <server>, <mode>, <state>.")
    private String networkJob = "<gray><mode> on <white><server></white>: <state>";

    @Comment("Network job finished on a server. Placeholders: <server>, <mode>, <blocks>, <items>, <entities>.")
    private String networkJobFinished = "<green><mode> done on <server>:</green> <gray><blocks> block(s), "
            + "<items> item stack(s), <entities> entit(ies).";

    @Comment({"Added to a network job's result when some events were left as they were. Placeholders: <server>,",
            "<mode>, <events>."})
    private String networkUnapplied = "<yellow><events> event(s) on <server> could not be applied and stay as they "
            + "were; the same command picks them up again.";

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
