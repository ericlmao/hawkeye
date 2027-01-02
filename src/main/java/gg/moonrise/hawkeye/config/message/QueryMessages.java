package gg.moonrise.hawkeye.config.message;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.Getter;

/**
 * The {@code query} section of {@code messages.yml}: why a parameter list was refused. Every entry
 * takes {@code <value>} (the offending token, or the limit involved).
 */
@Getter
@Configuration
public final class QueryMessages {

    private String unknownParameter = "<red>Unknown parameter <white><value></white>. Use u: t: r: w: a: i: e: s: "
            + "name: lore: ench: data: custom: text: ct: at: box: cr:.";
    private String invalidTime = "<red><white><value></white> is not a time; use e.g. <white>t:2h</white>, "
            + "<white>t:3d12h</white> or <white>t:1h-2d</white>.";
    private String invalidRadius = "<red><white><value></white> is not a radius; use e.g. <white>r:10</white>, "
            + "<white>r:10x5</white>, <white>r:#world</white> or <white>r:all</white>.";
    private String unknownAction = "<red><white><value></white> is not an action; try block, +block, -block, "
            + "container, item, kill, entity, grow, craft, throw, trade, chat, command, book, session, sign or click.";
    private String unknownType = "<red>There is no block, item or entity called <white><value></white>.";
    private String invalidServer = "<red><white><value></white> is not a server name.";
    private String emptyValue = "<red><white><value></white> needs a value.";
    private String invalidPlayer = "<red><white><value></white> is not a player name; use e.g. <white>u:Alex</white>, "
            + "or <white>u:#tnt</white> for a cause.";
    private String radiusTooLarge = "<red>The largest radius you may use is <white><value></white>.";
    private String radiusNeedsPosition = "<red>A radius needs a position; from the console use r:#<world> or "
            + "r:all.";
    private String unknownWorld = "<red>This server has no world called <white><value></white>.";
    private String networkNotAllowed = "<red>You may not read or change other servers (s:).";
    private String areaWithServers = "<red>A radius only works on this server; use r:#<world> or r:all with "
            + "s:.";
    private String areaOutsideWorlds = "<red><white><value></white> is not one of the worlds in w:; add it or "
            + "leave out r:.";
    private String invalidPattern = "<red><white><value></white> is not a valid pattern (a regular expression of "
            + "at most 256 characters between slashes, e.g. <white>text:/(spam|scam)/</white>).";
    private String invalidEnchantment = "<red><white><value></white> is not an enchantment; use e.g. "
            + "<white>ench:sharpness</white>, <white>ench:sharpness=5</white> or <white>ench:efficiency>=4</white>.";
    private String invalidCustom = "<red><white><value></white> is not a choice; use <white>custom:yes</white> or "
            + "<white>custom:no</white>.";
    private String invalidCoordinates = "<red><white><value></white> are not coordinates; use e.g. "
            + "<white>at:100,64,-20</white>, <white>r:10@100,64,-20</white> or "
            + "<white>box:0,60,0,40,90,40</white>.";
    private String invalidChunkRadius = "<red><white><value></white> is not a chunk radius; use e.g. "
            + "<white>cr:0</white> (your chunk) or <white>cr:2</white>.";
    private String conflictingParameters = "<red><white><value></white> cannot be used together.";
    private String coordinatesNeedWorld = "<red>Coordinates (<white><value></white>) need a world: add "
            + "<white>w:<world></white>.";
    private String worldeditMissing = "<red><white><value></white> needs WorldEdit or FastAsyncWorldEdit on this "
            + "server.";
    private String noSelection = "<red>You have no complete WorldEdit selection for <white><value></white>.";
    private String selectionNotCuboid = "<red>Only a cuboid WorldEdit selection can be searched; yours is a "
            + "<white><value></white>.";
    private String noActionsLeft = "<red><white><value></white> leaves no action to search; check a: (it may "
            + "exclude everything this filter can match).";
}
