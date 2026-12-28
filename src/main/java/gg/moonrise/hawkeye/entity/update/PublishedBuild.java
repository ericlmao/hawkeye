package gg.moonrise.hawkeye.entity.update;

import org.jetbrains.annotations.NotNull;

/**
 * The newest build of an {@link UpdateType}, as published next to its jar ({@code hawkeye-update.json}, written by
 * the {@code updateManifest} Gradle task).
 *
 * @param build  the build
 * @param sha256 the SHA-256 of its jar in lower case hex
 */
public record PublishedBuild(@NotNull BuildInfo build, @NotNull String sha256) {
}
