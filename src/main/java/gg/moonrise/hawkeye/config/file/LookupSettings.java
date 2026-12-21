package gg.moonrise.hawkeye.config.file;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import java.util.ArrayList;
import java.util.List;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.NotNull;

/**
 * The {@code lookup} section.
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode
@ToString
@Configuration
public final class LookupSettings {

    /** The smallest {@code page-size}. */
    public static final int MIN_PAGE_SIZE = 1;

    /** The largest {@code page-size}. */
    public static final int MAX_PAGE_SIZE = 100;

    /** The largest {@code background-counts}; the smallest is 0. */
    public static final int MAX_BACKGROUND_COUNTS = 3;

    private int pageSize = 8;

    @Comment("Radius of /hawkeye near.")
    private int nearRadius = 5;

    @Comment("Largest r: a player may use (the console is not limited). 0 means no limit.")
    private int maxRadius = 250;

    @Comment({"Every lookup first writes the events still queued, so it sees what just happened. This is the",
            "longest it waits for that before reading anyway."})
    private long flushWaitMillis = 2_000;

    @Comment("How long /hawkeye page keeps working after a lookup.")
    private int sessionMinutes = 15;

    @Comment("A lookup that takes longer than this is cancelled and reported.")
    private int timeoutSeconds = 30;

    @Comment({"A large lookup shows a lower bound on its first page (\"page 1 of 12+\") rather than wait for the whole",
            "count; the exact count then runs in the background and later pages show it (\"page 2 of 31\"). This is",
            "how many query threads such counts may hold at once (one per database a count reads, until it ends or",
            "times out); a lookup opened while they are taken, or one that reads more databases than this, keeps its",
            "lower bound. 0 turns them off; at most 3, so lookups always keep a thread."})
    private int backgroundCounts = 2;

    @Comment({"Player command for location clicks, including other servers and CoreProtect history.",
            "Example: tppos {x} {y} {z} {world} (X and Z are block centres). Optional {server} names the owner.",
            "Requires hawkeye.teleport and the command's own permission. Blank keeps the clicks in messages.yml."})
    private String teleportCommand = "";

    /** The configured command without the optional leading slash. */
    public @NotNull String teleportCommand() {
        String command = teleportCommand.strip();
        return command.startsWith("/") ? command.substring(1) : command;
    }

    /**
     * Validation problems.
     *
     * @return one message per problem
     */
    public @NotNull List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (pageSize < MIN_PAGE_SIZE || pageSize > MAX_PAGE_SIZE) {
            problems.add("lookup.page-size must be between " + MIN_PAGE_SIZE + " and " + MAX_PAGE_SIZE);
        }
        if (nearRadius < 0) {
            problems.add("lookup.near-radius must not be negative");
        }
        if (maxRadius < 0) {
            problems.add("lookup.max-radius must not be negative");
        }
        if (flushWaitMillis < 0) {
            problems.add("lookup.flush-wait-millis must not be negative");
        }
        if (sessionMinutes < 1) {
            problems.add("lookup.session-minutes must be at least 1");
        }
        if (timeoutSeconds < 1) {
            problems.add("lookup.timeout-seconds must be at least 1");
        }
        if (backgroundCounts < 0 || backgroundCounts > MAX_BACKGROUND_COUNTS) {
            problems.add("lookup.background-counts must be between 0 and " + MAX_BACKGROUND_COUNTS);
        }
        String command = teleportCommand();
        if (!teleportCommand.isBlank() && (!command.matches("[a-zA-Z0-9_.:-]+( .*)?")
                || command.chars().anyMatch(Character::isISOControl)
                || command.replaceAll("[{](server|world|x|y|z)[}]", "").matches(".*[{}].*"))) {
            problems.add("lookup.teleport-command must be one player command using only {server}, {world}, {x}, {y}, {z}");
        }
        return problems;
    }
}
