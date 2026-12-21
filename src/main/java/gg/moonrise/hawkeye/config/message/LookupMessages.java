package gg.moonrise.hawkeye.config.message;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.Getter;

/** The {@code lookup} section of {@code messages.yml}. */
@Getter
@Configuration
public final class LookupMessages {

    // Defaults before 26.4: a file still holding one gets today's default (replaceRetiredDefaults).
    private static final String RETIRED_HEADER =
            "<#7dd3fc>----- Hawkeye</#7dd3fc> <gray>results</gray> <#7dd3fc>-----";
    private static final String RETIRED_FOOTER =
            "<gray>Page <white><page></white>/<white><pages></white></gray> <previous> <next>";
    private static final String RETIRED_PREVIOUS =
            "<click:run_command:'/hawkeye page <page>'><#7dd3fc>[< prev]</#7dd3fc></click>";
    private static final String RETIRED_NEXT =
            "<click:run_command:'/hawkeye page <page>'><#7dd3fc>[next >]</#7dd3fc></click>";

    @Comment({"First line of a results page. Placeholders: <page>, <pages>, <total>, <paging> (header-paging when",
            "there is more than one page, else nothing)."})
    private String header = "<#7dd3fc>----- Hawkeye</#7dd3fc> <gray>results</gray><paging> <#7dd3fc>-----";

    @Comment({"<paging> in the lookup and inspector headers when the result has more than one page. Placeholders:",
            "<page>, <pages>, <total>."})
    private String headerPaging = " <yellow>(page <page> of <pages>)</yellow>";

    @Comment({"One result. Placeholders: <time> (e.g. 3h12m), <date> (hover), <actor>, <action> (from the actions",
            "section), <location> (clickable), <server>, <world>, <x>, <y>, <z>, <rolled-back> (the marker below",
            "or nothing). <server> shows the position’s owner or, for unassigned imports, its scope."})
    private String line = "<gray><hover:show_text:'<date>'><time></hover></gray> <rolled-back><white><actor></white> "
            + "<action> <dark_gray><location></dark_gray>";

    @Comment("<location> in a line. Clicking it teleports (permission hawkeye.teleport). Placeholders: <world>, <x>,"
            + " <y>, <z>, <server>.")
    private String location = "<click:run_command:'/hawkeye tp <world> <x> <y> <z>'><hover:show_text:'<gray>Teleport"
            + "</gray>'>(<x>/<y>/<z>/<world>)</hover></click>";

    @Comment("<location> for an event on another server. Placeholders: <world>, <x>, <y>, <z>, <server>.")
    private String remoteLocation = "(<x>/<y>/<z>/<world>@<server>)";

    @Comment("<rolled-back> on a line whose change was rolled back.")
    private String rolledBackMarker = "<strikethrough>";

    @Comment({"Last line of a page, sent when there is more than one. Placeholders: <page>, <pages>, <total>,",
            "<previous>, <next> (clickable when they exist; on the first page \"<previous> \" is dropped with its",
            "space), <more> (footer-more when there is a next page)."})
    private String footer = "<gray>Page <white><page></white> of <white><pages></white> (<white><total></white> "
            + "events)</gray> <previous> <next><more>";

    @Comment({"<more> in the footer when there is a next page. Placeholder: <page> (the next page's number).",
            "Leave it empty for nothing."})
    private String footerMore = " <gray>or /hawkeye page <page></gray>";

    @Comment("<previous> when there is a previous page. Placeholder: <page> (the page it opens).")
    private String previous = "<click:run_command:'/hawkeye page <page>'><hover:show_text:'<gray>Show page <page>"
            + "</gray>'><#7dd3fc>[< Prev]</#7dd3fc></hover></click>";

    @Comment("<next> when there is a next page. Placeholder: <page> (the page it opens).")
    private String next = "<click:run_command:'/hawkeye page <page>'><hover:show_text:'<gray>Show page <page>"
            + "</gray>'><yellow>[Next page >]</yellow></hover></click>";

    @Comment("Reply when nothing matches.")
    private String noResults = "<gray>No results found.";

    @Comment("Reply to a #count lookup. Placeholder: <total>.")
    private String count = "<gray>Matching events: <white><total></white>";

    @Comment("Reply to /hawkeye page without a recent lookup.")
    private String noSession = "<red>You have no recent lookup to page through.";

    @Comment("Reply to /hawkeye page with a page beyond the last. Placeholder: <pages>.")
    private String pageOutOfRange = "<red>There are only <pages> page(s).";

    @Comment("Reply when a lookup runs past lookup.timeout-seconds.")
    private String timedOut = "<red>The lookup took too long; narrow it with t:, r: or u:.";

    @Comment("Reply when a network lookup could not read a shard. Placeholders: <shard>, <reason>.")
    private String shardUnavailable = "<yellow>Shard <shard> could not be read: <reason>";

    @Comment("<pages> and <total> when the matching events could not be counted.")
    private String unknownTotal = "?";

    @Comment({"<pages> and <total> of a large result when they are lower bounds: opening a lookup counts at most",
            "16 archive segments so page 1 is quick; the exact count then runs in the background",
            "(lookup.background-counts) and later pages show it. #count always gives the exact number.",
            "Placeholder: <value>."})
    private String atLeast = "<value>+";

    @Comment({"The line under a page whose totals are lower bounds while the exact count runs. Empty for none.",
            "Keep it in line with at-least, which draws the +."})
    private String countingNote = "<gray><italic>+ means at least: page 1 does not wait for the full count. It is "
            + "still counting; the next page shows the exact total.";

    @Comment({"The same line when no exact count runs (lookup.background-counts is 0 or taken, or the count timed",
            "out). Not shown when a shard could not be read: the shard's own line explains the total. Empty for none."})
    private String atLeastNote = "<gray><italic>+ means at least: counting stopped early so page 1 is quick. The "
            + "last page shows the exact total.";

    @Comment({"<contents> of an inventory snapshot. Placeholders: <stacks> (occupied slots), <amount> (items in",
            "all of them). Its hover lists the items (snapshot-item, one line each)."})
    private String snapshotContents = "<white><amount> items</white> <#7dd3fc>[<stacks> stacks]</#7dd3fc>";

    @Comment({"One line of a snapshot's hover. Placeholders: <amount>, <target> (the item), <slot> (0-35 storage,",
            "36-39 armour, 40 off hand, 41 cursor)."})
    private String snapshotItem = "<white><amount>x <target></white>";

    @Comment("The hover of a snapshot without items.")
    private String snapshotEmpty = "<gray>empty";

    @Comment({"The hover of <target> on an item with a name, enchantments or a book lists the item's id, then",
            "these lines. The item's custom name. Placeholder: <name>."})
    private String itemName = "<gray>Name:</gray> <white><name></white>";

    @Comment("One enchantment (stored enchantments of an enchanted book too). Placeholders: <enchantment>, <level>.")
    private String itemEnchantment = "<gray><enchantment> <level>";

    @Comment("A written book. Placeholders: <title>, <author>, <pages>.")
    private String itemBook = "<white><title></white> <gray>by <author>, <pages> pages";

    @Comment("A book and quill. Placeholder: <pages>.")
    private String itemWritableBook = "<gray>Book and quill, <pages> pages";

    @Comment("Last line of the hover of a book with pages: clicking <target> opens the book.")
    private String itemReadHint = "<#7dd3fc>Click to read";

    @Comment({"The button after <target> on a line that moved an item, for players with hawkeye.give: clicking it",
            "gives them that item. Leave it empty for no button. Placeholders: <id> (the event), <server> (the",
            "server that recorded it)."})
    private String itemGive = "<click:run_command:'/hawkeye give <id> <server>'><hover:show_text:'<gray>Give "
            + "yourself this item</gray>'><green>[give]</green></hover></click>";

    @Comment({"<target> of a player or a named entity (killed, leashed, sheared, ...). Placeholders: <name> (the",
            "player's name or the custom name), <type> (the entity type, e.g. player or zombie). Its hover shows the",
            "full type, then entity-uuid and entity-max-health when the event kept them."})
    private String namedEntity = "<name>";

    @Comment("The entity's UUID in the hover of an entity <target>; shift-click the target to insert it. Placeholder:"
            + " <uuid>.")
    private String entityUuid = "<gray>UUID:</gray> <white><uuid></white>";

    @Comment("The entity's maximum health in the hover of an entity <target>. Placeholder: <health>.")
    private String entityMaxHealth = "<gray>Max health:</gray> <white><health></white>";

    /**
     * Replaces the paging lines a file still holds unchanged from before 26.4 with today's defaults, which say
     * that more pages follow; a value an operator changed is kept.
     *
     * @return whether a value was replaced
     */
    boolean replaceRetiredDefaults() {
        LookupMessages fresh = new LookupMessages();
        boolean changed = false;
        if (RETIRED_HEADER.equals(header)) {
            header = fresh.header;
            changed = true;
        }
        if (RETIRED_FOOTER.equals(footer)) {
            footer = fresh.footer;
            changed = true;
        }
        if (RETIRED_PREVIOUS.equals(previous)) {
            previous = fresh.previous;
            changed = true;
        }
        if (RETIRED_NEXT.equals(next)) {
            next = fresh.next;
            changed = true;
        }
        return changed;
    }
}
