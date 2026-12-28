package gg.moonrise.hawkeye.entity.update;

import java.util.Optional;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;

/**
 * What a Hawkeye jar says about itself ({@code hawkeye-build.json}, written by the {@code buildInfo} Gradle task).
 *
 * @param version   the plugin version
 * @param committed how far along the main branch it is: when the last commit was made up to which it holds all of
 *                  main, in epoch seconds
 * @param minecraft the oldest Minecraft version it runs on
 * @param java      the oldest Java version it runs on
 */
public record BuildInfo(@NotNull String version, long committed, @NotNull String minecraft, int java) {

    /** The version names the jar, so it holds nothing a path could be made of. */
    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z][0-9A-Za-z.-]*");

    /** Refuses a version that is not one. */
    public BuildInfo {
        if (!VERSION.matcher(version).matches()) {
            throw new IllegalArgumentException("not a version: " + version);
        }
    }

    /**
     * Whether this build should replace another. Two releases compare by version. As soon as one of them is a
     * development build, how far each is on the main branch decides: a development build carries the quarter of its
     * commit, so {@code 26.4.B70} can hold more than a {@code 27.1} tagged a day earlier, and a hotfix released from
     * an old tag holds less than a development build made before it. The same commit is never newer.
     *
     * @param other the build to replace
     * @return {@code true} when this one is newer
     */
    public boolean isNewerThan(@NotNull BuildInfo other) {
        Optional<ReleaseVersion> release = ReleaseVersion.parse(version);
        Optional<ReleaseVersion> otherRelease = ReleaseVersion.parse(other.version);
        if (release.isPresent() && otherRelease.isPresent()) {
            return release.get().compareTo(otherRelease.get()) > 0;
        }
        return committed > other.committed;
    }

    /**
     * The name of this build's jar.
     *
     * @return {@code Hawkeye-<version>.jar}
     */
    public @NotNull String fileName() {
        return "Hawkeye-" + version + ".jar";
    }
}
