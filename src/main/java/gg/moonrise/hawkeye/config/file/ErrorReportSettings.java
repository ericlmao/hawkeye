package gg.moonrise.hawkeye.config.file;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import de.exlll.configlib.SerializeWith;
import gg.moonrise.hawkeye.config.env.Environment;
import gg.moonrise.hawkeye.entity.diagnostic.WebhookSettings;
import java.util.List;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.NotNull;

/**
 * The {@code error-reports} section: the Discord webhook that gets the first time of each problem, and the notice
 * staff get on join about files waiting for review. Every key applies on {@code /hawkeye reload}. The webhook URL
 * carries the webhook's token, so it may be a {@code ${NAME}} reference and is never shown by {@link #toString()}
 * or quoted by a validation problem.
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode
@ToString
@Configuration
public final class ErrorReportSettings {

    @Comment({"A Discord webhook URL (https://discord.com/api/webhooks/...) that gets the first time of every error,",
            "warning and crash with its file attached; empty for none. Repeats are never sent. The URL holds the",
            "webhook's token: put it in an environment variable, ${HAWKEYE_WEBHOOK_URL}."})
    @SerializeWith(serializer = TextValueSerializer.class)
    @Getter(AccessLevel.NONE)
    @ToString.Exclude
    private String webhookUrl = "";

    @Comment("Send errors and warnings (plugins/Hawkeye/errors) to the webhook.")
    private boolean webhookErrors = true;

    @Comment("Send crashes (plugins/Hawkeye/crash) to the webhook.")
    private boolean webhookCrashes = true;

    @Comment({"Tell players with hawkeye.errors (OPs by default) when they join how many error and crash files",
            "wait to be reviewed (/hawkeye errors lists them, /hawkeye errors reviewed moves them to reviewed/)."})
    private boolean joinNotice = true;

    /**
     * The webhook settings with the URL resolved. Validation ({@link #problems}) makes sure it resolves.
     *
     * @param environment where variables are looked up
     * @param serverName  this server's name
     * @return the settings; {@link WebhookSettings#OFF} without a URL and when a referenced variable is not set
     */
    public @NotNull WebhookSettings webhook(@NotNull Environment environment, @NotNull String serverName) {
        String url = WebhookUrl.resolve(webhookUrl, environment);
        return url.isEmpty() ? WebhookSettings.OFF
                : new WebhookSettings(url, webhookErrors, webhookCrashes, serverName);
    }

    /**
     * Validation problems. A problem names an unset variable or what is wrong with the URL, never the URL.
     *
     * @param environment where variables are looked up
     * @return one message per problem
     */
    public @NotNull List<String> problems(@NotNull Environment environment) {
        return WebhookUrl.problems("error-reports.webhook-url", webhookUrl, environment);
    }
}
