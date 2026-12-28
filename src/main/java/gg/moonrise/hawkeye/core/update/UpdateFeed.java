package gg.moonrise.hawkeye.core.update;

import gg.moonrise.hawkeye.entity.update.BuildInfo;
import gg.moonrise.hawkeye.entity.update.PublishedBuild;
import gg.moonrise.hawkeye.entity.update.UpdateType;
import gg.moonrise.moss.spring.SpringComponent;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * Reads what is published under {@link UpdateSources} and downloads it, on the calling thread. Each request has its
 * own client, so nothing stays open in the half hour between two checks.
 */
@SpringComponent
@RequiredArgsConstructor
public final class UpdateFeed {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration DESCRIPTION_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration JAR_TIMEOUT = Duration.ofMinutes(5);

    private final @NotNull UpdateSources sources;

    /**
     * The newest build of a type.
     *
     * @param type the type
     * @return the build, empty when none is published for updates
     * @throws IOException          when the source does not answer, or with something else
     * @throws InterruptedException when the thread is interrupted
     */
    public @NotNull Optional<PublishedBuild> latest(@NotNull UpdateType type) throws IOException, InterruptedException {
        URI manifest = sources.manifest(type);
        HttpResponse<String> response = get(manifest, HttpResponse.BodyHandlers.ofString(), DESCRIPTION_TIMEOUT);
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        requireOk(manifest, response);
        return Optional.of(BuildInfoJson.published(response.body()));
    }

    /**
     * Downloads the jar of a build. Nothing is checked here: {@link PluginJars#install} does that.
     *
     * @param type   the type the build was found under
     * @param build  the build
     * @param target the file to write
     * @throws IOException          when the jar cannot be downloaded
     * @throws InterruptedException when the thread is interrupted
     */
    public void download(@NotNull UpdateType type, @NotNull BuildInfo build, @NotNull Path target)
            throws IOException, InterruptedException {
        URI jar = sources.manifest(type).resolve(build.fileName());
        requireOk(jar, get(jar, HttpResponse.BodyHandlers.ofFile(target, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE), JAR_TIMEOUT));
    }

    /** A request's own timeout ends with the headers, so the wait for the whole answer is limited here. */
    private static <T> @NotNull HttpResponse<T> get(@NotNull URI address, @NotNull HttpResponse.BodyHandler<T> body,
            @NotNull Duration timeout) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(address).header("User-Agent", "Hawkeye").build();
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        try {
            CompletableFuture<HttpResponse<T>> answer = client.sendAsync(request, body);
            return answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IOException(address + " did not answer within " + timeout.toSeconds() + " s", e);
        } catch (ExecutionException e) {
            throw new IOException(address + ": " + e.getCause(), e.getCause());
        } finally {
            client.shutdownNow();
        }
    }

    private static void requireOk(@NotNull URI address, @NotNull HttpResponse<?> response) throws IOException {
        if (response.statusCode() != 200) {
            throw new IOException(address + " answered HTTP " + response.statusCode());
        }
    }
}
