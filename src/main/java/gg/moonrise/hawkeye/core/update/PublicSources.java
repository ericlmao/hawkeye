package gg.moonrise.hawkeye.core.update;

import gg.moonrise.hawkeye.entity.update.UpdateType;
import gg.moonrise.moss.spring.SpringComponent;
import java.net.URI;
import org.jetbrains.annotations.NotNull;

/**
 * GitHub releases and Jenkins. Both are plain downloads: GitHub's API allows 60 requests an hour from one address,
 * which the servers of one host would share. Jenkins's {@code lastStableBuild} is the last one whose tests passed
 * ({@code lastSuccessfulBuild} may be unstable).
 */
@SpringComponent
public final class PublicSources implements UpdateSources {

    private static final URI RELEASE =
            URI.create("https://github.com/ericlmao/hawkeye/releases/latest/download/hawkeye-update.json");
    private static final URI DEV = URI.create("https://ci.moonrise.gg/job/hawkeye/job/main/lastStableBuild/artifact/"
            + "build/libs/hawkeye-update.json");

    @Override
    public @NotNull URI manifest(@NotNull UpdateType type) {
        return switch (type) {
            case RELEASE -> RELEASE;
            case DEV -> DEV;
        };
    }
}
