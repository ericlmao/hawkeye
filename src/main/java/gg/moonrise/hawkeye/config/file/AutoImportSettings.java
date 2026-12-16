package gg.moonrise.hawkeye.config.file;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;

/**
 * The {@code auto-import} section: the CoreProtect import started by the server instead of by a command.
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode
@ToString
@Configuration
public final class AutoImportSettings {

    @Comment({"Starts the CoreProtect import (/hawkeye import coreprotect) by itself once the server has started, and",
            "continues it after every restart until it is complete. Progress and the result go to the console.",
            "A complete import costs a few seconds per start; turn this off again when it is done."})
    private boolean enabled = false;

    @Comment({"What to import: a CoreProtect folder, its config.yml or a database file. Empty for plugins/CoreProtect."})
    private String source = "";
}
