package gg.moonrise.hawkeye.core.service.update;

import java.nio.file.Path;
import org.jetbrains.annotations.NotNull;

/** What an update check found and did. */
public sealed interface UpdateResult {

    /**
     * The running build is the newest, or newer.
     *
     * @param version the newest published version
     */
    record UpToDate(@NotNull String version) implements UpdateResult {
    }

    /**
     * The update folder already holds this version or a newer one.
     *
     * @param version the newest published version
     */
    record AlreadyWaiting(@NotNull String version) implements UpdateResult {
    }

    /**
     * A newer jar was put into the update folder.
     *
     * @param version its version
     * @param jar     where it is
     */
    record Downloaded(@NotNull String version, @NotNull Path jar) implements UpdateResult {
    }

    /**
     * A newer build exists, but it would not start on this server.
     *
     * @param version its version
     * @param needs   what it needs
     */
    record Unsupported(@NotNull String version, @NotNull String needs) implements UpdateResult {
    }

    /** No build is published for updates. */
    record NothingPublished() implements UpdateResult {
    }

    /**
     * The check could not be completed; the next one tries again.
     *
     * @param reason why
     */
    record Failed(@NotNull String reason) implements UpdateResult {
    }
}
