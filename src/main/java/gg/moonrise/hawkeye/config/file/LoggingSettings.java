package gg.moonrise.hawkeye.config.file;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import java.util.List;
import java.util.Locale;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.NotNull;

/**
 * The {@code logging} section: one switch per {@link LogCategory}, plus exclusions.
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode
@ToString
@Configuration
public final class LoggingSettings {

    /** The longest time hopper moves are added up: the writer can still number an event that is this late. */
    public static final int MAX_HOPPER_MERGE_SECONDS = 60;

    private boolean blockBreak = true;

    private boolean blockPlace = true;

    @Comment("TNT, creepers, beds, respawn anchors and other explosions.")
    private boolean explosions = true;

    @Comment("Fire burning blocks and blocks being lit.")
    private boolean fire = true;

    @Comment("Water and lava flow (the busiest category; the cause is #water or #lava).")
    private boolean fluids = true;

    private boolean pistons = true;

    @Comment("Leaf decay, tree and crop growth, snow and ice forming, melting, grass and sculk spreading.")
    private boolean natural = true;

    private boolean buckets = true;

    private boolean signs = true;

    @Comment("Doors, trapdoors, gates, levers, buttons, repeaters, comparators, note blocks.")
    private boolean interactions = true;

    @Comment({"Endermen, falling blocks, trampled farmland, sheep eating grass, wither and dragon damage, turtle",
            "eggs cracked by players and mobs."})
    private boolean entityChanges = true;

    @Comment("Players putting items into and taking them out of containers.")
    private boolean containers = true;

    @Comment("Hoppers, droppers and hopper minecarts moving items (high volume).")
    private boolean hoppers = false;

    @Comment({"Add up what hoppers and droppers move between the same two containers for up to this many seconds",
            "(0 to 60): one withdrawal and one deposit per item with the total amount, a stack at most, and the time",
            "of the last move in that hopper line, instead of two entries for every item moved. Other servers see",
            "these moves that much later, and a crash loses the ones still being added up. 0 turns it off."})
    private int hopperMergeSeconds = 60;

    private boolean itemDrops = true;

    private boolean itemPickups = true;

    private boolean kills = true;

    private boolean chat = true;

    private boolean commands = true;

    private boolean sessions = true;

    @Comment({"Crops and plants growing. Recorded compactly: a ripe crop and a newly grown block (melon, pumpkin,",
            "sugar cane, cactus, vines) each make one event under #growth, and rollbacks never change them."})
    private boolean cropGrowth = true;

    @Comment("Also record every intermediate growth stage of crops (several events per crop; off keeps it compact).")
    private boolean cropGrowthStages = false;

    @Comment("Blocks and liquids placed or picked up by dispensers (#dispenser).")
    private boolean dispensers = true;

    @Comment({"Entities placed, spawned or destroyed: armour stands, boats, minecarts, paintings, item frames,",
            "end crystals, spawn eggs, built golems and withers, mobs caught in buckets."})
    private boolean entities = true;

    @Comment("Players shearing, naming, leashing, taming and dyeing entities.")
    private boolean entityInteractions = true;

    private boolean crafting = true;

    @Comment("Items thrown or shot (snowballs, eggs, pearls, tridents, potions) and tools that broke.")
    private boolean itemUse = true;

    private boolean trades = true;

    @Comment("Books written and signed (the text is stored).")
    private boolean books = true;

    private boolean gamemodes = true;

    @Comment("Commands run from the server console (#console) or the remote console (#rcon), not command blocks.")
    private boolean consoleCommands = true;

    @Comment({"A copy of the player's whole inventory (armour, off hand and cursor included) when they join; look",
            "them up with a:snapshot."})
    private boolean joinSnapshots = true;

    @Comment("The same copy when they leave.")
    private boolean quitSnapshots = true;

    @Comment({"The same copy when they teleport, portals and world changes included, at the place they left.",
            "Position corrections, dismounts and leaving a bed are skipped; within one world at most one per",
            "second per player."})
    private boolean teleportSnapshots = true;

    @Comment("The same copy when they die, before their items drop, with the death message.")
    private boolean deathSnapshots = true;

    @Comment({"Players putting items into and taking them out of ender chests and plugin inventories (player vaults,",
            "backpacks, another player's inventory). Recorded where the player stands; rollbacks never change them."})
    private boolean virtualContainers = true;

    @Comment({"Blocks changed with WorldEdit or FastAsyncWorldEdit (//set, //paste, brushes, //undo, ...), recorded",
            "under the player who made the edit, or #worldedit without one. One event per changed block."})
    private boolean worldedit = true;

    @Comment({"Blame flowing water and lava on the player who poured it (and on its flow), instead of #water or",
            "#lava, so /hawkeye rollback u:<player> also removes the flow."})
    private boolean liquidTracking = true;

    @Comment({"Record blocks that fall off when their support is removed (torches, signs, rails, flowers, sugar",
            "cane, ...) under whoever removed the support."})
    private boolean attachedBlocks = true;

    @Comment("World names where nothing is recorded.")
    private List<String> disabledWorlds = List.of();

    @Comment("Commands recorded without their arguments, so passwords never reach the database.")
    private List<String> redactedCommands = List.of("login", "l", "register", "reg", "changepassword", "changepass",
            "unregister", "2fa", "totp");

    /**
     * Validation problems.
     *
     * @return one message per problem
     */
    public @NotNull List<String> problems() {
        return hopperMergeSeconds < 0 || hopperMergeSeconds > MAX_HOPPER_MERGE_SECONDS
                ? List.of("logging.hopper-merge-seconds must be between 0 and " + MAX_HOPPER_MERGE_SECONDS) : List.of();
    }

    /**
     * Whether a category is recorded.
     *
     * @param category the category
     * @return its switch
     */
    public boolean enabled(@NotNull LogCategory category) {
        return switch (category) {
            case BLOCK_BREAK -> blockBreak;
            case BLOCK_PLACE -> blockPlace;
            case EXPLOSIONS -> explosions;
            case FIRE -> fire;
            case FLUIDS -> fluids;
            case PISTONS -> pistons;
            case NATURAL -> natural;
            case BUCKETS -> buckets;
            case SIGNS -> signs;
            case INTERACTIONS -> interactions;
            case ENTITY_CHANGES -> entityChanges;
            case CONTAINERS -> containers;
            case HOPPERS -> hoppers;
            case ITEM_DROPS -> itemDrops;
            case ITEM_PICKUPS -> itemPickups;
            case KILLS -> kills;
            case CHAT -> chat;
            case COMMANDS -> commands;
            case SESSIONS -> sessions;
            case CROP_GROWTH -> cropGrowth;
            case DISPENSERS -> dispensers;
            case ENTITIES -> entities;
            case ENTITY_INTERACTIONS -> entityInteractions;
            case CRAFTING -> crafting;
            case ITEM_USE -> itemUse;
            case TRADES -> trades;
            case BOOKS -> books;
            case GAMEMODES -> gamemodes;
            case CONSOLE_COMMANDS -> consoleCommands;
            case JOIN_SNAPSHOTS -> joinSnapshots;
            case QUIT_SNAPSHOTS -> quitSnapshots;
            case TELEPORT_SNAPSHOTS -> teleportSnapshots;
            case DEATH_SNAPSHOTS -> deathSnapshots;
            case VIRTUAL_CONTAINERS -> virtualContainers;
            case WORLDEDIT -> worldedit;
        };
    }

    /**
     * Whether a world is excluded.
     *
     * @param world the world name
     * @return {@code true} when nothing is recorded there
     */
    public boolean worldDisabled(@NotNull String world) {
        return disabledWorlds.contains(world);
    }

    /**
     * Whether a command's arguments are hidden.
     *
     * @param label the command label without the slash, any case, possibly namespaced
     * @return {@code true} when only the label is recorded
     */
    public boolean redacts(@NotNull String label) {
        String lower = label.toLowerCase(Locale.ROOT);
        int colon = lower.indexOf(':');
        String name = colon >= 0 ? lower.substring(colon + 1) : lower;
        return redactedCommands.stream().anyMatch(command -> command.equalsIgnoreCase(name));
    }
}
