package gg.moonrise.hawkeye.config.message;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import java.util.List;
import lombok.Getter;

/** The {@code status} section of {@code messages.yml}. */
@Getter
@Configuration
public final class StatusMessages {

    @Comment({"Reply to /hawkeye status. Placeholders: <version>, <server>, <node>, <storage>, <state>, <queued>,",
            "<written>, <dropped>, <batches>, <last-flush-ms>, <spooled>, <archived>, <segments>, <archive-size>,",
            "<jobs-running>, <jobs-waiting>."})
    private List<String> status = List.of(
            "<#7dd3fc>----- Hawkeye <version> -----",
            "<gray>Server: <white><server></white> (node <node>) on <white><storage></white>: <state>",
            "<gray>Queue: <white><queued></white> waiting, <white><written></white> written in <batches> batch(es), "
                    + "last flush <last-flush-ms> ms",
            "<gray>Dropped: <white><dropped></white>, spooled to disk: <white><spooled></white>",
            "<gray>Archive: <white><archived></white> event(s) in <white><segments></white> segment(s), "
                    + "<white><archive-size></white>; network jobs: "
                    + "<white><jobs-running></white> running, <white><jobs-waiting></white> awaited");

    @Comment("<state> while the database is connected.")
    private String stateReady = "<green>connected</green>";

    @Comment("<state> while the database is connecting.")
    private String stateConnecting = "<yellow>connecting</yellow>";

    @Comment("<state> while the database is unreachable. Placeholder: <reason>.")
    private String stateFailed = "<red>unavailable (<reason>)</red>";

    @Comment({"<state> while the database is connected but does not save events (a full disk, a locked database).",
            "Placeholder: <reason> (the database's error)."})
    private String stateNotSaving = "<red>connected, but events are not being saved (<reason>)</red>";

    @Comment("First line of /hawkeye network.")
    private String networkHeader = "<#7dd3fc>----- Hawkeye network -----";

    @Comment("One server in /hawkeye network. Placeholders: <shard>, <server>, <node>, <seen> (time since its last"
            + " heartbeat), <state>.")
    private String networkServer = "<gray><shard>/<white><server></white> (node <node>): <state> <dark_gray>"
            + "(<seen> ago)";

    @Comment("<state> of a server with a recent heartbeat.")
    private String serverOnline = "<green>online</green>";

    @Comment("<state> of a server without a recent heartbeat.")
    private String serverOffline = "<red>offline</red>";

    @Comment({"Sent after the status lines while events are not being saved. Placeholders: <events> (how many wait),",
            "<since> (when it began, as status-ago), <reason> (the database's error), <on-disk> (how many of them",
            "are in files in the spool folder, where a crash does not lose them)."})
    private String statusNotSaving = "<red>Not saving since <since>: <white><events></white> event(s) wait, "
            + "<white><on-disk></white> of them on disk. Rollbacks and restores do not run until they are saved.";

    @Comment({"Sent after the status lines while events wait in the spool folder: the database was not reached yet, or",
            "works again and they are being written to it. Placeholder: <events> (how many are left)."})
    private String statusOnDisk = "<yellow><white><events></white> event(s) wait on disk to be written to the "
            + "database. Rollbacks and restores do not run until they are saved.";

    @Comment({"Sent after the status lines on SQLite: the database file. Placeholders: <file-size>, <free-size> (free",
            "pages inside the file, given back to the file system after archiving runs)."})
    private String statusDatabase = "<gray>Database file: <white><file-size></white>, <white><free-size></white> of it "
            + "free pages";

    @Comment({"Sent after the status lines: how archiving keeps up. Placeholders: <oldest> (age of the oldest event",
            "still waiting to be archived, or status-nothing-waiting), <last-success> (when this server's last",
            "archiving run succeeded, or status-never)."})
    private String statusArchiving = "<gray>Archiving: oldest waiting event <white><oldest></white>; last successful "
            + "run <white><last-success></white>";

    @Comment("<oldest> when no event waits. Placeholder-free.")
    private String statusNothingWaiting = "none waiting";

    @Comment("An age in status-archiving. Placeholder: <age> (such as 3d4h).")
    private String statusAgo = "<age> ago";

    @Comment("<last-success> before this server's first successful archiving run since start.")
    private String statusNever = "not since start";

    @Comment({"Sent after the status lines when this server's last archiving run failed. Placeholders: <failed-runs>",
            "(failed runs in a row), <error> (the last error)."})
    private String statusArchivingFailed = "<red>Archiving failed <failed-runs> run(s) in a row: <error>";

    @Comment({"Sent after the status lines: the disk the database is on (config.yml disk-monitor). Placeholders:",
            "<percent> (used), <free>, <total>, <disk> (the file, mount point or folder), <trend> (disk.trend-full and",
            "the keys after it)."})
    private String statusDisk = "<gray>Database disk (<disk>): <white><percent>%</white> used, <white><free></white> of "
            + "<total> free, <trend>";

    @Comment("Sent instead while it is not known how full that disk is. Placeholder: <reason>.")
    private String statusDiskUnknown = "<gray>Database disk: not known (<reason>)";
}
