package gg.moonrise.hawkeye.entity.update;

import java.util.Comparator;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;

/**
 * The version of a release: {@code 26.4}, {@code 26.4.1} (a second release that quarter) or {@code 27.1.0-rc.1} (a
 * pre-release, before {@code 27.1}). Development builds ({@code 26.4.B25}, {@code 26.4-SNAPSHOT}) have none: their
 * quarter is that of their commit, which says nothing about a release tagged for the next one.
 *
 * @param year      the year without its century
 * @param quarter   the quarter, 1 to 4
 * @param patch     the release within the quarter, 0 for the first
 * @param candidate the release candidate, {@link Integer#MAX_VALUE} for the release itself
 */
public record ReleaseVersion(int year, int quarter, int patch, int candidate) implements Comparable<ReleaseVersion> {

    private static final Pattern FORMAT = Pattern.compile("(\\d{2})\\.([1-4])(?:\\.(\\d{1,6}))?(?:-rc\\.(\\d{1,6}))?");

    private static final Comparator<ReleaseVersion> ORDER = Comparator.comparingInt(ReleaseVersion::year)
            .thenComparingInt(ReleaseVersion::quarter)
            .thenComparingInt(ReleaseVersion::patch)
            .thenComparingInt(ReleaseVersion::candidate);

    /**
     * Reads a version.
     *
     * @param version the version of a build
     * @return the release version, empty for a development build
     */
    public static @NotNull Optional<ReleaseVersion> parse(@NotNull String version) {
        Matcher matcher = FORMAT.matcher(version);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new ReleaseVersion(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)),
                matcher.group(3) == null ? 0 : Integer.parseInt(matcher.group(3)),
                matcher.group(4) == null ? Integer.MAX_VALUE : Integer.parseInt(matcher.group(4))));
    }

    @Override
    public int compareTo(@NotNull ReleaseVersion other) {
        return ORDER.compare(this, other);
    }
}
