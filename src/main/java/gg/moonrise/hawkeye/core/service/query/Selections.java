package gg.moonrise.hawkeye.core.service.query;

import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

/** Reads a sender's world-editor selection for {@code #worldedit}; implemented by the WorldEdit integration. */
public interface Selections {

    /**
     * A sender's selection, on the thread that runs their command.
     *
     * @param sender the sender
     * @return the selection, or why there is none
     */
    @NotNull WorldSelection of(@NotNull CommandSender sender);
}
