package gg.moonrise.hawkeye.config.file;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import de.exlll.configlib.SerializeWith;
import gg.moonrise.hawkeye.config.env.Environment;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.NotNull;

/**
 * The {@code disk-monitor} section: when staff are told that the disk of the home database fills up. Every key applies
 * on {@code /hawkeye reload}. The webhook URL carries the webhook's token: it may be a {@code ${NAME}} reference and is
 * never shown by {@link #toString()} or quoted by a validation problem.
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode
@ToString
@Configuration
public final class DiskMonitorSettings {

    /** The lowest {@code warn-percent}. */
    public static final int MIN_WARN_PERCENT = 50;

    /** The highest {@code warn-percent}. */
    public static final int MAX_WARN_PERCENT = 99;

    /** The furthest {@code forecast-hours}: three times the week of history the forecast can look back on. */
    public static final int MAX_FORECAST_HOURS = 504;

    private static final int MAX_INTERVAL_MINUTES = 1_440;
    private static final int MAX_REMINDER_HOURS = 168;

    @Comment({"Watch how full the disk of the home database is: this machine's for SQLITE, the database host's for",
            "MYSQL, MARIADB and POSTGRESQL. Not every database tells it: /hawkeye status says whether yours does, and",
            "storage.disk-query helps when it does not."})
    private boolean enabled = true;

    @Comment("Tell staff (hawkeye.disk, OPs by default) once this much of the disk is used, in percent (50 to 99).")
    private int warnPercent = 90;

    @Comment({"Tell staff earlier when the disk will be full within this many hours at the rate it fills up (0 to 504,",
            "0 never does). A forecast reaches three times as far as the measured history behind it: a full 72 hours",
            "need a day of it."})
    private int forecastHours = 72;

    @Comment("Minutes between two looks at the disk (1 to 1440).")
    private int intervalMinutes = 5;

    @Comment({"Hours until staff are told again while nothing changes (1 to 168). Every further 2 percent are told at",
            "once."})
    private int reminderHours = 12;

    @Comment({"A Discord webhook URL (https://discord.com/api/webhooks/...) that gets the same messages; empty for",
            "none. One server per database sends them. The URL holds the webhook's token: put it in an environment",
            "variable, ${HAWKEYE_WEBHOOK_URL}."})
    @SerializeWith(serializer = TextValueSerializer.class)
    @Getter(AccessLevel.NONE)
    @ToString.Exclude
    private String webhookUrl = "";

    /**
     * The webhook URL with every reference resolved. Validation ({@link #problems}) makes sure it resolves.
     *
     * @param environment where variables are looked up
     * @return the URL, empty for none; never log or show it
     */
    public @NotNull String webhook(@NotNull Environment environment) {
        return WebhookUrl.resolve(webhookUrl, environment);
    }

    /**
     * Validation problems.
     *
     * @param environment where variables are looked up
     * @return one message per problem
     */
    public @NotNull List<String> problems(@NotNull Environment environment) {
        List<String> problems = new ArrayList<>();
        range(problems, "warn-percent", warnPercent, MIN_WARN_PERCENT, MAX_WARN_PERCENT);
        range(problems, "forecast-hours", forecastHours, 0, MAX_FORECAST_HOURS);
        range(problems, "interval-minutes", intervalMinutes, 1, MAX_INTERVAL_MINUTES);
        range(problems, "reminder-hours", reminderHours, 1, MAX_REMINDER_HOURS);
        problems.addAll(WebhookUrl.problems("disk-monitor.webhook-url", webhookUrl, environment));
        return problems;
    }

    private static void range(@NotNull List<String> problems, @NotNull String key, int value, int min, int max) {
        if (value < min || value > max) {
            problems.add("disk-monitor." + key + " must be between " + min + " and " + max);
        }
    }
}
