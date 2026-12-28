package gg.moonrise.hawkeye.config.message;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.Getter;

/** The {@code disk} section of {@code messages.yml}: the notices about the disk the home database is on. */
@Getter
@Configuration
public final class DiskMessages {

    @Comment({"Told to players with hawkeye.disk when the disk is as full as disk-monitor.warn-percent, and on join while",
            "it is. Placeholders of every notice: <percent> (used), <free>, <total>, <disk> (the file, mount point or",
            "folder), <trend> (the parts below)."})
    private String high = "<#7dd3fc>Hawkeye</#7dd3fc> <dark_gray>»</dark_gray> <red>The database's disk is "
            + "<percent>% full:</red> <white><free></white> <gray>of <total> free,</gray> <trend>";

    @Comment({"Told to them when the disk is not that full yet, but will be full within disk-monitor.forecast-hours, and",
            "on join while that holds. Also <until> (such as 2d5h)."})
    private String filling = "<#7dd3fc>Hawkeye</#7dd3fc> <dark_gray>»</dark_gray> <gold>The database's disk fills up:"
            + "</gold> <white><percent>%</white> <gray>used, <free> of <total> free,</gray> <trend>";

    @Comment("Told to them when the disk was too full and has space again.")
    private String recovered = "<#7dd3fc>Hawkeye</#7dd3fc> <dark_gray>»</dark_gray> <green>The database's disk has "
            + "space again:</green> <white><percent>%</white> <gray>used, <free> of <total> free,</gray> <trend>";

    @Comment({"<trend> while the disk fills up. Placeholders: <rate> (how much a day), <until> (when it is full at that",
            "rate, such as 2d5h)."})
    private String trendFull = "<gold>+<rate> a day, full in about <until></gold>";

    @Comment("<trend> while the disk fills up so slowly that it takes more than a year. Placeholder: <rate>.")
    private String trendSlow = "<gray>+<rate> a day</gray>";

    @Comment("<trend> while the disk does not fill up.")
    private String trendSteady = "<gray>not filling up</gray>";

    @Comment("<trend> until the disk was looked at four times in at least half an hour.")
    private String trendUnknown = "<gray>trend not known yet</gray>";
}
