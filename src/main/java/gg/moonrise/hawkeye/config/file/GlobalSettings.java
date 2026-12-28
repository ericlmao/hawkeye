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
 * The {@code global-settings} section: whether the shared sections of {@code config.yml} and all of
 * {@code commands.yml} come from the database's {@code setting} table instead of the files. Both keys take effect on
 * {@code /hawkeye reload}.
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode
@ToString
@Configuration
public final class GlobalSettings {

    /** The longest {@code poll-seconds} an operator may configure. */
    public static final int MAX_POLL_SECONDS = 3_600;

    @Comment({"Read logging, lookup, rollback, purge, archive, error-reports, disk-monitor, experimental, dev-mode",
            "and all of commands.yml from the database (table <prefix>setting) instead of these files, so every server",
            "on the database shares them. Needs a MYSQL, MARIADB or POSTGRESQL storage. The first server to turn it on fills",
            "the table from its own files; edit it in game with /hawkeye settings. The files' values of those",
            "sections are then ignored (they come back when this is turned off)."})
    private boolean enabled = false;

    @Comment("Seconds between checks of the table for changes made by another server (1 to 3600).")
    private int pollSeconds = 5;

    /**
     * Validation problems.
     *
     * @return one message per problem
     */
    public @NotNull List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (pollSeconds < 1 || pollSeconds > MAX_POLL_SECONDS) {
            problems.add("global-settings.poll-seconds must be between 1 and " + MAX_POLL_SECONDS);
        }
        return problems;
    }
}
