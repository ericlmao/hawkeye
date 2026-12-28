package gg.moonrise.hawkeye.core.diagnostic.webhook;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.moonrise.hawkeye.util.redact.Redactor;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Posts messages to a Discord webhook. Every call blocks, so each sender has a thread of its own; only that thread uses
 * its client. A {@code 429} is retried once after Discord's {@code retry_after} (at most {@link #MAX_RETRY_WAIT}).
 */
final class DiscordClient implements AutoCloseable {

    /** The longest wait a {@code 429} is honoured with before its one retry. */
    static final Duration MAX_RETRY_WAIT = Duration.ofSeconds(30);

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    /** Made for the first message, so a server without a webhook never makes one. */
    private volatile @Nullable HttpClient client;

    /**
     * Posts one message.
     *
     * @param url      the webhook URL
     * @param json     the {@code payload_json} part
     * @param fileName the attachment's name
     * @param file     the attachment's bytes; {@code null} for none
     * @return why it did not get through, empty when it did
     * @throws InterruptedException when the thread is interrupted meanwhile
     */
    @NotNull Optional<Failure> post(@NotNull String url, @NotNull JsonObject json, @NotNull String fileName,
            byte @Nullable [] file) throws InterruptedException {
        try {
            String boundary = "hawkeye-" + UUID.randomUUID();
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header("User-Agent", "Hawkeye")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(DiscordPayload.multipart(boundary, json, fileName,
                            file)))
                    .build();
            HttpClient http = client();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 429) {
                Thread.sleep(retryAfter(response).toMillis());
                response = http.send(request, HttpResponse.BodyHandlers.ofString());
            }
            int status = response.statusCode();
            return status / 100 == 2 ? Optional.empty()
                    : Optional.of(new Failure("HTTP " + status, status == 429 || status >= 500));
        } catch (IOException e) {
            return Optional.of(new Failure(scrubbed(url, e), true));
        } catch (RuntimeException e) {
            return Optional.of(new Failure(scrubbed(url, e), false));
        }
    }

    /** Ends what is being sent. */
    @Override
    public void close() {
        HttpClient made = client;
        if (made != null) {
            made.shutdownNow();
        }
    }

    private @NotNull HttpClient client() {
        HttpClient made = client;
        if (made == null) {
            made = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
            client = made;
        }
        return made;
    }

    private static @NotNull String scrubbed(@NotNull String url, @NotNull Exception error) {
        return Redactor.of(secrets(url), List.of()).scrub(error.toString());
    }

    /** The URL and its path: an exception may quote either, and the path holds the token. */
    private static @NotNull List<String> secrets(@NotNull String url) {
        try {
            String path = URI.create(url).getRawPath();
            return path == null || path.length() < 2 ? List.of(url) : List.of(url, path);
        } catch (IllegalArgumentException e) {
            return List.of(url);
        }
    }

    private static @NotNull Duration retryAfter(@NotNull HttpResponse<String> response) {
        Optional<Duration> fromBody = Optional.empty();
        try {
            JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
            if (body.has("retry_after")) {
                fromBody = Optional.of(Duration.ofMillis((long) (body.get("retry_after").getAsDouble() * 1000)));
            }
        } catch (RuntimeException e) {
            // Not JSON: the header is all there is.
        }
        Duration wait = fromBody.or(() -> response.headers().firstValue("Retry-After").map(seconds -> {
            try {
                return Duration.ofMillis((long) (Double.parseDouble(seconds) * 1000));
            } catch (NumberFormatException e) {
                return Duration.ofSeconds(1);
            }
        })).orElse(Duration.ofSeconds(1));
        return wait.compareTo(MAX_RETRY_WAIT) > 0 ? MAX_RETRY_WAIT : wait;
    }

    /**
     * Why a message did not get through.
     *
     * @param reason    the reason, without the URL
     * @param temporary whether it may get through later
     */
    record Failure(@NotNull String reason, boolean temporary) {
    }
}
