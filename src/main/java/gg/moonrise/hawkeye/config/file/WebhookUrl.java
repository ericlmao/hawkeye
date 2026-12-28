package gg.moonrise.hawkeye.config.file;

import gg.moonrise.hawkeye.config.env.EnvReferences;
import gg.moonrise.hawkeye.config.env.EnvValue;
import gg.moonrise.hawkeye.config.env.Environment;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A Discord webhook URL in the configuration: empty for none, or a URL that may hold {@code ${NAME}} references. It
 * carries the webhook's token, so no problem quotes it.
 */
final class WebhookUrl {

    private WebhookUrl() {
    }

    /**
     * The URL with every reference resolved.
     *
     * @param text        the value as written; an empty YAML value reads as {@code null}
     * @param environment where variables are looked up
     * @return the URL; empty for none and when a referenced variable is not set
     */
    static @NotNull String resolve(@Nullable String text, @NotNull Environment environment) {
        return switch (EnvReferences.resolve(Objects.requireNonNullElse(text, ""), environment)) {
            case EnvValue.Resolved url -> url.value().strip();
            case EnvValue.Unset unset -> "";
        };
    }

    /**
     * Validation problems. A problem names an unset variable or what is wrong with the URL, never the URL.
     *
     * @param key         the configuration key
     * @param text        the value as written; an empty YAML value reads as {@code null}
     * @param environment where variables are looked up
     * @return one message per problem
     */
    static @NotNull List<String> problems(@NotNull String key, @Nullable String text,
            @NotNull Environment environment) {
        return switch (EnvReferences.resolve(Objects.requireNonNullElse(text, ""), environment)) {
            case EnvValue.Resolved url when !url.value().isBlank() && !isWebUrl(url.value().strip()) ->
                    List.of(key + " must be a Discord webhook URL (https://discord.com/api/webhooks/...) or empty");
            case EnvValue.Resolved url -> List.of();
            case EnvValue.Unset unset -> unset.variables().stream()
                    .map(variable -> EnvReferences.unsetMessage(key, variable)).toList();
        };
    }

    /** An http(s) URL with a host; http is accepted for a local relay. */
    private static boolean isWebUrl(@NotNull String text) {
        try {
            URI uri = new URI(text);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
